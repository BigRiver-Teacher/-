"""Exercise per-task photo evidence against the isolated care-suite database."""
from datetime import datetime, timedelta
import uuid
from check_repairs import api, photo, sessions, BASE
from PIL import Image
from io import BytesIO


def run():
    now = datetime.now().replace(microsecond=0) + timedelta(minutes=30)
    request_id = uuid.uuid4().hex
    visit = api(6, 'POST', '/care/visits', {
        'elderId': 920001, 'address': '测试家务服务地址', 'items': ['CLEAN'],
        'starts': now.isoformat(), 'ends': (now + timedelta(minutes=1)).isoformat(),
        'tasks': ['客厅拖地', '厨房台面'], 'requestId': request_id,
    })
    assert visit == api(6, 'POST', '/care/visits', {
        'elderId': 920001, 'address': '测试家务服务地址', 'items': ['CLEAN'],
        'starts': now.isoformat(), 'ends': (now + timedelta(minutes=1)).isoformat(),
        'tasks': ['客厅拖地', '厨房台面'], 'requestId': request_id,
    })
    consent = api(6, 'GET', '/care/consents?elderId=920001')['history']
    for item, family in [('CLEAN', 0), ('CLEAN', 910004)]:
        current = next((x for x in consent if x['item'] == item and x['familyUserId'] == family), None)
        if not current or not current['granted']:
            api(6, 'POST', '/care/consents', {'elderId': 920001, 'item': item, 'familyUserId': family,
                                                   'granted': True, 'evidence': '隔离测试授权'})
    base = f'/care/visits/{visit}'
    api(3, 'POST', base + '/checkins', {'kind': 'IN'})
    internal = api(6, 'GET', base)
    tasks = internal['items'][0]['tasks']
    assert [x['name'] for x in tasks] == ['客厅拖地', '厨房台面']

    def capture(task, phase, color, code=200):
        request = uuid.uuid4().hex
        body = {'visitId': visit, 'taskId': task, 'phase': phase, 'requestId': request}
        api(3, 'POST', '/care/photos/prepare', body)
        ticket = api(3, 'POST', '/care/photos/tickets', body)
        result = api(3, 'POST', f'/care/photos?visitId={visit}&item=CLEAN&photoId={ticket["photoId"]}&requestId={request}',
                     files={'file': photo(color)}, code=code)
        if code != 200:
            return
        replay = api(3, 'POST', f'/care/photos?visitId={visit}&item=CLEAN&photoId={ticket["photoId"]}&requestId={request}', files={'file': photo(color)})
        assert replay == result
        assert result['photoId'] == ticket['photoId'] and result['phase'] == phase
        return ticket['photoId']

    first, second = tasks
    ids = []
    ids.append(capture(first['id'], 'BEFORE', 'red'))
    api(3, 'POST', f'{base}/tasks/{first["id"]}', {'result': 'START', 'requestId': uuid.uuid4().hex})
    api(3, 'POST', f'{base}/tasks/{first["id"]}', {'result': 'DONE', 'requestId': uuid.uuid4().hex}, 400)
    capture(first['id'], 'AFTER', 'red', 400)
    ids.append(capture(first['id'], 'AFTER', 'blue'))
    api(3, 'POST', f'{base}/tasks/{first["id"]}', {'result': 'DONE', 'requestId': uuid.uuid4().hex})
    capture(second['id'], 'BEFORE', 'red', 400)
    ids.append(capture(second['id'], 'BEFORE', 'green'))
    api(3, 'POST', f'{base}/tasks/{second["id"]}', {'result': 'START', 'requestId': uuid.uuid4().hex})
    ids.append(capture(second['id'], 'AFTER', 'yellow'))
    api(3, 'POST', f'{base}/tasks/{second["id"]}', {'result': 'DONE', 'requestId': uuid.uuid4().hex})
    internal = api(6, 'GET', base)
    assert all(len(task['photos']) == 2 for task in internal['items'][0]['tasks'])
    api(4, 'GET', f'/elder/portal/care/{visit}?elderId=920001', code=403)
    api(4, 'GET', '/care/photos/' + ids[0], code=403)
    observation = {'mental': '良好', 'food': '正常', 'sleep': '正常', 'mobility': '独立活动',
                   'mood': '平稳', 'medication': '无需提醒', 'discomfort': '无', 'severity': 'NORMAL'}
    api(3, 'POST', base + '/observation', observation)
    api(3, 'POST', base + '/checkins', {'kind': 'OUT', 'reason': '隔离测试提前签退'})
    api(3, 'POST', base + '/submit')
    public = api(4, 'GET', f'/elder/portal/care/{visit}?elderId=920001')
    assert [len(task['photos']) for task in public['items'][0]['tasks']] == [2, 2]
    assert len(set(ids)) == 4
    delivered = sessions[4].get(BASE + '/care/photos/' + ids[0], timeout=10)
    image = Image.open(BytesIO(delivered.content))
    assert image.format == 'JPEG' and image.height > image.width * 96 // 128
    assert 'no-store' in delivered.headers['Cache-Control']
    api(7, 'GET', '/care/photos/' + ids[0], code=403)
    api(6, 'POST', '/care/consents', {'elderId': 920001, 'item': 'CLEAN', 'familyUserId': 910004,
                                        'granted': False, 'evidence': '隔离测试撤回'})
    api(4, 'GET', '/care/photos/' + ids[0], code=403)
    print('OK two housework tasks, four paired photos, pre-submit gate, family scope and revocation', visit)
