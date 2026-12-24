"""Run Phase 1 against a new local fixture database, using the isolated packaged JAR."""
import os
import subprocess
import time
from uuid import uuid4

import care_suite as lab
import check_repairs as client
from check_alarm import create, detail, step


def run():
    lab.fixtures()
    lab.sql("""
        INSERT INTO user(id,username,password,real_name,role,status,phone,deleted)
        SELECT 910009,'qa-resident-a',password,'测试老人甲','resident','active','13999910009',0 FROM user WHERE id=910004;
        INSERT INTO user(id,username,password,real_name,role,status,phone,deleted)
        SELECT 910010,'qa-resident-b',password,'测试老人乙','resident','active','13999910010',0 FROM user WHERE id=910004;
        UPDATE elder SET address='虚构地址乙' WHERE id=920003;
        INSERT INTO resident_account(user_id,elder_id) VALUES (910009,920001),(910010,920003);
    """)
    client.BASE = f'http://127.0.0.1:{lab.PORT}/api'
    api = client.api
    server = lab.start('resident')
    try:
        assert client.requests.get(client.BASE+'/health',timeout=5).ok
        api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
        with client.requests.Session() as login:
            login.trust_env = False
            body = login.post(client.BASE+'/auth/login',json={'phone':'13999910010','password':'123456'},timeout=10).json()
            resident_b = client.requests.Session()
            resident_b.trust_env = False
            resident_b.headers.update(Authorization='Bearer '+body['data']['token'])
            client.sessions[10] = resident_b
        assert api(9,'GET','/user/profile')['role']=='resident'
        assert api(9,'GET','/resident/home')['person']['name']=='E2E 南昌老人'
        assert api(10,'GET','/resident/home')['person']['address']=='虚构地址乙'
        api(4,'GET','/resident/home',code=403)
        api(9,'POST','/resident/sos',dict(elderId=920003,requestId=uuid4().hex),400)
        api(9,'POST','/elder/sos',dict(elderId=920001),403)
        api(9,'GET','/elder/portal/care?elderId=920001',code=403)
        api(9,'GET','/elder/920003',code=403)
        aid = exercise_browser() if os.getenv('CARE_RUN_PLAYWRIGHT') == '1' else api(9,'POST','/resident/sos',dict(requestId=uuid4().hex))
        key = dict(requestId=uuid4().hex)
        assert api(9,'POST','/resident/sos',key)==api(9,'POST','/resident/sos',key)==aid
        assert lab.sql("SELECT COUNT(*) FROM alert WHERE business_source='RESIDENT_SOS' AND elder_id=920001")=='1'
        api(10,'GET',f'/alert/{aid}/timeline',code=403)
        assert not api(10,'GET','/resident/home')['alert']
        assert detail(aid,3)['owner_user_id']==910003
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE event_key='alarm-family:{aid}' AND user_id=910004")=='1'
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE event_key='alarm-family:{aid}' AND user_id=910007")=='0'
        step(aid,3,'ACCEPT',etaMinutes=8)
        public = api(9,'GET','/resident/home')['alert']
        assert public['responded_at'] and public['eta'] and public['accepted_by'] and not public.get('departed_at')
        assert public['eta']==detail(aid,4)['eta']
        assert 'timeline' not in public and 'contacts' not in public
        step(aid,3,'DEPART',etaMinutes=7)
        assert api(9,'GET','/resident/home')['alert']['departed_at']
        step(aid,3,'ARRIVE')
        assert api(9,'GET','/resident/home')['alert']['arrived_at']
        assert detail(aid,4)['arrived_at']
        no_owner=api(10,'POST','/resident/sos',dict(requestId=uuid4().hex))
        assert detail(no_owner,6)['escalated_at']
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE event_key='escalate:{no_owner}' AND user_id=910006")=='1'
        family_id=api(4,'POST','/elder/sos',dict(elderId='920001'))['alertId']
        assert detail(family_id,3)['business_source']=='SOS'
        assert detail(create(),3)['business_source']=='AI'
        print('PASS: resident binding, legacy scopes, SOS idempotency, assignment, authorized family, ETA, departure, arrival, escalation and legacy AI ingest')
    finally:
        server.terminate()
        server.wait(timeout=25)
        client.sessions.clear()


def exercise_browser(spec='resident.spec.ts'):
    frontend=lab.BACKEND.parent/'frontend'
    env=dict(os.environ, FRONTEND_URL=lab.FRONTEND_URL, BACKEND_ORIGIN=f'http://127.0.0.1:{lab.PORT}', CARE_RESIDENT_E2E='1')
    env.pop('DB_PASSWORD', None)
    with (lab.FOLDER/'resident-vite.log').open('wb') as log:
        vite=subprocess.Popen(['node','node_modules/vite/bin/vite.js','--host','127.0.0.1','--port',str(lab.FRONTEND_PORT),'--strictPort'],cwd=frontend,env=env,stdout=log,stderr=subprocess.STDOUT)
    try:
        for _ in range(40):
            try:
                if client.requests.get(lab.FRONTEND_URL+'/login',timeout=1).ok: break
            except client.requests.RequestException:
                time.sleep(.5)
        subprocess.run(['node','node_modules/@playwright/test/cli.js','test','e2e/'+spec,'--output',str(lab.FOLDER/'resident-browser')],cwd=frontend,env=env,check=True)
        return client.api(9,'GET','/resident/home')['alert']['id']
    finally:
        vite.terminate()
        vite.wait(timeout=20)


if __name__=='__main__':
    run()
