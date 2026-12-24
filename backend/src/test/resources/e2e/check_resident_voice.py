"""Use only with an isolated fixture database and local test JAR."""
from uuid import uuid4
import os
import wave
from pathlib import Path
import care_suite as lab
import check_repairs as client
from check_alarm import create, detail, step


def run():
    lab.fixtures()
    client.BASE=f'http://127.0.0.1:{lab.PORT}/api'
    api=client.api
    server=lab.start('resident-voice')
    try:
        account=dict(account='13999910009',name='虚构语音验收老人',role='resident',
                     password='123456',status='active',residentElderId=920001)
        api(6,'POST','/user',account,code=403)
        resident=api(1,'POST','/user',account)
        api(1,'POST','/user',dict(account,account='13999910019'),code=409)
        api(1,'PUT',f'/user/{resident}',dict(account,residentElderId=920003),code=400)
        assert api(9,'GET','/resident/home')['person']['name']=='E2E 南昌老人'
        path='/resident/voice'
        api(4,'POST',path,dict(requestId=uuid4().hex,text='我摔倒了'),code=403)
        voice_assets=os.getenv('ZX_VOICE_ASSETS')
        assert api(9,'GET','/resident/voice/status') is bool(voice_assets)
        api(9,'POST','/resident/voice/audio/speech',code=400)
        def voice(text,key=None):
            return api(9,'POST',path,dict(requestId=key or uuid4().hex,text=text))
        assert voice('今天的天气不错')['kind']=='UNCLEAR'
        api(6,'PUT','/elder/920001/primary-caregiver',dict(caregiverId=940001))
        life_key=uuid4().hex
        life=voice('请帮我打扫房间',life_key)
        assert life['kind']=='LIFE' and life['taskId'] and not life['alertId']
        assert life==voice('请帮我打扫房间',life_key)
        assert any(str(x['id'])==life['taskId'] and '打扫房间' in x['detail']
                   for x in api(6,'GET','/work-center/items?type=TASK&size=100')['list'])
        health_key=uuid4().hex
        health=voice('我头好疼',health_key)
        assert health['kind']=='HEALTH' and health['taskId'] and not health['alertId']
        assert health==voice('我头好疼',health_key)
        assert lab.sql("SELECT COUNT(*) FROM resident_voice_request WHERE transcript='我头好疼'")=='1'
        task_id=health['taskId']
        assert lab.sql(f"SELECT CONCAT_WS(',',handler_id,assigned_user_id,task_status) FROM schedule_task WHERE id={task_id}")=='910003,910003,pending'
        for role in (3,6):
            assert any(str(x['id'])==task_id and x['node']=='pending' and '我头好疼' in x['detail']
                       for x in api(role,'GET','/work-center/items?type=TASK&size=100')['list'])
        for user_id,event_key in ((910003,f'voice:{health["id"]}'),(910006,f'voice-manage:{health["id"]}')):
            assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE user_id={user_id} AND event_key='{event_key}'")=='1'
        for phrase in ('我头很疼','头特别疼','肚子好疼','我没有摔倒，但是头晕'):
            result=voice(phrase)
            assert result['kind']=='HEALTH' and result['taskId'] and not result['alertId']
        assert lab.sql("SELECT COUNT(*) FROM alert WHERE business_source='RESIDENT_VOICE'")=='0'
        urgent_key=uuid4().hex
        urgent_text='我头好疼、呼吸困难，也想送餐'
        urgent=voice(urgent_text,urgent_key)
        assert urgent['kind']=='URGENT' and urgent['alertId'] and not urgent['taskId']
        assert urgent==voice(urgent_text,urgent_key)
        assert detail(urgent['alertId'],3)['business_source']=='RESIDENT_VOICE'
        assert detail(urgent['alertId'],3)['voiceReports'][0]['transcript']==urgent_text
        assert 'voiceReports' not in detail(urgent['alertId'],4)
        step(urgent['alertId'],3,'ACCEPT',etaMinutes=8)
        assert api(9,'GET','/resident/home')['alert']['eta']==detail(urgent['alertId'],4)['eta']
        camera=create()
        assert voice('我摔倒了')['alertId']==camera
        assert voice('我又摔倒了，站不起来')['alertId']!=camera
        for phrase in ('胸口疼','胸口好疼'):
            result=voice(phrase)
            assert result['kind']=='URGENT' and result['alertId'] and not result['taskId']
        assert lab.sql("SELECT COUNT(*) FROM resident_voice_request")=='11'
        print('PASS: natural pain phrases, chest pain and mixed urgent priority, caregiver and supervisor tasks, idempotent notifications')
        if voice_assets:
            def recognize(name,mode):
                with wave.open(str(Path(voice_assets)/f'synthetic-{name}.wav'),'rb') as source:
                    pcm=source.readframes(source.getnframes())
                result=client.sessions[9].post(client.BASE+'/resident/voice/audio/'+mode,data=pcm,
                    headers={'Content-Type':'application/octet-stream'},timeout=12).json()
                assert result['code']==200,result.get('message')
                return result['data']
            assert recognize('wake','wake')['woke']
            assert not recognize('negative','wake')['woke']
            recognized=recognize('urgent','speech')['text']
            assert '摔倒' in recognized
            assert voice(recognized)['kind']=='URGENT'
            assert '打扫' in recognize('life','speech')['text']
            print('PASS: authenticated PCM proxy, real KWS positive/negative, local ASR and recognized voice creates alert')
            if os.getenv('CARE_VOICE_TEST_WAV'):
                from check_resident import exercise_browser
                exercise_browser('resident-voice.spec.ts')
        print('PASS: admin-only creation, unique immutable binding, authorization, text classification, priority, dispatch, privacy and related fall reports')
    finally:
        server.terminate()
        server.wait(timeout=25)
        client.sessions.clear()


if __name__=='__main__':
    run()
