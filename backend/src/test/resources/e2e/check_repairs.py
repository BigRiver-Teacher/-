"""Run against a migrated isolated E2E service with project fixtures. Requires requests and Pillow."""
from io import BytesIO
import json
import uuid
import requests
from PIL import Image

BASE = 'http://127.0.0.1:18091/api'


def api(n, method, path, body=None, code=200, **kwargs):
    if n not in sessions:
        session = requests.Session()
        session.trust_env = False
        login = session.post(BASE+'/auth/login', json={'phone': '1399991000'+str(n), 'password': '123456'}, timeout=10).json()
        assert login['code'] == 200, login.get('message')
        session.headers.update(Authorization='Bearer '+login['data']['token'])
        sessions[n] = session
    response = sessions[n].request(method, BASE+path, json=body, timeout=15, **kwargs)
    result = response.json()
    assert result.get('code', response.status_code) == code, (path, code, response.status_code, result.get('message'))
    return result.get('data')


sessions = {}


def photo(color):
    data = BytesIO()
    Image.new('RGB', (128, 96), color).save(data, 'PNG')
    return color+'.png', data.getvalue(), 'image/png'


def run():
    tag = uuid.uuid4().hex
    payload = dict(elderName='E2E 南昌老人', elderId=920001, detectionTaskId=tag, eventId=1,
                   startFrame=3, endFrame=48, confidence=.94, level='urgent', videoId='abc.mp4', modelVersion='V2')
    api(1,'POST','/alert/create',dict(payload,endFrame=2),400)
    aid = api(1,'POST','/alert/create',payload)
    assert aid == api(1,'POST','/alert/create',payload)
    second = api(1,'POST','/alert/create',dict(payload,eventId=2))
    assert aid != second
    for who in (1,3):
        rows = api(who,'GET','/alert/list?level=high&size=100')['list']
        row = next(r for r in rows if str(r['id'])==str(aid))
        assert row['priority']=='high' and row['eventId']==1 and row['detectionTaskId']==tag
    api(4,'GET','/alert/list',code=403)
    review = f'/alert/{aid}/verification'
    api(3,'GET',review,code=403)
    api(1,'POST',review,dict(result='FALSE_ALARM'),400)
    workflow = f'/alert/{aid}/workflow'
    api(1,'POST',workflow,dict(action='ACCEPT'),403)
    api(3,'POST',workflow,dict(action='ACCEPT',expectedVersion=1))
    api(1,'POST',workflow,dict(action='FALSE_ALARM',expectedVersion=1,note='主动坐下'))
    audit = api(1,'GET',review)
    assert audit[0]['reviewerId']==910001 and audit[0]['reason']=='主动坐下'
    from check_alarm import step
    step(aid,6,'APPROVE')
    step(second,3,'ACCEPT')
    step(second,3,'FALSE_ALARM')
    step(second,6,'APPROVE')
    api(1,'POST','/space',dict(code=tag,name='测试居室'+tag[:4],building='测试楼',floor='1层',elderId=920001,
                               elderName='E2E 南昌老人',occupancyStatus='occupied',facilities=[],risks=[]))
    sid = next(r['id'] for r in api(1,'GET','/space/list?size=200')['list'] if r['code']==tag)
    record = dict(spaceId=sid,requestId=tag,inspector='测试巡检',type='MONTHLY',result='需整改')
    part = ('record',('data.json',json.dumps(record),'application/json'))
    before = [('before',photo('red')),('before',photo('blue'))]
    api(1,'POST','/space/inspection',files=[part,*before,('after',('bad.png',b'bad','image/png'))],code=400)
    assert not api(1,'GET',f'/space/{sid}')['inspectionHistory']
    for _ in range(2):
        saved = api(1,'POST','/space/inspection',files=[part,*before])
        assert saved['safetyRating']=='B'
    records = api(3,'GET',f'/space/{sid}')['inspectionHistory']
    assert len(records)==1 and len(records[0]['attachments'])==2
    iid = records[0]['id']
    for _ in range(2):
        api(3,'POST',f'/space/inspection/{iid}/files?phase=AFTER',files={'files':photo('green')})
    detail = api(1,'GET',f'/space/{sid}')
    assert detail['space']['safetyRating']=='B'
    items = detail['inspectionHistory'][0]['attachments']
    assert [a['phase'] for a in items]==['BEFORE','BEFORE','AFTER']
    path = '/space/inspection/files/'+str(items[-1]['id'])
    assert sessions[3].get(BASE+path,timeout=10).content==photo('green')[1]
    api(4,'GET',path,code=403)
    assert requests.get(BASE+path,timeout=10).status_code==401
    for result, grade in [('合格','A'),('FAIL','C'),('NEED_FIX','B')]:
        saved = api(1,'POST','/space/inspection',dict(record,requestId=uuid.uuid4().hex,result=result))
        assert saved['safetyRating']==grade==api(1,'GET',f'/space/{sid}')['space']['safetyRating']
    api(1,'POST','/space/inspection',dict(record,result='UNKNOWN',requestId=None),400)
    filtered=api(1,'GET','/space/list?safetyRating=B&size=200')['list']
    assert any(r['id']==sid and r['safetyRating']=='B' for r in filtered)
    print('OK alerts, inspections, attachments', aid, sid)
    return sid,path


if __name__ == '__main__':
    run()
