from check_repairs import api
from datetime import datetime,timedelta
from uuid import uuid4
from concurrent.futures import ThreadPoolExecutor


def create(elder=920001):
    key = uuid4().hex
    body = dict(elderName='测试',elderId=elder,detectionTaskId=key,eventId=7,startFrame=1,endFrame=91,confidence=.87)
    # Authenticate before the two simultaneous writes, using the same event key.
    api(1,'GET','/care/residents')
    with ThreadPoolExecutor(max_workers=2) as pool:
        result=list(pool.map(lambda _:api(1,'POST','/alert/create',body),range(2)))
    aid=result[0]
    assert result[1]==aid
    assert api(1,'POST','/alert/create',body)==aid
    return str(aid)


def step(aid,n,action,code=200,note='联合回归',**kw):
    api(n,'POST',f'/alert/{aid}/workflow',dict(action=action,note=note,severity='SEVERE',**kw),code)


def detail(aid,n=1):
    return api(n,'GET',f'/alert/{aid}/timeline')


def run():
    api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
    aid=create()
    print('AI',aid)
    row=detail(aid,3)
    assert row['workflow_node']=='WAIT' and row['owner_user_id']==910003
    assert datetime.fromisoformat(row['response_due'])-datetime.fromisoformat(row['create_time'])==timedelta(minutes=3)
    assert not row['escalated_at']
    assert [p['phone'] for p in row['contacts']]==['13999910004']
    assert 'contacts' not in detail(aid,4)
    assert any(i['id']==aid for i in api(3,'GET','/work-center/items?type=ALERT&size=200')['list'])
    for path in ['process/'+aid,'ignore/'+aid,'batch-process','batch-ignore']:
        api(1,'PUT','/alert/'+path,dict(ids=[aid],handleNote='旧版'),409)
    api(5,'GET',f'/alert/{aid}/timeline',code=403)
    step(aid,4,'ACCEPT',403)
    step(aid,3,'ACCEPT')
    step(aid,3,'ACCEPT',409)
    step(aid,3,'ARRIVE')
    step(aid,3,'FALSE_ALARM',400,note='')
    step(aid,3,'FALSE_ALARM')
    step(aid,6,'RETURN')
    step(aid,3,'FALL')
    step(aid,3,'RESOLVE')
    def approve(n):
        from check_repairs import sessions,BASE
        return sessions[n].post(BASE+f'/alert/{aid}/workflow',json=dict(action='APPROVE',note='通过'),timeout=10).json()['code']
    with ThreadPoolExecutor(max_workers=2) as pool:
        assert sorted(pool.map(approve,[1,6]))==[200,409]
    row=detail(aid)
    assert row['workflow_node']=='FOLLOW'
    assert datetime.fromisoformat(row['follow_due'])-datetime.fromisoformat(row['resolved_at'])==timedelta(hours=24)
    step(aid,3,'FOLLOW')
    assert detail(aid)['workflow_node']=='CLOSED'
    assert set(detail(aid,4))=={'id','name','elderId','label','created'}
    sos=api(4,'POST','/elder/sos',dict(elderId=920001))['alertId']
    print('SOS',sos)
    step(sos,6,'ACCEPT')
    step(sos,6,'FALSE_ALARM')
    step(sos,6,'APPROVE',403)
    step(sos,1,'APPROVE')
    assert detail(sos)['workflow_node']=='CLOSED' and not detail(sos)['follow_due']
    loose=create(920003)
    assert detail(loose)['escalated_at']
    print('OK',loose)


if __name__=='__main__':
    run()
