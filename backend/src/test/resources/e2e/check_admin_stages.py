"""Run exclusively against care_suite's fresh MySQL schema and local test service."""

import socket
import time
import requests
import secrets
import os
import hashlib
import io
import zipfile
from xml.etree import ElementTree as ET
import check_repairs as client
from check_repairs import api, photo
import care_suite as suite


def alerts():
    path = '/alert/create'
    form = dict(elderId=920001, elderName='错误姓名', alertType='FALL', description='人工上报')
    urgent = api(1, 'POST', path, form)
    api(1, 'PUT', f'/alert/archive/{urgent}', dict(reason='拒绝未结案'), 409)
    aid = api(1, 'POST', path, dict(form, level='medium'))
    work = '/work-center/items?type=GENERAL_ALERT&size=200'
    assert str(aid) in [r['id'] for r in api(1, 'GET', work)['list']]
    api(1, 'PUT', f'/alert/ignore/{aid}')
    assert str(aid) not in [r['id'] for r in api(1, 'GET', work)['list']]
    api(1, 'PUT', f'/alert/archive/{aid}', dict(reason='已核查'))
    api(1, 'PUT', f'/alert/archive/{aid}', dict(reason='重复归档'), 409)
    archived = api(1, 'GET', '/alert/list?archived=true')['list'][0]
    assert (
        archived['id'] == str(aid)
        and archived['archiveReason'] == '已核查'
        and archived['archivedBy'] == '910001'
    )
    active = api(1, 'GET', '/alert/list')['list']
    assert not any(row['id'] == str(aid) for row in active)
    assert any(
        row['id'] == str(urgent) and row['workflowNode'] == 'WAIT' and row['elderlyName'] != '错误姓名'
        for row in active
    )
    processed = api(1, 'POST', path, dict(form, level='low', description='处理过程核验'))
    note = '处理过程：联系家属，处理结果：已确认'
    api(1, 'PUT', f'/alert/process/{processed}', dict(handler='错误的处理过程', handleNote=note))
    record = next(row for row in api(1, 'GET', '/alert/list')['list'] if row['id'] == str(processed))
    assert record['handler'] == api(1, 'GET', '/user/profile')['realName']
    assert record['handleNote'] == note and record['status'] == 'resolved'
    assert suite.sql(f'SELECT handler_id FROM alert WHERE id={processed}') == '910001'
    path = '/preference/test-push'
    assert api(1, 'POST', path, dict(channel='app', content='渠道验收')) == 'SENT'
    assert api(1, 'POST', path, dict(channel='sms', content='渠道验收')) == 'SIMULATED'
    assert any(r['content'] == '渠道验收' for r in api(1, 'GET', '/notification/list')['list'])
    config = dict(
        channels=[dict(code='app', name='站内', enable=True)],
        levelFilters=[],
        scenes=[],
        silentPeriods=[],
        templates=[],
        receivers=[],
    )
    api(1, 'PUT', '/preference/config', config)
    assert api(1, 'GET', '/preference/config') == config
    contacts = [
        dict(enderName='测试老人' + str(i), familyPhone='13999910000', familyName='测试家属')
        for i in range(20)
    ]
    scenes = [
        dict(name='场景' + str(i), enable=True, channels=['app', 'wechat'], silentMode=False, delayMin=i)
        for i in range(10)
    ]
    # 验证完整配置能跨过旧的 500 字符上限，重置不删除联系人。
    api(1, 'PUT', '/preference/config', dict(config, scenes=scenes, receivers=contacts))
    assert len(api(1, 'GET', '/preference/config')['scenes']) == 10
    api(1, 'POST', '/preference/rest')
    assert len(api(1, 'GET', '/preference/config')['receivers']) == 20
    api(1, 'PUT', '/preference/config', config)
    print('PASS 2 manual alert, workflow, archive, notification, preferences')


def login_admin(password):
    session = requests.Session()
    session.trust_env = False
    login = session.post(
        client.BASE + '/auth/login', json=dict(phone='13999910001', password=password), timeout=12
    ).json()
    assert login['code'] == 200 and login['data']['userInfo']['avatar']
    session.headers.update(Authorization='Bearer ' + login['data']['token'])
    client.sessions[1] = session


def system_checks():
    assert len(api(1, 'GET', '/user/options')['roles']) == 6
    api(1, 'PUT', '/user/profile', dict(realName='管理员核验', email='qa@example.org'))
    avatar = photo('blue')
    api(1, 'POST', '/user/avatar', files={'file': avatar})
    assert client.sessions[1].get(client.BASE + '/user/avatar').content == avatar[1]
    client.sessions.pop(1)
    assert api(1, 'GET', '/user/profile')['realName'] == '管理员核验'
    password = 'Qa7!' + secrets.token_hex(10)
    path = '/user/password'
    initial = '123456'
    api(1, 'PUT', path, dict(oldPassword=initial, newPassword=password, confirmPassword=password))
    login_admin(password)
    assert api(1, 'GET', '/user/profile')['realName'] == '管理员核验'
    staff = dict(
        account='13999910978',
        role='staff',
        name='新增核查',
        community='测试社区',
        password=password,
        status='active',
    )
    uid = api(1, 'POST', '/user', staff)
    session = requests.Session()
    session.trust_env = False
    client.sessions[8] = session
    login = session.post(
        client.BASE + '/auth/login', json=dict(phone=staff['account'], password=password), timeout=12
    ).json()
    assert login['code'] == 200
    session.headers.update(Authorization='Bearer ' + login['data']['token'])
    assert set(api(8, 'GET', '/user/options')['assignable']) == {'expert', 'supervisor', 'caregiver', 'elder'}
    assert 'notification:publish' not in api(8, 'GET', '/user/permissions')
    api(8, 'POST', '/user', dict(staff, role='admin'), 400)
    api(8, 'PUT', '/custom/mobile', dict(tabList=[]), 403)
    api(8, 'GET', '/notification/publications', code=403)
    api(8, 'PUT', '/alert/archive/1', dict(reason='权限测试'), 403)
    api(8, 'PUT', '/custom/sidebar', dict(items=[dict(id='/home/profile', name='当前用户')]))
    assert not api(1, 'GET', '/custom/sidebar').get('items')
    ids = suite.sql('SELECT id FROM health_note WHERE is_deleted=0').splitlines()
    response = session.post(client.BASE + '/reports/health', json=dict(ids=ids), timeout=15)
    with zipfile.ZipFile(io.BytesIO(response.content)) as book:
        text = ''.join(ET.fromstring(book.read('xl/worksheets/sheet1.xml')).itertext())
        assert '已隐藏' in text and '模拟记录' not in text
    api(1, 'PUT', f'/user/{uid}/toggle-status')
    api(8, 'GET', '/user/options', code=403)
    msg = dict(title='通知验收', type='system', target='expert', content='专家专用')
    api(2, 'POST', '/notification/publish', msg, 403)
    assert api(1, 'POST', '/notification/publish', msg) == 1
    notice = api(2, 'GET', '/notification/list')['list'][0]
    assert notice['content'] == msg['content']
    api(2, 'PUT', f"/notification/{notice['id']}/read")
    assert api(2, 'GET', '/notification/list')['list'][0]['read']
    assert api(1, 'GET', '/notification/publications')['total'] == 1
    assert not any(n['content'] == msg['content'] for n in api(3, 'GET', '/notification/list')['list'])
    manual = api(1, 'POST', '/backup', dict(type='FULL'))
    assert manual['checksum']
    downloaded = client.sessions[1].get(client.BASE + '/backup/download/' + str(manual['id']), timeout=20)
    assert hashlib.sha256(downloaded.content).hexdigest() == manual['checksum']
    api(1, 'PUT', '/backup/plan', dict(frequency='weekly', time='08:37', day=7, retention=10))
    assert api(1, 'GET', '/backup/plan')['plan']['day'] == 7
    api(1, 'PUT', '/backup/plan', dict(frequency='disabled', time='08:37', day=1, retention=30))
    assert not api(1, 'GET', '/backup/plan')['next']
    api(1, 'PUT', '/backup/plan', dict(frequency='daily', time='03:41', day=1, retention=30))
    assert api(1, 'GET', '/backup/plan')['next']
    print('PASS 3 profile, avatar, password, active user, scoped publish, read, manual backup')
    return password


def statistics():
    for i in range(3):
        api(
            1,
            'POST',
            '/device',
            dict(deviceSn='CHECKDEV' + str(i), deviceType='SENSOR', deviceName='测试设备'),
        )
    device = api(1, 'GET', '/device/list?deviceSn=CHECKDEV&page=2&size=1')['list'][0]
    uid = device['id']
    api(1, 'PUT', f'/device/{uid}', dict(deviceType='CAMERA', deviceName='摄像测试'))
    api(1, 'POST', '/device/bind', dict(deviceId=str(uid), elderId='920001'))
    query = '?deviceType=CAMERA&elderName=南昌&status=PENDING&deviceSn=CHECKDEV'
    assert api(1, 'GET', '/device/list' + query)['list'][0]['id'] == uid
    assert api(1, 'GET', '/device/stats' + query)['bindRate'] == 100
    coverage = '/elder/stats?name='
    assert api(1, 'GET', coverage + '南昌') == dict(total=1, covered=1, online=0)
    assert api(1, 'GET', coverage + '隔离') == dict(total=1, covered=0, online=0)
    assert api(1, 'GET', coverage + '没有这个人') == dict(total=0, covered=0, online=0)
    suite.sql("UPDATE device SET bind_elder_id=920001,status='ONLINE' WHERE device_sn LIKE 'CHECKDEV%'")
    assert api(1, 'GET', coverage + '南昌') == dict(total=1, covered=1, online=3)
    suite.sql(
        "UPDATE device SET bind_elder_id=NULL,status='PENDING' WHERE device_sn LIKE 'CHECKDEV%' AND id<>"
        + str(uid)
    )
    api(1, 'POST', f'/device/unbind?deviceId={uid}')
    assert api(1, 'GET', coverage + '南昌')['covered'] == 0
    assert api(1, 'GET', '/device/list' + query)['total'] == 0
    for g in ['UNKNOWN', 'FEMALE', 'MALE']:
        api(1, 'POST', '/caregiver', dict(gender=g, name='验收芳', position='CAREGIVER', status='ACTIVE'))
    s = api(1, 'GET', '/caregiver/stats?name=验收&size=1')
    assert s['male'] == s['female'] == s['unknown'] == 1, s
    form = dict(
        elderId=920001,
        elderName='验收',
        fallTime='2026-01-01T23:00:00',
        recoverStatus='RECOVERED',
        severity='SEVERE',
        cause='统计',
    )
    for d in ['2026-01-02', None, '2026-01-05']:
        api(1, 'POST', '/fall', dict(form, recoveryDate=d))
    api(1, 'POST', '/fall', dict(form, recoveryDate='2025-12-01'), 400)
    s = api(1, 'GET', '/fall/stats?elderId=920001&cause=统计&startFallTime=2026-01-01T00:00:00&size=1')
    assert s['averageDays'] == 2.5 and s['total'] == 3, s
    rid = api(1, 'GET', '/fall/list?size=1')['list'][0]['id']
    api(1, 'PUT', f'/fall/{rid}', dict(form, id=rid, handler='复核'))
    assert api(1, 'GET', f'/fall/{rid}')['recoveryDate'] == '2026-01-05'
    api(1, 'PUT', f'/fall/{rid}', dict(form, id=rid, recoveryDate=None))
    assert not api(1, 'GET', f'/fall/{rid}').get('recoveryDate')
    api(1, 'PUT', f'/fall/{rid}', dict(form, id=rid, recoveryDate='2026-01-05'))
    print('PASS 4 device filters, edit, bind/unbind, gender, real recovery days')


def customization():
    for table in ['menu', 'role_menu']:
        seed = (suite.RES / 'seed_data.sql').read_text(encoding='utf-8-sig')
        statement = seed.split('INSERT INTO ' + chr(96) + table + chr(96), 1)[1].split(';', 1)[0]
        suite.sql('INSERT INTO ' + chr(96) + table + chr(96) + statement + ';')
    sidebar = dict(
        items=[dict(id='/home/device', name='设备核验', icon='Grid', group=None, visible=False)], groups=[]
    )
    api(1, 'PUT', '/custom/sidebar', sidebar)
    assert api(1, 'GET', '/custom/sidebar')['items'][0]['name'] == '设备核验'
    api(1, 'POST', '/custom/sidebar/reset')
    assert not api(1, 'GET', '/custom/sidebar').get('items')
    api(1, 'PUT', '/custom/dashboard', dict(cards=[dict(id='m3', name='绑定核验', visible=True, colspan=2)]))
    assert api(1, 'GET', '/custom/dashboard')['cards'][0]['colspan'] == 2
    api(1, 'POST', '/custom/dashboard/reset')
    api(
        1,
        'PUT',
        '/custom/mobile?role=elder',
        dict(tabList=[dict(id='x', path='/elder/home', name='家人首页', visible=True)]),
    )
    assert api(4, 'GET', '/custom/mobile')['tabList'][0]['name'] == '家人首页'
    assert not api(2, 'GET', '/custom/mobile').get('tabList')
    for role, n in [('expert', 2), ('caregiver', 3), ('elder', 4), ('supervisor', 6)]:
        menus = api(n, 'GET', '/menus')
        paths = {node['path'] for node in menus}
        assert not any(path.startswith('/home/') for path in paths)
        assert '/care/work' in paths and ('/care/alerts' in paths) == (role != 'expert')
        assert ('/care/risk' in paths) == (role != 'elder') and ('/care/primary' in paths) == (
            role == 'supervisor'
        )
        api(n, 'GET', '/custom/sidebar', code=403)
        api(n, 'GET', '/custom/mobile?role=admin', code=403)
    print('PASS 5 sidebar, dashboard, role navigation, defaults and separation')


def report_checks():
    from pypdf import PdfReader

    suite.sql(
        """
      INSERT INTO push_log(elder_name,channel,time,family_phone,content) VALUES('老人核验','APP',NOW(),'13999910000','家庭消息');
      INSERT INTO community_record(elder_name,full_time,code) VALUES('老人核验',NOW(),'C-EXPORT');
      INSERT INTO space(code,name,building,floor) VALUES('SP-EXPORT','测试空间','A','1');
      INSERT INTO intervention(name,code,notes,type,priority,goals,measures)
        VALUES('干预核验','P-EXPORT','方案要点与执行说明','FALL_PREVENTION','high','["平衡能力","平稳行走"]','["定期评估"]');
      INSERT INTO schedule_task(task_code,task_type,elder_name,elder_id,priority,task_status,task_date)
        VALUES('S-EXPORT','VISIT','老人核验',920001,'normal','pending',NOW());
      INSERT INTO consult(elder_name,status,consult_time) VALUES('老人核验','completed',NOW());
    """
    )
    for i in range(9):
        suite.sql(f"INSERT INTO expert(name,title,status) VALUES('专家{i}','医师','ACTIVE')")
    tables = dict(
        warning='alert',
        gait='gait_record',
        fall='fall_record',
        health='health_note',
        expert='expert',
        caregiver='caregiver',
        push='push_log',
        community='community_record',
        space='space',
        intervention='intervention',
        plan='intervention',
        schedule='schedule_task',
    )
    for key, table in tables.items():
        ids = suite.sql(
            'SELECT id FROM '
            + table
            + (
                " WHERE is_deleted=0 AND archived_at IS NULL AND alert_type='FALL'"
                if key == 'warning'
                else ''
            )
            + ' ORDER BY id DESC'
        ).splitlines()
        assert ids, key
        payload = dict(ids=ids[:1] if key == 'plan' else ids)
        if key == 'expert':
            payload['consultIds'] = suite.sql('SELECT id FROM consult').splitlines()
        if key == 'schedule':
            payload = dict(schedule=dict(taskType='VISIT'))
        response = client.sessions[1].post(client.BASE + '/reports/' + key, json=payload, timeout=45)
        assert response.ok and 'Content-Disposition' in response.headers, (
            key,
            response.status_code,
            response.text[:230],
        )
        if key in ('plan', 'expert'):
            doc = PdfReader(io.BytesIO(response.content))
            text = ''.join(p.extract_text() for p in doc.pages)
            if key == 'plan':
                assert '跌倒预防' in text and '重要' in text and '平衡能力' in text and '平稳行走' in text
                assert '["' not in text
            assert '干预核验' in text if key == 'plan' else len(doc.pages) > 1 and '专家' in text, text[:190]
        else:
            with zipfile.ZipFile(io.BytesIO(response.content)) as book:
                assert book.testzip() is None
                sheet = ET.fromstring(book.read('xl/worksheets/sheet1.xml'))
                rows = sheet.findall('.//{*}row')
                assert len(rows) > 1 and (key == 'schedule' or len(rows) == len(ids) + 1), key
                content = ''.join(sheet.itertext())
                assert '13999910000' not in content and '老人核验' not in content
    assert int(suite.sql("SELECT COUNT(*) FROM operation_log WHERE operate_type='EXPORT'")) >= 12
    api(2, 'POST', '/reports/fall', dict(ids=[1]), 403)
    api(1, 'POST', '/reports/fall', dict(ids=[]), 400)
    assert api(1, 'GET', '/stats/overview')['generatedReports'] == 12
    api(1, 'POST', '/reports/expert', dict(ids=[], consultIds=[999999]), 409)
    print('PASS 6 verified 10 XLSX + 2 Chinese PDF files, multi-page, masking, permissions, logs')


def large_report():
    suite.sql(
        "INSERT INTO push_log(elder_name,channel,time,status,content) VALUES"
        + ','.join(f"('验收','SMS',NOW(),'FAILED','=批量{i}')" for i in range(805))
    )
    ids = suite.sql("SELECT id FROM push_log WHERE status='FAILED' ORDER BY id").splitlines()
    assert len(ids) == 805
    for subset in (ids, ids[-2:]):
        response = client.sessions[1].post(client.BASE + '/reports/push', json=dict(ids=subset), timeout=45)
        with zipfile.ZipFile(io.BytesIO(response.content)) as book:
            sheet = ET.fromstring(book.read('xl/worksheets/sheet1.xml'))
            assert len(sheet.findall('.//{*}row')) == len(subset) + 1
            assert sheet.find('.//{*}autoFilter').get('ref') == 'A1:I' + str(len(subset) + 1)
            assert not sheet.findall('.//{*}f')
            assert '=批量804' in ''.join(sheet.itertext())
    assert api(1, 'POST', '/push-log/retry/' + ids[0]) == 'SIMULATED'
    api(1, 'POST', '/push-log/batch-retry', dict(ids=[ids[1], 999999]), 404)
    assert suite.sql('SELECT retry_count FROM push_log WHERE id=' + ids[1]) == '0'
    assert suite.sql('SELECT status FROM push_log WHERE id=' + ids[0]) == 'FAILED'
    print('PASS 6 three batches, selection, literal cell and simulated push history')


def wait_run(status, count):
    for _ in range(60):
        if suite.sql("SELECT COUNT(*) FROM backup_run WHERE status='" + status + "'") == str(count):
            return
        time.sleep(1)
    raise AssertionError(suite.sql('SELECT status,failure FROM backup_run'))


def run():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        suite.PORT = probe.getsockname()[1]
    client.BASE = f'http://127.0.0.1:{suite.PORT}/api'
    print(suite.DATABASE, suite.FOLDER)
    suite.fixtures()
    initial_verify_count = suite.sql(
        "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name LIKE 'elderly_care_e2e_verify_%'"
    )
    os.environ['APP_BACKUP_POLL_MS'] = '1000'
    server = suite.start('admin-stages')
    try:
        alerts()
        statistics()
        customization()
        report_checks()
        large_report()
        changed_password = system_checks()
        server.terminate()
        server.wait(timeout=25)
        suite.sql("UPDATE backup_plan SET next_run=NOW()-INTERVAL 1 MINUTE")
        client.sessions.clear()
        server = suite.start('admin-restart')
        wait_run('SUCCESS', 1)
        assert suite.sql("SELECT COUNT(*) FROM data_backup WHERE checksum IS NOT NULL") == '2'
        first = suite.sql("SELECT backup_id FROM backup_run LIMIT 1")
        suite.sql("UPDATE backup_plan SET next_run=(SELECT scheduled_at FROM backup_run LIMIT 1)")
        time.sleep(3)
        assert suite.sql("SELECT COUNT(*) FROM backup_run") == '1'
        assert suite.sql('SELECT next_run>NOW() FROM backup_plan') == '1'
        suite.sql(
            "UPDATE backup_run SET finished_at=NOW()-INTERVAL 50 DAY; UPDATE backup_plan SET next_run=NOW()-INTERVAL 2 MINUTE"
        )
        wait_run('SUCCESS', 2)
        for _ in range(20):
            if suite.sql("SELECT COUNT(*) FROM backup_run WHERE cleaned_at IS NOT NULL") == '1':
                break
            time.sleep(0.5)
        assert suite.sql("SELECT COUNT(*) FROM data_backup WHERE id=" + first) == '0'
        assert suite.sql('SELECT COUNT(*) FROM data_backup') == '2'
        assert len(list((suite.FOLDER / 'backups').glob('*.sql'))) == 2
        print('PASS 3 restart, isolated restore, duplicate prevention, retention, manual backup retained')
        server.terminate()
        server.wait(timeout=25)
        suite.sql(
            "UPDATE backup_run SET finished_at=NOW()-INTERVAL 50 DAY;UPDATE backup_plan SET next_run=NOW()-INTERVAL 3 MINUTE"
        )
        os.environ['APP_MYSQL'] = str(suite.FOLDER / 'unavailable-mysql-client')
        server = suite.start('admin-failure')
        wait_run('FAILED', 1)
        assert (
            suite.sql("SELECT COUNT(*) FROM backup_run WHERE status='FAILED' AND failure IS NOT NULL") == '1'
        )
        assert suite.sql('SELECT COUNT(*) FROM data_backup') == '3'
        client.sessions.clear()
        login_admin(changed_password)
        files = api(1, 'GET', '/backup/list?page=1&size=10')['list']
        assert [file.get('verification') for file in files] == ['FAILED', 'SUCCESS', None]
        api(1, 'POST', '/backup/restore/' + str(files[0]['id']), code=409)
        assert (
            suite.sql(
                "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name LIKE 'elderly_care_e2e_verify_%'"
            )
            == initial_verify_count
        )
        print('PASS 3 verification failure recorded without removing usable backups')
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__ == '__main__':
    run()
