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
    exercise(create())
    check_sos()


def exercise(aid):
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
    step(aid,3,'RESOLVE',400)
    step(aid,3,'HANDOVER')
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
    case_id = int(detail(aid,6)['case']['id'])
    manager_case = api(6,'GET',f'/care/cases/{case_id}')
    assert manager_case['adviceStatus']=='PENDING' and manager_case['materialStatus']=='PENDING'
    api(3,'GET',f'/care/cases/{case_id}')
    api(7,'GET',f'/care/cases/{case_id}',code=403)
    consent=api(6,'GET','/care/consents?elderId=920001')['history']
    for item in ['ADVICE','MEDICAL','CONFIRM']:
        current=next((x for x in consent if x['item']==item and x['familyUserId']==910004),None)
        if not current or not current['granted']:
            api(6,'POST','/care/consents',dict(elderId=920001,familyUserId=910004,item=item,granted=True,evidence='隔离测试主管登记家属授权'))
    api(6,'POST',f'/care/cases/{case_id}/actions',dict(action='ASSIGN_EXPERT',note='虚构测试事件专家建议',expertUser=910002,due=(datetime.now()+timedelta(days=1)).replace(microsecond=0).isoformat(),requestId='case-expert-'+aid))
    api(2,'GET',f'/care/cases/{case_id}')
    api(2,'POST',f'/care/cases/{case_id}/actions',dict(action='ADVICE',note='建议由医疗机构评估后安排安全起居随访。',requestId='case-advice-'+aid))
    url=f'/care/cases/{case_id}'
    actions=url+'/actions'
    assert 'advice' not in api(4,'GET',url)
    review=api(6,'GET',url)
    api(6,'POST',actions,dict(action='APPROVE_ADVICE',note='主管核对通过',adviceId=review['adviceId'],requestId='approve-advice-'+aid))
    advised=api(4,'GET',f'/care/cases/{case_id}')
    assert advised['advice'].startswith('建议由医疗机构')
    from check_repairs import sessions,BASE,photo
    upload=sessions[4].post(BASE+f'/care/cases/{case_id}/materials',data={'institution':'E2E 虚构测试医院','visited':datetime.now().replace(microsecond=0).isoformat(),'kind':'TREATMENT'},files={'file':photo('purple')},timeout=15).json()
    assert upload['code']==200,upload
    material_id=upload['data']['id']
    material_url=f'/care/cases/{case_id}/materials/{material_id}'
    assert sessions[4].get(BASE+material_url,timeout=10).status_code==200
    api(7,'GET',material_url,code=403)
    api(6,'POST',material_url+'/review',dict(action='MATERIAL_REVIEW',note='仅核对材料来源和完整性',requestId='case-material-review-'+aid))
    api(4,'POST','/care/consents/family',dict(elderId=920001,item='MEDICAL',granted=False,evidence='测试撤回材料权限'))
    api(4,'GET',material_url,code=403)
    api(6,'POST','/care/consents',dict(elderId=920001,familyUserId=910004,item='MEDICAL',granted=True,evidence='恢复隔离测试材料权限'))
    api(4,'POST',f'/care/cases/{case_id}/actions',dict(action='CONFIRM_PLAN',note='已阅读建议',version=0,requestId='bad-plan-'+aid),409)
    now=datetime.now().replace(microsecond=0)
    plan=dict(action='PLAN',note='协商电话回访任务',version=0,taskKind='CALL',title='次日电话回访',assignee=910003,taskDue=(now+timedelta(days=1)).isoformat(),requestId='case-plan-'+aid)
    api(6,'POST',f'/care/cases/{case_id}/actions',plan)
    api(4,'POST',actions,dict(action='DECLINE_PLAN',version=1,note='调整时间',due=plan['taskDue'],requestId='decline-'+aid))
    api(6,'POST',actions,dict(plan,version=1,requestId='revise-'+aid,title='调整后电话回访'))
    confirm=dict(action='CONFIRM_PLAN',note='家属代表确认',version=2,requestId='confirm-'+aid)
    api(4,'POST',actions,dict(confirm,version=1,requestId='stale-'+aid),409)
    api(4,'POST',actions,confirm)
    approval=dict(action='APPROVE_PLAN',version=2,note='主管核对',requestId='approval-'+aid)
    for _ in range(2): api(6,'POST',actions,approval)
    api(6,'POST',actions,dict(action='ARCHIVE',note='未执行',requestId='early-'+aid),409)
    tasks={t['version']:t for t in api(6,'GET',url)['tasks']}
    assert not tasks[1]['completed']
    task=tasks[2]
    api(3,'POST',f'/care/cases/{case_id}/actions',dict(action='COMPLETE_TASK',note='已电话联系，老人情况稳定',taskId=task['id'],requestId='case-task-'+aid))
    api(6,'POST',f'/care/cases/{case_id}/actions',dict(action='ARCHIVE',note='资料和任务已核对',requestId='case-archive-'+aid))
    assert api(6,'GET',f'/care/cases/{case_id}')['state']=='ARCHIVED'
    api(6,'POST',f'/care/cases/{case_id}/actions',dict(action='ADDENDUM',note='归档后补充的回访说明',requestId='case-addendum-'+aid))
    api(7,'POST',f'/care/cases/{case_id}/actions',dict(action='ADDENDUM',note='越权补充',requestId='bad-addendum-'+aid),code=403)
    assert detail(aid,4)['progress'] and not {'timeline','handle_note','handover_note','contacts'}.intersection(detail(aid,4))
    rows=api(1,'GET','/fall/list?elderId=920001&size=200')['list']
    record, = [r for r in rows if r.get('alertId')==aid]
    path='/fall/'+str(record['id'])
    assert api(1,'GET',path)['alertId']==aid
    api(1,'PUT',path,dict(id=record['id'],cause='模拟更改'),code=400)
    api(1,'DELETE',path,code=400)
    print('OK immutable fall record and archived care',aid,case_id)


def check_sos():
    sos=api(4,'POST','/elder/sos',dict(elderId=920001))['alertId']
    print('SOS',sos)
    step(sos,6,'ACCEPT',403)
    step(sos,3,'ACCEPT')
    step(sos,6,'FALSE_ALARM')
    step(sos,6,'APPROVE',403)
    step(sos,1,'APPROVE')
    assert detail(sos)['workflow_node']=='CLOSED' and not detail(sos)['follow_due']
    loose=create(920003)
    assert detail(loose)['escalated_at']
    print('OK',loose)


if __name__=='__main__':
    run()
