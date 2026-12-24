"""Scoped task, approval, consultation and multi-role work-center regression on E2E data."""
from check_repairs import api, sessions, BASE
from datetime import datetime,timedelta
from concurrent.futures import ThreadPoolExecutor


def work(n, kind, tab='todo'):
    rows=api(n,'GET',f'/work-center/items?tab={tab}&type={kind}&size=200')['list']
    assert len({(x['type'],x['id'],x['node']) for x in rows})==len(rows)
    return {i['id']:i for i in rows}


def run():
    for who in range(1,8):
        summary=api(who,'GET','/work-center/summary')
        assert summary['total']==api(who,'GET','/work-center/items')['total']
        assert 'serverTime' in summary
    api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
    api(3,'GET','/elder/920001/primary-caregiver',code=403)
    api(6,'GET','/elder/920002/primary-caregiver',code=403)
    now=datetime.now().replace(microsecond=0)
    payload=dict(taskType='VISIT',content='跨日回归',elderId=920001,elderName='E2E 南昌老人',handlerId=910003,taskDate=(now-timedelta(days=1)).isoformat())
    task=api(6,'POST','/schedule/task',payload)
    assert str(task) in work(3,'TASK') and str(task) in work(6,'TASK','mine')
    assert api(3,'GET',f'/schedule/task/{task}')['handlerId']==910003
    unrelated=api(1,'POST','/schedule/task',dict(payload,elderId=920002,handlerId=None))
    for n in (2,3,6):
        assert str(unrelated) not in work(n,'TASK','todo')
        api(n,'GET',f'/schedule/task/{unrelated}',code=404)
        api(n,'PUT',f'/schedule/task/{unrelated}/process',dict(taskStatus='completed'),400)
    def complete(n):
        return sessions[n].put(BASE+f'/schedule/task/{task}/process',json=dict(taskStatus='completed',handleResult='联调'),timeout=10).json()['code']
    with ThreadPoolExecutor(2) as pool:
        results=sorted(pool.map(complete,[3,6]))
        assert results==[200,409],results
    for first,second in ((6,3),(3,6)):
        task=api(6,'POST','/schedule/task',payload)
        assert complete(first)==200 and complete(second)==409
        saved=api(3,'GET',f'/schedule/task/{task}')
        assert saved['assignedUserId']==910003 and saved['handlerId']==910000+first
    assert str(task) not in work(3,'TASK')
    for person,manager,endpoint,kind in [(3,6,'caregiver','LEAVE'),(2,1,'expert','EXPERT_APPLY')]:
        fmt='%Y-%m-%dT%H:%M:%S' if person==3 else '%Y-%m-%d %H:%M:%S'
        url='/'+endpoint+'/schedule/apply'
        req=dict(applyType='LEAVE',startTime=(now+timedelta(days=2)).strftime(fmt),endTime=(now+timedelta(days=3)).strftime(fmt),reason='虚构申请')
        app=api(person,'POST',url,req)
        assert str(app) in work(person,kind,'mine')
        assert work(manager,kind)[str(app)]['due'] is None
        url+=f'/{app}/review';approve=dict(status='APPROVED',comment='回归通过')
        api(person,'PUT',url,approve,403)
        api(manager,'PUT',url,approve)
        api(manager,'PUT',url,approve,409)
        assert str(app) in work(manager,kind,'done') and str(app) not in work(manager,kind)
    req=dict(type='CONSULT',elderId=920001,serviceUserId=910002)
    api(5,'POST','/chat/conversations',req,403)
    conv=api(4,'POST','/chat/conversations',req)
    url=f'/chat/conversations/{conv}/messages'
    api(4,'POST',url,dict(content='联调咨询'))
    assert str(conv) in work(2,'CONSULT') and str(conv) in work(4,'CONSULT','mine')
    assert str(conv) not in work(7,'CONSULT','related')
    api(7,'GET',url,code=403)
    api(2,'POST',url,dict(content='测试答复'))
    assert str(conv) not in work(2,'CONSULT') and str(conv) in work(2,'CONSULT','done')
    print('OK five roles, tasks, approvals, chat',task,conv)


if __name__=='__main__':run()
