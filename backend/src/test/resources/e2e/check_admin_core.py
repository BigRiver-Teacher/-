"""Run with a packaged backend and DB_PASSWORD. Only creates a fresh care_suite test schema."""
import json
import socket
import check_repairs
from datetime import date, timedelta
import care_suite as suite
from check_repairs import api, photo, sessions, BASE


def check():
    assert suite.DATABASE.startswith('zx_v1_test_')
    suite.sql("""
      INSERT INTO elder(name,age,deleted,care_community) VALUES
      ('同名验证',76,0,'甲社区'),('同名验证',89,0,'乙社区');
    """)
    people = api(1, 'GET', '/elder/list?name=同名验证')['list'][-2:]
    assert [p['community'] for p in people] == ['甲社区','乙社区']
    a, b = [p['id'] for p in people]
    now = date.today().isoformat() + 'T10:00:00'
    for path, payload in [
        ('gait', dict(date=now, speed=1.1, result='NORMAL', name='错误姓名')),
        ('health-note', dict(recordTime=now, noteType='DAILY', importance='NORMAL', content='健康记录', fallowStatus='PENDING')),
        ('fall', dict(fallTime=now, severity='MILD', injuryPart='手臂', recoverStatus='RECOVERING')),
    ]:
        api(1, 'POST', '/' + path, payload, 400)
        for elder in (a, b):
            body = dict(payload, elderId=elder, elderName='错误姓名')
            record = api(1, 'POST', '/' + path, body)
            records = api(1, 'GET', f'/{path}/list?elderId={elder}')
            assert records['total'] == 1
            row = records['list'][0]
            assert row['elderId'] == elder and (row.get('elderName') or row.get('name')) == '同名验证'
            if path == 'fall':
                assert row['injuryPart'] == '手臂'
                api(1, 'PUT', f'/fall/{record}', dict(body, id=record, elderId=b if elder == a else a), 400)
                api(1, 'PUT', f'/fall/{record}', dict(body, id=record, treatment='冷敷'))
                assert api(1, 'GET', f'/fall/{record}')['elderId'] == elder
    print('PASS 同名老人、首条记录、编辑归属、受伤部位')

    tomorrow = (date.today() + timedelta(days=1)).isoformat()
    yesterday = (date.today() - timedelta(days=1)).isoformat()
    for day in [yesterday, tomorrow]:
        task = api(1, 'POST', '/schedule/task', dict(taskType='HEALTH_CHECK', taskDate=day+' 23:59:59',
                  elderId=a, elderName='同名验证', content='跨日测试'))
        rows = api(1,'GET',f'/schedule/tasks?date={day}&elderId={a}')
        assert rows['total'] == 1 and rows['list'][0]['id'] == task
    query = f'?startDate={yesterday}&endDate={tomorrow}&elderId={a}&taskStatus=pending&size=1'
    assert api(1, 'GET', '/schedule/tasks'+query+'&page=2')['list'][0]['id'] == task
    assert api(1, 'GET', '/schedule/tasks/stats'+query)['pending'] == 2
    api(1,'PUT',f'/schedule/task/{task}/process',dict(taskStatus='completed',handleResult='完成'))
    assert api(1, 'GET', '/schedule/tasks/stats'+query)['pending'] == 1
    print('PASS 跨日、未来任务、分页、全量统计、按 ID 完成')

    ids = [str(api(1,'POST','/alert/create',dict(elderId=a,elderName='同名验证',alertTime=now,alertType='FALL',level='medium')))
           for _ in range(9)]
    def alerts():
        return api(1,'GET','/alert/list?elderName=同名验证&size=500')['list']
    target = api(1,'GET','/alert/list?elderName=同名验证&size=5&page=2')['list'][0]['id']
    api(1, 'PUT', '/alert/ignore/'+target)
    assert next(r for r in alerts() if r['id']==target)['status']=='ignored'
    others = [i for i in ids if i != target]
    assert all(r['status']=='pending' for r in alerts() if r['id'] in others)
    api(1,'PUT','/alert/batch-ignore',dict(ids=[others[0], '9223372036854775806']),409)
    assert next(r for r in alerts() if r['id']==others[0])['status']=='pending'
    api(1,'PUT','/alert/batch-read',dict(ids=others[:2]))
    assert all(r['read'] for r in alerts() if r['id'] in others[:2])
    api(1,'PUT','/alert/batch-process',dict(ids=others[:2],handle='测试员',handleNote='核查'))
    assert all(r['status']=='resolved' and r['handleNote']=='核查' for r in alerts() if r['id'] in others[:2])
    flow = api(1,'POST','/alert/create',dict(elderId=920001, detectionTaskId='core'+str(a), eventId=1,
                 startFrame=1, endFrame=2, confidence=.9, elderName='E2E 南昌老人'))
    api(1,'PUT',f'/alert/ignore/{flow}',code=409)
    suite.sql(f"""INSERT INTO schedule_task(task_code,task_type,elder_id,elder_name,priority,task_status,
        trigger_reson,relate_alert_code,task_date,business_type,business_id)
        VALUES('FOLLOW-{flow}','FOLLOW',920001,'E2E 南昌老人','important','pending','回访验证',
        '{flow}','{tomorrow} 09:30:00','FOLLOW',{flow})""")
    follow = api(1,'GET',f'/schedule/tasks?date={tomorrow}&taskType=FOLLOW')['list'][0]
    assert follow['relateAlertCode'] == str(flow) and follow['taskDate'].startswith(tomorrow)
    api(1,'PUT',f"/schedule/task/{follow['id']}/process",dict(taskStatus='completed'),409)
    print('PASS 未来回访、第二页告警、批量失败回滚、已读持久化、处置流程保护')

    body = dict(elderName='台账核验', alertType='FALL', action='上门', description='测试', result='待跟进', community='测试社区')
    def part(data):
        return ('record', ('record.json',json.dumps(data),'application/json'))
    suite.sql('ALTER TABLE community_record AUTO_INCREMENT=2134916575112286209')
    image = photo('red')
    api(1,'POST','/community',files=[part(body), ('files', image), ('files', ('bad.jpg',b'bad','image/jpeg'))],code=400)
    api(1,'POST','/community',files=[part(body)]+[('files',image)]*6,code=400)
    ident = api(1,'POST','/community',files=[part(body), ('files',image)])
    assert isinstance(ident, str) and int(ident) > 2**53
    def attachments():
        record = next(r for r in api(1,'GET','/community/list?size=100')['list'] if r['id']==ident)
        return json.loads(record['attachments'])
    kept = attachments()
    path = f'/community/{ident}'
    download = path+'/attachments/'+kept[0].split(':')[0]
    assert sessions[1].get(BASE+download, timeout=10).content == image[1]
    api(4,'GET',download,code=403)
    api(1,'PUT',path,dict(body,description='只改文字'))
    assert attachments() == kept
    api(1,'PUT',path,files=[part(dict(body,attachments=kept)), ('files',photo('blue'))])
    assert len(attachments()) == 2
    api(1,'PUT',path,dict(body,attachments=[]))
    assert attachments() == []
    api(1,'GET',download,code=404)
    print('PASS 附件校验、下载、访问控制、保留、增补及移除')


if __name__ == '__main__':
    # 使用独立端口，以免把写入请求发往正在运行的演示服务。
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        suite.PORT = probe.getsockname()[1]
    check_repairs.BASE = BASE = f'http://127.0.0.1:{suite.PORT}/api'
    print(suite.DATABASE, suite.FOLDER)
    suite.fixtures()
    server = suite.start('admin-core')
    try:
        check()
    finally:
        server.terminate()
        server.wait(timeout=25)
