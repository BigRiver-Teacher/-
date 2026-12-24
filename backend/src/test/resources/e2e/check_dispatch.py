from concurrent.futures import ThreadPoolExecutor
import os
import time
from uuid import uuid4
import care_suite as lab
import check_repairs as client
from check_alarm import create, step, detail


def location(aid):
    api = client.api
    path = f'/alert/{aid}/dispatch-location'
    session = dict(sessionId=str(uuid4()), dispatchVersion=1)
    def fix(**changes):
        return dict({**session, 'longitude': 115.12345, 'latitude': 28.12345,
                     'accuracyM': 20, 'measuredMs': int(time.time()*1000)}, **changes)
    api(8,'POST',path+'/start',session,403)
    api(3,'POST',path+'/start',session,409)
    step(aid,3,'ACCEPT',expectedVersion=1,etaMinutes=8)
    assert detail(aid,4)['eta_updated_at']
    assert api(3,'GET',path)['status']=='OFF'
    for actor in (1,2,4,5,7,8):
        api(actor,'GET',path,code=403)
    api(3,'POST',path+'/start',session)
    api(3,'POST',path+'/start',session)
    assert api(6,'GET',path)['status']=='LOCATING'
    api(3,'POST',path+'/fix',fix(accuracyM=501),400)
    api(3,'POST',path+'/fix',fix(longitude=181),400)
    api(3,'POST',path+'/fix',fix(measuredMs=int(time.time()*1000)-16000),400)
    reading=fix()
    api(3,'POST',path+'/fix',reading)
    api(3,'POST',path+'/fix',reading)
    api(3,'POST',path+'/fix',fix(measuredMs=reading['measuredMs']+1),429)
    live=api(6,'GET',path)
    assert live['status']=='LIVE' and live['coordinateSystem']=='WGS84' and live['longitude']==115.12345
    assert live['accuracyM']==20 and live['updatedAt'] and live['expiresAt']
    assert api(9,'GET',f'/resident/alerts/{aid}/dispatch-location')==live
    assert api(9,'GET','/resident/home')['alert']['dispatchLocation']==live
    api(10,'GET',f'/resident/alerts/{aid}/dispatch-location',code=403)
    assert 'dispatchLocation' not in detail(aid,4)
    consent=dict(elderId=920001,familyUserId=910004,item='DISPATCH_LOCATION',evidence='隔离演示授权')
    api(6,'POST','/care/consents',dict(consent,granted=True))
    assert detail(aid,4)['dispatchLocation']==live
    api(6,'POST','/care/consents',dict(consent,granted=False))
    api(4,'GET',path,code=403)
    assert 'dispatchLocation' not in detail(aid,4)
    lab.sql(f'UPDATE care_dispatch_location SET expires_at=DATE_SUB(NOW(),INTERVAL 2 SECOND) WHERE alert_id={aid}')
    expired=api(6,'GET',path)
    assert expired['status']=='EXPIRED' and expired.get('longitude') is None
    api(3,'POST',path+'/fix',fix(),409)
    ended_session=session.copy()
    session['sessionId']=str(uuid4())
    api(3,'POST',path+'/start',session)
    api(3,'POST',path+'/fix',fix())
    api(3,'POST',path+'/stop',ended_session)
    assert api(6,'GET',path)['status']=='LIVE'
    step(aid,6,'TRANSFER',ownerUserId=910008,expectedVersion=1)
    assert lab.sql(f'SELECT COUNT(*) FROM care_dispatch_location WHERE alert_id={aid}')=='0'
    api(3,'POST',path+'/fix',fix(),403)
    step(aid,8,'ACCEPT',expectedVersion=2,depart=True,etaMinutes=7)
    session.update(sessionId=str(uuid4()),dispatchVersion=2)
    api(8,'POST',path+'/start',session)
    api(8,'POST',path+'/fix',fix())
    step(aid,8,'ARRIVE',expectedVersion=2)
    assert api(6,'GET',path)['status']=='ENDED'
    api(8,'POST',path+'/fix',fix(),409)
    assert lab.sql(f'SELECT COUNT(*) FROM care_dispatch_location WHERE alert_id={aid}')=='0'
    cancellation=create()
    step(cancellation,3,'ACCEPT',expectedVersion=1,etaMinutes=7)
    session.update(sessionId=str(uuid4()),dispatchVersion=1)
    path=f'/alert/{cancellation}/dispatch-location'
    api(3,'POST',path+'/start',session)
    api(3,'POST',path+'/fix',fix())
    step(cancellation,3,'FALSE_ALARM',expectedVersion=1)
    assert api(6,'GET',path)['status']=='ENDED'
    assert lab.sql(f'SELECT COUNT(*) FROM care_dispatch_location WHERE alert_id={cancellation}')=='0'
    print('PASS: scope, consent grant/revoke, timestamp and accuracy limits, throttling, expiry, reassignment, cancellation and arrival')


def visits():
    from datetime import datetime,timedelta
    from uuid import uuid4
    api=client.api
    url='/care/visits'
    now=datetime.now().replace(microsecond=0)+timedelta(minutes=5)
    def plan(day):
        start=now+timedelta(days=day)
        return dict(elderId=920001,address='测试地址',starts=start.isoformat(),ends=(start+timedelta(minutes=30)).isoformat(),items=['CLEAN'],tasks=['地面清洁'])
    lab.sql("UPDATE caregiver_schedule_apply SET status='APPROVED' WHERE id=995001")
    batch=dict(plans=[plan(0),plan(1)],requestId=uuid4().hex)
    assert [r['blocked'] for r in api(6,'POST',url+'/preview',batch)]==[False,True]
    api(6,'POST',url+'/batch',batch,400)
    assert lab.sql('SELECT COUNT(*) FROM care_visit')=='0'
    batch.update(plans=[plan(0),plan(7)],requestId=uuid4().hex)
    first,second=api(6,'POST',url+'/batch',batch)
    assert [first,second]==api(6,'POST',url+'/batch',batch)
    assert all(r['blocked'] for r in api(6,'POST',url+'/preview',batch))
    base=f'{url}/{first}'
    change=dict(caregiverId=940008,reason='主管代班',expectedVersion=1,remaining=True,requestId=uuid4().hex)
    for _ in range(2):api(6,'POST',base+'/reassign',change)
    assert api(6,'GET',f'{url}/{second}')['owner_user_id']==910008
    lab.sql(f'UPDATE care_visit SET assigned_until=DATE_SUB(NOW(),INTERVAL 1 SECOND) WHERE id={second}')
    api(8,'POST',f'{url}/{second}/checkins',dict(kind='IN'),403)
    api(3,'POST',base+'/checkins',dict(kind='IN'),403)
    api(8,'POST',base+'/checkins',dict(kind='IN'))
    event=api(8,'POST',base+'/emergency',dict(note='未拍照时发现异常'))
    assert event==api(8,'POST',base+'/emergency')
    assert detail(event,6)['workflow_node']=='WAIT'
    api(6,'POST',base+'/cancel',dict(note='紧急中断'))
    assert api(6,'GET',base)['status']=='TERMINATED'
    replacement=api(6,'POST',url,dict(plan(0),precautions=f'补做服务 #{first}',requestId=uuid4().hex))
    assert replacement!=first
    print('OK leave conflict, atomic batch, duplicate, reassignment, expiry, emergency, replacement')


def run():
    lab.fixtures()
    lab.sql("""
        INSERT INTO user(id,username,password,real_name,role,status,community,phone,deleted)
        SELECT 910008,'qa-second',password,'测试代班','caregiver','active','测试社区','13999910008',0 FROM user WHERE id=910003;
        INSERT INTO caregiver(id,name,age,position,phone,status,create_time,user_id,community)
        VALUES(940008,'测试代班',35,'CAREGIVER','13999940008','ACTIVE',NOW(),910008,'测试社区');
        INSERT INTO elder_caregiver(elder_id,elder_name,caregiver_id,caregiver_name,service_type,start_date,status,create_time,is_deleted)
        VALUES(920001,'E2E 南昌老人',940008,'测试代班','DAILY_CARE',NOW(),'ACTIVE',NOW(),0);
        INSERT INTO user(id,username,password,real_name,role,status,phone,deleted)
        SELECT 910009,'qa-location-resident',password,'测试老人甲','resident','active','13999910009',0 FROM user WHERE id=910004;
        INSERT INTO user(id,username,password,real_name,role,status,phone,deleted)
        SELECT 910010,'qa-location-resident2',password,'测试老人乙','resident','active','13999910010',0 FROM user WHERE id=910004;
        INSERT INTO resident_account(user_id,elder_id) VALUES(910009,920001),(910010,920003);
    """)
    client.BASE=f'http://127.0.0.1:{lab.PORT}/api'
    server=lab.start('dispatch')
    try:
        resident_b=client.requests.Session()
        resident_b.trust_env=False
        login=resident_b.post(client.BASE+'/auth/login',json={'phone':'13999910010','password':'123456'},timeout=10).json()
        assert login['code']==200
        resident_b.headers.update(Authorization='Bearer '+login['data']['token'])
        client.sessions[10]=resident_b
        client.api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
        visits()
        aid=create()
        detail(aid,3)
        def accept(index):
            body=dict(action='ACCEPT',depart=True,etaMinutes=8,expectedVersion=1,requestId=f'dispatch-{aid}-{index}')
            return client.sessions[3].post(client.BASE+f'/alert/{aid}/workflow',json=body,timeout=10).json()['code']
        with ThreadPoolExecutor(max_workers=2) as pool:
            assert sorted(pool.map(accept,[1,2]))==[200,409]
        assert detail(aid,4)['eta']
        step(aid,6,'TRANSFER',ownerUserId=910008,expectedVersion=1)
        assert not detail(aid,4).get('eta')
        step(aid,3,'ARRIVE',403,expectedVersion=1)
        step(aid,8,'ACCEPT',409,expectedVersion=1)
        step(aid,8,'DECLINE',expectedVersion=2)
        assert detail(aid,6)['escalated_at']
        step(aid,6,'TRANSFER',ownerUserId=910003,expectedVersion=3)
        step(aid,3,'ACCEPT',409,expectedVersion=1)
        step(aid,3,'ACCEPT',expectedVersion=4)
        step(aid,3,'UNREACHABLE',expectedVersion=4)
        step(aid,3,'RESOLVE',400,expectedVersion=4)
        step(aid,3,'ARRIVE',expectedVersion=4)
        step(aid,3,'FALL',expectedVersion=4)
        step(aid,3,'HANDOVER',expectedVersion=4)
        step(aid,3,'RESOLVE',expectedVersion=4)
        step(aid,6,'APPROVE',expectedVersion=4)
        assert detail(aid,6)['workflow_node']=='FOLLOW'
        assert lab.sql(f'SELECT COUNT(*) FROM fall_record WHERE alert_id={aid}')=='1'
        print('OK dispatch race, stale requests, decline, escalation, unreachable to fall',aid)
        location(create())
        if os.getenv('CARE_RUN_PLAYWRIGHT')=='1':
            from check_resident import exercise_browser
            browser_alert = client.api(9,'POST','/resident/sos',dict(requestId=uuid4().hex))
            step(browser_alert,3,'ACCEPT',expectedVersion=1,etaMinutes=8,depart=True)
            client.api(6,'POST','/care/consents',dict(elderId=920001,familyUserId=910004,item='DISPATCH_LOCATION',
                granted=True,evidence='隔离浏览器合成坐标演示'))
            os.environ['ZX_DISPATCH_ALERT']=browser_alert
            exercise_browser('dispatch-location.spec.ts')
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__=='__main__':
    run()
