"""Run after check_alarm, check_visits on isolated E2E fixtures."""
from check_repairs import api
from datetime import datetime, timedelta
from concurrent.futures import ThreadPoolExecutor

PATH='/risk/assessments/920001'
REVIEW='/risk/reviews/920001/'
def detail():return api(6,'GET',PATH)
def latest():return detail()['records'][0]
def factor(key):return next(x for x in latest()['basis'] if x['key']==key)
def refresh(_=None):return api(6,'POST',PATH+'/refresh')

def run():
    for n in [2,3,6]:api(n,'GET','/risk/assessments/920002',code=403)
    api(4,'GET',PATH,code=403)
    api(3,'POST',PATH+'/refresh',code=403)
    assert api(2,'GET',PATH)['person']['id']==920001
    first=latest()
    assert len(first['basis'])==6
    now=datetime.now().replace(microsecond=0).isoformat()
    gait=api(6,'POST','/gait',dict(elderId=920001,name='E2E 南昌老人',date=now,speed=0.6,frequency=80,stepLength=45,result='HIGH_RISK',score=0))
    assert factor('gait')['points']==25 and factor('gait')['ref']==str(gait)
    assert factor('health')['points']>=10
    assert factor('fall')['points']==30
    missing={x['key'] for x in latest()['basis'] if x['points'] is None}
    if missing:
        assert latest()['score'] is None and latest()['grade']=='PENDING'
        data={k:{'care':'ALONE','home':'NEED_FIX'}[k] for k in missing}
        note=dict(assessmentId=latest()['id'],opinion='测试资料已核验',data=data)
        api(3,'POST',REVIEW+'VERIFY',note,403)
        api(6,'POST',REVIEW+'VERIFY',note)
    item=latest()
    assert item['score']==sum(x['points'] for x in item['basis']) and item['grade'] in ('EXTREME','HIGH'),item
    with ThreadPoolExecutor(4) as pool:assert set(pool.map(refresh,range(6)))=={item['id']}
    assert latest()['id']==item['id']
    api(2,'POST',REVIEW+'ADVICE',dict(assessmentId=item['id'],opinion='建议关注步态稳定性'))
    assert latest()['id']==item['id']
    reviews=[r for r in detail()['reviews'] if r['kind']=='REVIEW' and not r['reviewed_at']]
    if not any(r['kind']=='REVIEW' and r['reviewed_at'] for r in detail()['reviews']):assert len(reviews)==1
    assert len(reviews)<=1
    if reviews:
        assert api(6,'GET','/work-center/items?type=RISK&elderId=920001')['total']==1
        request=dict(assessmentId=item['id'],opinion='已查阅依据',measures='加强行走陪伴',nextDate=str(datetime.now().date()+timedelta(days=10)))
        api(2,'POST',REVIEW+'REVIEW',request,403)
        api(6,'POST',REVIEW+'REVIEW',request)
        api(6,'POST',REVIEW+'REVIEW',request,409)
        assert refresh()==item['id']
        assert api(6,'GET','/work-center/items?type=RISK&elderId=920001')['total']==0
    fall=api(6,'POST','/fall',dict(elderId=920001,elderName='E2E 南昌老人',fallTime=now,location='客厅',severity='MILD',handler='测试'))
    assert str(fall) in factor('fall')['ref'].split(',') and latest()['id']!=item['id']
    api(6,'GET','/risk/assessments?trend=FLAT')
    print('OK risk',latest()['grade'],latest()['score'],len(detail()['records']))

if __name__=='__main__':run()
