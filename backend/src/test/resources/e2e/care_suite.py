"""Standalone regression. Requires MySQL 8, JDK 17, requests, Pillow, a packaged backend and DB_PASSWORD.
Creates a unique local database and working directory. Never resets, drops or reuses an existing schema.
"""
import os, re, secrets, socket, subprocess, tempfile, time
from pathlib import Path
from datetime import datetime, timedelta

HERE=Path(__file__).resolve().parent
BACKEND=HERE.parents[3]
RES=BACKEND/'src/main/resources'
DATABASE='zx_v1_test_'+secrets.token_hex(6)
USER=os.getenv('DB_USERNAME','root')
PASSWORD=os.environ['DB_PASSWORD']
DB_PORT=int(os.getenv('ZX_TEST_DB_PORT','3306'))
with socket.socket() as probe:
    probe.bind(('127.0.0.1',0))
    PORT=probe.getsockname()[1]
    with socket.socket() as frontend_probe:
        frontend_probe.bind(('127.0.0.1', 0))
        FRONTEND_PORT = frontend_probe.getsockname()[1]
FRONTEND_URL = f'http://127.0.0.1:{FRONTEND_PORT}'
FOLDER=Path(tempfile.mkdtemp(prefix='zx-care-e2e-'))
JAR=Path(os.getenv('ZX_TEST_JAR',BACKEND/'target/javapratice-0.0.2-SNAPSHOT.jar'))


def sql(text, create=False):
    args=['mysql','--default-character-set=utf8mb4','--batch','--skip-column-names','--host=127.0.0.1','--user='+USER,'--port='+str(DB_PORT)]
    if not create:args.append(DATABASE)
    result=subprocess.run(args,input=text.encode(),env=dict(os.environ,MYSQL_PWD=PASSWORD),stdout=subprocess.PIPE,check=True)
    return result.stdout.decode().strip()


def fixtures():
    sql('CREATE DATABASE '+DATABASE+' DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;',create=True)
    base=(RES/'init.sql').read_text(encoding='utf-8-sig')
    data=(HERE/'reset-elderly-care-e2e.sql').read_text(encoding='utf-8-sig')
    # Only new empty schema DDL and fixed test rows are needed. Do not forward reset commands.
    base=re.sub(r'(?im)^(?:CREATE DATABASE|USE |DROP TABLE).*?;\s*','',base)
    data=data[data.index('INSERT INTO user'):]
    if re.search(r'(?im)^\s*(?:USE\s|CREATE DATABASE|DROP|DELETE|TRUNCATE|ALTER DATABASE)|elderly_care\s*\.',base+data):
        raise RuntimeError('Fixture must be local to a new schema')
    sql(base);sql(data)
    if os.getenv('CARE_PHASE4_SCREENSHOTS'):
        seed=(RES/'seed_data.sql').read_text(encoding='utf-8-sig')
        for table in ('menu','role_menu'):
            statement=re.search(r'INSERT INTO `'+table+r'`\s+[^;]+;',seed)
            assert statement, f'Missing role navigation fixture: {table}'
            sql(statement.group())
    for _ in range(2):
        subprocess.run(['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',str(BACKEND.parent/'scripts/upgrade-care.ps1'),'-Database',DATABASE,'-Port',str(DB_PORT),'-Apply'],check=True)
    sql("""
        INSERT INTO elder(id,name,age,deleted,care_community) VALUES(920002,'隔离测试',87,0,'异地社区'),(920003,'未绑定测试',80,0,'测试社区');
        INSERT INTO user(id,username,password,real_name,role,status,community,phone,deleted) SELECT 910007,'qa-family2',password,'测试关联家属B','elder','active','测试社区','13999910007',0 FROM user WHERE id=910004;
        INSERT INTO elder_family(elder_id,family_user_id,family_name,is_push,is_deleted) VALUES(920001,910007,'测试关联家属B',0,0),(920003,910004,'多老人切换',1,0);
        INSERT INTO health_note(elder_id,record_time,importance,source,content,is_deleted) VALUES(920001,NOW(),'URGENT','SIMULATED','模拟记录',0);
        INSERT INTO gait_record(elder_id,date,result,source,score) VALUES(920001,NOW(),'正常','SIMULATED',95);
        INSERT INTO alert(id,elder_id,level,alert_type,alert_time,status,is_deleted) VALUES(2134326346115248100,920001,'Urgent','FALL',NOW(),'pending',0);
    """)
    assert sql('SELECT COUNT(*) FROM care_primary;')=='0'


def start(tag,enabled=True, *, fixture_gateway=False):
    env=dict(os.environ,DB_URL='jdbc:mysql://127.0.0.1:'+str(DB_PORT)+'/'+DATABASE+'?useSSL=false&serverTimezone=Asia/Shanghai&characterEncoding=utf-8&allowPublicKeyRetrieval=true',
             DB_USERNAME=USER,SERVER_PORT=str(PORT),SERVER_ADDRESS='127.0.0.1',JWT_SECRET=secrets.token_hex(32),CARE_ENABLED=str(enabled).lower(),
             APP_UPLOAD_DIR=str(FOLDER/'uploads'),APP_PRIVATE_DIR=str(FOLDER/'private'),APP_BACKUP_DIR=str(FOLDER/'backups'))
    log=FOLDER/(tag+'.log')
    command=['java','-Dfile.encoding=UTF-8', '-Dapp.cors.allowed-origins=' + FRONTEND_URL]
    if fixture_gateway:
        classes = JAR.parent/'test-classes'
        if not (classes/'com/example/elderly/service/notice/FixtureGateway.class').is_file():
            raise RuntimeError('Package backend with tests before running the gateway suite')
        command.extend(['-Dloader.path='+str(classes), '-cp', str(JAR),
                        'org.springframework.boot.loader.launch.PropertiesLauncher',
                        '--spring.profiles.active=fixture-gateway','--app.notice.timeout-ms=500',
                        '--app.notice.poll-ms=200'])
    else:
        command.extend(['-jar', str(JAR)])
    with log.open('wb') as output:
        server=subprocess.Popen(command,env=env,cwd=FOLDER,stdout=output,stderr=subprocess.STDOUT)
    for _ in range(100):
        if server.poll() is not None:break
        if 'Tomcat started on port '+str(PORT) in log.read_text(encoding='utf8',errors='replace'):return server
        time.sleep(.5)
    if server.poll() is None:server.terminate();server.wait(timeout=20)
    raise RuntimeError('Backend did not start, see '+str(log))


def browser_tests():
    import requests
    frontend = BACKEND.parent / 'frontend'
    backend_url = f'http://127.0.0.1:{PORT}'
    port = FRONTEND_PORT
    url = FRONTEND_URL
    archived = sql("SELECT alert_id FROM care_case WHERE state='ARCHIVED' ORDER BY id DESC LIMIT 1")
    assert archived.isdigit()
    env = dict(os.environ, CARE_ARCHIVED_ID=archived, BACKEND_ORIGIN=backend_url, FRONTEND_URL=url,
               BACKEND_URL=backend_url, CARE_E2E_PASSWORD='123456', CARE_ISOLATED='1')
    for key in ('DB_PASSWORD', 'CARE_MONITOR_KEY', 'JWT_SECRET'):
        env.pop(key, None)
    log = FOLDER / 'frontend.log'
    # Own the Vite process directly so terminating the launcher also closes the port on Windows.
    with log.open('wb') as output:
        vite = subprocess.Popen(['node', 'node_modules/vite/bin/vite.js', '--host', '127.0.0.1',
                                 '--port', str(port), '--strictPort'], cwd=frontend, env=env,
                                stdout=output, stderr=subprocess.STDOUT)
    try:
        with requests.Session() as client:
            client.trust_env = False
            for _ in range(60):
                if vite.poll() is not None:
                    raise RuntimeError(f'Frontend exited, see {log}')
                try:
                    if client.get(url + '/login', timeout=2).ok:
                        break
                except requests.RequestException:
                    pass
                time.sleep(.5)
            else:
                raise RuntimeError(f'Frontend did not start, see {log}')
        specs = ['e2e/care-layout.spec.ts']
        if os.getenv('CARE_PHASE4_SCREENSHOTS'):
            specs.append('e2e/role-home.spec.ts')
        subprocess.run(['node', 'node_modules/@playwright/test/cli.js', 'test', *specs, '--workers=1',
                        '--output', str(FOLDER / 'browser')], cwd=frontend, env=env, check=True)
    finally:
        vite.terminate()
        vite.wait(timeout=20)


def run():
    if not JAR.is_file():raise RuntimeError('Run mvn package before running the suite')
    with socket.socket() as probe:probe.bind(('127.0.0.1',PORT))
    print(DATABASE,FOLDER,flush=True);fixtures()
    from check_repairs import api,sessions
    import check_repairs
    check_repairs.BASE=f'http://127.0.0.1:{PORT}/api'
    import check_alarm,check_risk,check_visits,check_work,check_housework
    server=start('run')
    try:
        check_work.run();sid,attachment=check_repairs.run();check_alarm.run()
        assert check_risk.latest()['grade']=='PENDING'
        assert check_risk.factor('gait')['points'] is None and check_risk.factor('health')['points'] is None
        now=datetime.now().replace(microsecond=0).isoformat()
        api(6,'POST','/gait',dict(elderId=920001,name='E2E 南昌老人',date=now,result='异常',score=100))
        api(6,'POST','/health-note',dict(elderId=920001,recordTime=now,noteType='DAILY',content='正常进食',importance='NORMAL',fallowStatus='PENDING'))
        api(6,'POST',check_risk.REVIEW+'VERIFY',dict(assessmentId=check_risk.latest()['id'],opinion='测试已核实',data={'care':'ALONE'}))
        assert check_risk.latest()['grade']=='MEDIUM' and check_risk.latest()['score']==68
        # Fail one actual delivery in the newly created test schema only. The next scan
        # should wait a minute and retry without duplicating the business event.
        sql("""CREATE TABLE qa_delivery_failure (blocked INT NOT NULL);
            INSERT INTO qa_delivery_failure VALUES (1);
            CREATE TRIGGER qa_fail BEFORE INSERT ON notification FOR EACH ROW
            SET NEW.user_id=IF(NEW.event_key LIKE 'plan:%' AND (SELECT blocked FROM qa_delivery_failure)=1,
            (SELECT id FROM user LIMIT 2), NEW.user_id);""")
        def unblock():
            assert sql("SELECT COUNT(*) FROM care_delivery WHERE event_key LIKE 'plan:%' AND attempts=1 AND delivered_at IS NULL AND last_error IS NOT NULL")=='1'
            sql("UPDATE qa_delivery_failure SET blocked=0")
        check_visits.normal(unblock)
        for _ in range(25):
            if sql("SELECT COUNT(*) FROM care_delivery WHERE event_key LIKE 'plan:%' AND delivered_at IS NOT NULL")=="1":break
            time.sleep(1)
        assert sql("SELECT COUNT(*) FROM notification WHERE event_key LIKE 'plan:%'")=='1'
        assert sql("SELECT attempts FROM care_delivery WHERE event_key LIKE 'plan:%'")=='2'
        print('OK notification recovered after one failure and one delayed retry')
        check_visits.run()
        assert check_risk.latest()['grade']=='HIGH' and check_risk.latest()['score']==78
        assert check_risk.factor('health')['source']=='照护观察'
        assert sql('SELECT COUNT(*) FROM risk_review WHERE open_elder=920001')=='1'
        print('OK observation raised MEDIUM 68 to HIGH 78 and opened one review')
        check_risk.run()
        assert check_risk.factor('health')['points']==10
        assert sql("SELECT COUNT(*) FROM care_delivery WHERE event_key LIKE 'risk:%' AND user_id=910006")=="1"
        assert sql("SELECT COUNT(*) FROM alert_action_log WHERE action='CREATE' AND alert_id=2134326346115248100")=="0"
        assert sql('SELECT workflow_node IS NULL FROM alert WHERE id=2134326346115248100')=='1'
        assert sql('SELECT COUNT(*) FROM care_delivery WHERE delivered_at IS NULL')=='0'
        assert sql('SELECT COUNT(*) FROM notification WHERE user_id=910007 AND event_key IS NOT NULL')=='0'
        check_housework.run()
        if os.getenv('CARE_RUN_PLAYWRIGHT') == '1':
            browser_tests()
        # Only temporary fixture records change. Verify both the current and original resident.
        sql(f"UPDATE space SET elder_id=920002 WHERE id={sid}")
        api(3,'GET',attachment,code=403)
        sql(f"UPDATE space SET elder_id=920001 WHERE id={sid}; UPDATE space_inspection SET resident_id=920002 WHERE space_id={sid}")
        api(3,'GET',attachment,code=403)
        sql(f"UPDATE space_inspection SET resident_id=920001 WHERE space_id={sid}")
        assert sessions[3].get(check_repairs.BASE+attachment,timeout=10).status_code==200
        sql("UPDATE user SET status='disabled' WHERE id=910003")
        fallback=check_alarm.create()
        assert check_alarm.detail(fallback)['escalated_at']
        assert sql(f"SELECT COUNT(*) FROM notification WHERE event_key='escalate:{fallback}' AND user_id=910001")=='1'
        sql("UPDATE user SET status='active' WHERE id=910003")
        assert sql("SELECT user_id FROM care_primary WHERE elder_id=920001")=='910003'
        print('OK attachment scope on resident change and immediate admin fallback for disabled caregiver')
        # Thresholds are advanced only in this temporary database.
        aid=check_alarm.create()
        sql(f"UPDATE alert SET response_due=DATE_SUB(NOW(),INTERVAL 1 SECOND) WHERE id={aid}")
        plan=check_visits.plan();begin=datetime.now().replace(microsecond=0)-timedelta(minutes=20)
        vid=api(6,'POST','/care/visits',dict(plan,starts=begin.isoformat(),ends=(begin+timedelta(minutes=10)).isoformat()))
        sql("UPDATE risk_review SET next_date=CURRENT_DATE WHERE elder_id=920001 AND kind='REVIEW' AND reviewed_at IS NOT NULL")
        before=check_risk.latest()['id']
    finally:server.terminate();server.wait(timeout=25);sessions.clear()
    server=start('restart')
    try:
        for _ in range(22):
            if check_alarm.detail(aid)['escalated_at'] and api(6,'GET',f'/care/visits/{vid}')['exceptions']:break
            time.sleep(1)
        assert check_risk.refresh()==before
        assert sql('SELECT COUNT(*) FROM risk_review WHERE open_elder=920001')=='1'
        assert sql(f"SELECT COUNT(*) FROM notification WHERE event_key='escalate:{aid}:1:RESPONSE' AND user_id=910006")=='1'
        assert sql(f"SELECT COUNT(*) FROM care_exception WHERE visit_id={vid} AND kind='LATE'")=='1'
        check_alarm.step(aid,6,'CONTACT');check_alarm.step(aid,3,'ACCEPT');check_alarm.step(aid,3,'FALSE_ALARM');check_alarm.step(aid,6,'APPROVE')
        assert check_risk.latest()['id']==before
        prefix=f'/care/visits/{vid}'
        api(3,'POST',prefix+'/checkins',dict(kind='IN'),400)
        api(3,'POST',prefix+'/checkins',dict(kind='IN',reason='晚到演练'))
        assert sql(f"SELECT COUNT(*) FROM care_exception WHERE visit_id={vid} AND kind='LATE'")=='1'
        assert sql('SELECT COUNT(*) FROM (SELECT alert_id FROM fall_record WHERE alert_id IS NOT NULL GROUP BY alert_id HAVING COUNT(*)>1) t')=='0'
        assert sql('SELECT COUNT(*) FROM schedule_task WHERE business_type=\'FOLLOW\'')=='1'
        assert sql('SELECT COUNT(*) FROM fall_record WHERE alert_id IS NOT NULL')=='1'
    finally:server.terminate();server.wait(timeout=25);sessions.clear()
    server=start('off',False)
    try:
        assert not api(1,'GET','/care/config')['enabled']
        assert not any(item['path'].startswith('/care/') for item in api(1,'GET','/menus'))
        for path in ['/care/visits','/work-center/summary','/risk/assessments']:api(1,'GET',path,code=403)
        assert api(1,'GET','/alert/list')['total']>0
    finally:server.terminate();server.wait(timeout=25);sessions.clear()
    print('PASS: isolated clean install, migrations twice, five roles, restart, timeouts, disabled mode')


if __name__=='__main__':run()
