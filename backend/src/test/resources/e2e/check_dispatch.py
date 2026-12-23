from concurrent.futures import ThreadPoolExecutor
import care_suite as lab
import check_repairs as client
from check_alarm import create, step, detail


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
    """)
    client.BASE=f'http://127.0.0.1:{lab.PORT}/api'
    server=lab.start('dispatch')
    try:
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
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__=='__main__':
    run()
