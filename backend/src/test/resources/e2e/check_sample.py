"""Opt-in isolated replay of the only local uploads MP4. No camera input."""
import os, secrets, subprocess, sqlite3
import care_suite as lab
import check_repairs as client
from check_repairs import api


def run():
    root = lab.BACKEND.parent / 'algorithm'
    sample, = (root / 'uploads').glob('*.mp4')
    assert sample.is_file() and sample.resolve().parent == (root / 'uploads').resolve()
    queue = lab.FOLDER / 'replay.sqlite'
    endpoint = f'http://127.0.0.1:{lab.PORT}'
    client.BASE = endpoint + '/api'
    print(lab.DATABASE, lab.FOLDER)
    lab.fixtures()
    lab.sql("INSERT INTO device(id,device_sn,device_type,status,bind_elder_id,location) VALUES(950099,'QA-SAMPLE','CAMERA','ONLINE',920001,'测试区')")
    os.environ.update(CARE_MONITOR_ENABLED='true', CARE_SAMPLE_ELDER='920001', CARE_DEMO='true', CARE_MONITOR_KEY=secrets.token_hex(32))
    server = lab.start('sample')
    try:
        api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
        api(4,'GET','/care/monitors',code=403)
        task = api(1,'POST','/care/monitors',dict(deviceId=950099,cameraIndex=0,sample=True))
        env = dict(os.environ, PYTHONUTF8='1', YOLO_OFFLINE='true')
        env.pop('DB_PASSWORD', None)
        subprocess.run([str(root/'.venv/Scripts/python.exe'),'-u','care_monitor.py','--sample',str(sample),'--queue',str(queue),'--backend',endpoint,'--once'],cwd=root,env=env,check=True,timeout=300)
        with sqlite3.connect(queue) as db:
            assert db.execute('select count(*) from pending').fetchone()[0] == 0
        status = api(1,'GET','/care/monitors')['tasks'][0]
        print('Sample',status['source'],status['frames'],status['inferences'],status['model'])
        assert status['id']==task and status['events']==2 and not status['issues'] and status['stopped']
        ids = lab.sql("SELECT a.id FROM alert a JOIN care_camera_event e ON e.alert_id=a.id WHERE a.business_source='SAMPLE' AND a.owner_user_id=910003").splitlines()
        assert len(ids)==2
        for aid in ids:
            assert api(3,'GET',f'/alert/{aid}/timeline')['workflow_node']=='WAIT'
        import check_alarm
        query = """SELECT session_id,event_id,CAST(UNIX_TIMESTAMP(occurred)*1000 AS UNSIGNED),delay_ms,alert_id
                   FROM care_camera_event ORDER BY alert_id"""
        with client.requests.Session() as session:
            session.trust_env = False
            for row in lab.sql(query).splitlines():
                sid,eid,ms,delay,aid = row.split(chr(9))
                event = dict(taskId=task,session=sid,eventId=eid,occurredMs=int(ms),delayMs=int(delay),
                             serial=status['serial'],worker=status['worker'],source='SAMPLE',
                             bindingVersion=status['binding_version'],model=status['model'])
                result = session.post(endpoint+'/internal/care/camera-events',json=event,timeout=5,
                    headers={'X-Care-Monitor':env['CARE_MONITOR_KEY']}).json()
                assert result['data']['alertId']==aid
            api(1,'POST','/device/unbind?deviceId=950099')
            api(1,'POST','/device/bind',dict(deviceId='950099',elderId='920001'))
            assert int(lab.sql('SELECT binding_version FROM device WHERE id=950099'))>status['binding_version']
            stale = dict(event,eventId='delayed-after-rebind')
            for _ in range(2):
                rejected = session.post(endpoint+'/internal/care/camera-events',json=stale,timeout=5,
                    headers={'X-Care-Monitor':env['CARE_MONITOR_KEY']}).json()['data']
                assert rejected['issue'] and not rejected.get('alertId')
            assert lab.sql('SELECT COUNT(*) FROM care_camera_event WHERE issue IS NOT NULL')=='1'
            print('OK rebind rejected stale event twice with one issue')
        assert lab.sql("SELECT COUNT(*) FROM alert WHERE business_source='SAMPLE'")=='2'
        print('OK isolated SAMPLE events, replay deduplicated',ids)
        check_alarm.exercise(ids[0])
        linked_tasks(ids[1])
    finally:
        server.terminate()
        server.wait(timeout=25)


def linked_tasks(aid):
    from check_alarm import step, detail
    from datetime import datetime, timedelta
    for action in ('ACCEPT','ARRIVE','FALL','HANDOVER','RESOLVE'):
        step(aid,3,action)
    step(aid,6,'APPROVE')
    url='/care/cases/'+str(detail(aid,6)['case']['id'])
    def act(who,action,code=200,**extra):
        api(who,'POST',url+'/actions',dict(action=action,note='隔离模拟回访',requestId=secrets.token_hex(12),**extra),code)
    act(6,'NO_RESPONSE')
    act(6,'MATERIAL_NONE')
    for version,kind in enumerate(('CALL','VISIT'),1):
        due=datetime.now().replace(microsecond=0)+timedelta(minutes=2)
        act(6,'PLAN',version=version-1,taskKind=kind,title='样例跟进',assignee=910003,taskDue=due.isoformat())
        act(4,'CONFIRM_PLAN',version=version)
        act(6,'APPROVE_PLAN',version=version)
        t=api(3,'GET',url)['tasks'][0]
        assert not t['canComplete']
        act(3,'COMPLETE_TASK',409,taskId=t['id'])
        act(6,'ARCHIVE',409)
        if kind=='CALL':
            assert t['follow_id']
            step(aid,3,'FOLLOW')
        else:
            base='/care/visits/'+str(t['visit_id'])
            api(3,'POST',base+'/checkins',dict(kind='IN'))
            api(3,'POST',base+'/items',dict(item='HEALTH',status='DONE'))
            api(3,'POST',base+'/observation',dict(mental='良好',food='正常',sleep='正常',mobility='独立活动',mood='平稳',medication='无需提醒',discomfort='无',severity='NORMAL'))
            api(3,'POST',base+'/checkins',dict(kind='OUT',reason='测试提前离开'))
            api(3,'POST',base+'/submit')
            for issue in api(6,'GET',base)['exceptions']:
                api(6,'POST','/care/exceptions/'+str(issue['id'])+'/review',dict(note='异常已跟进'))
        assert api(3,'GET',url)['tasks'][0]['completed']
    act(6,'ARCHIVE')
    assert api(6,'GET',url)['state']=='ARCHIVED'
    print('OK linked FOLLOW and VISIT, archived',aid)


if __name__=='__main__':
    run()
