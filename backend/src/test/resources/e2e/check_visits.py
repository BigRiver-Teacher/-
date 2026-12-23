"""Use the isolated, migrated E2E fixtures plus a second linked family and unassigned elder."""
from check_repairs import api, photo, sessions, BASE
from datetime import datetime,timedelta
import requests


def consent(item,user,grant):
    existing=api(6,'GET','/care/consents?elderId=920001')['history']
    current=next((v for v in existing if v['item']==item and v['familyUserId']==user),None)
    if bool(current and current['granted'])!=grant:
        api(6,'POST','/care/consents',dict(elderId=920001,item=item,familyUserId=user,granted=grant,evidence='虚构测试授权登记'))


def plan(minutes=1):
    start=datetime.now().replace(microsecond=0)
    return dict(elderId=920001,address='测试地址',items=['MEAL','DAILY','HEALTH'],starts=start.isoformat(),ends=(start+timedelta(minutes=minutes)).isoformat())


def run():
    api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
    data=plan()
    api(6,'POST','/care/visits',dict(data,elderId=920003),400)
    api(6,'POST','/care/visits',dict(data,elderId=920002),403)
    vid=api(6,'POST','/care/visits',data)
    print('visit',vid)
    api(1,'POST','/care/visits',data,400)
    prefix=f'/care/visits/{vid}'
    def send(path,body=None,code=200):return api(3,'POST',prefix+'/'+path,body,code)
    def upload(item,code=200):api(3,'POST',f'/care/photos?visitId={vid}&item={item}',code=code,files={'file':photo('blue')})
    send('checkins',dict(kind='OUT'),409)
    upload('MEAL',409)
    send('checkins',dict(kind='IN'))
    send('checkins',dict(kind='IN'),409)
    consent('MEAL',0,False)
    upload('MEAL',403)
    for item in ['MEAL','DAILY']:
        consent(item,0,True)
        upload(item)
    consent('MEAL',910004,True)
    send('items',dict(item='DAILY',status='PARTIAL'),400)
    send('items',dict(item='MEAL',status='DONE',note='午餐'))
    send('items',dict(item='DAILY',status='PARTIAL',note='仅清扫客厅'))
    send('items',dict(item='HEALTH',status='DONE'))
    obs=dict(mental='良好',food='较少',sleep='正常',mobility='需要搀扶',mood='平稳',medication='已提醒',discomfort='有',severity='IMPORTANT')
    send('observation',obs,400)
    send('observation',dict(obs,note='内部异常说明'))
    send('submit',code=409)
    send('checkins',dict(kind='OUT'),400)
    send('checkins',dict(kind='OUT',reason='测试提前离开'))
    send('checkins',dict(kind='OUT'),409)
    upload('MEAL',409)
    send('submit')
    send('submit',code=409)
    v=api(6,'GET',prefix)
    assert v['status']=='COMPLETED' and len(v['checkins'])==2
    assert {e['kind'] for e in v['exceptions']}=={'SHORT','HEALTH','ITEM_DAILY'}
    for e in v['exceptions']:
        url='/care/exceptions/'+str(e['id'])+'/review'
        api(6,'POST',url,dict(note='异常已跟进'))
        api(6,'POST',url,dict(note='再次处理'),409)
    assert api(4,'GET','/elder/portal/care?elderId=920003')['total']==0
    assert any(r['id']==vid for r in api(4,'GET','/elder/portal/care?elderId=920001')['list'])
    path=f'/elder/portal/care/{vid}'
    api(5,'GET',path,code=403)
    api(4,'GET',path+'?elderId=920003',code=403)
    family=api(4,'GET',path+'?elderId=920001')
    assert 'note' not in family['observation'] and 'exceptions' not in family
    photos=[p['id'] for i in family['items'] for p in i.get('photos',[])]
    assert len(photos)==1 and not any(i.get('photos') for i in api(7,'GET',path)['items'])
    url='/care/photos/'+str(photos[0])
    result=sessions[4].get(BASE+url,timeout=10)
    assert result.content==photo('blue')[1] and 'no-store' in result.headers['Cache-Control']
    api(7,'GET',url,code=403)
    assert requests.get(BASE+url,timeout=10).status_code==401
    consent('MEAL',910004,False)
    api(4,'GET',url,code=403)
    api(4,'POST',path+'/feedback',{})
    api(4,'POST',path+'/feedback',dict(rating=5,feedback='满意'))
    api(4,'POST',path+'/feedback',dict(rating=4),409)
    assert api(4,'GET',path)['feedback']['rating']==5
    print('OK service and privacy',vid)


def normal(after_plan):
    import time
    data=plan()
    vid=api(6,'POST','/care/visits',data)
    after_plan()
    path=f'/care/visits/{vid}'
    assert any(x['id']==str(vid) for x in api(3,'GET','/work-center/items?type=VISIT')['list'])
    api(3,'POST',path+'/checkins',dict(kind='IN'))
    started=time.monotonic()
    consent('MEAL',0,True)
    consent('MEAL',910004,True)
    api(3,'POST',f'/care/photos?visitId={vid}&item=MEAL',files={'file':photo('green')})
    for item in data['items']:
        api(3,'POST',path+'/items',dict(item=item,status='DONE',note='足时服务测试'))
    api(3,'POST',path+'/observation',dict(mental='良好',food='正常',sleep='正常',mobility='独立活动',mood='平稳',medication='无需提醒',discomfort='无',severity='NORMAL'))
    time.sleep(max(0,61-(time.monotonic()-started)))
    api(3,'POST',path+'/checkins',dict(kind='OUT'))
    api(3,'POST',path+'/submit')
    internal=api(6,'GET',path)
    assert not internal['exceptions'] and internal['duration_seconds']>=60
    family=f'/elder/portal/care/{vid}'
    public=api(4,'GET',family+'?elderId=920001')
    assert all(public[k]==internal[k] for k in ['checkin_at','checkout_at','caregiver','duration_seconds','status'])
    assert sum(len(x.get('photos',[])) for x in public['items'])==1
    api(4,'POST',family+'/feedback',dict(rating=5,feedback='已确认服务'))
    assert api(3,'GET',path)['feedbacks'][0]['rating']==5
    assert api(4,'GET','/elder/portal/care?elderId=920001&size=1')['seconds']>=60
    print('OK full duration, no exception, authorized photo and feedback',vid,internal['duration_seconds'])


if __name__=='__main__':
    run()
