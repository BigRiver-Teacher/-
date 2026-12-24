import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { createLiveAlertBridge } from '../live-alert-bridge.mjs'
const listen = server => new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
const origin = server => 'http://127.0.0.1:' + server.address().port
const json = (res, data, code = 200) => {
  res.writeHead(code, {'Content-Type':'application/json'})
  res.end(JSON.stringify({ code, data }))
}
async function body(req) {
  const chunks = []; for await (const c of req) chunks.push(c)
  return JSON.parse(Buffer.concat(chunks).toString() || '{}')
}
test('trusted live snapshots notify only explicitly bound elder; candidates, forged events, cross-user and duplicate excluded', async () => {
  const created = []
  let events = [], suspectedEvents = [], session = '', sequence = 0, status = 'running', rejectOnce = false
  const algo = createServer(async (req,res) => {
    assert.equal(req.headers['x-api-key'],'internal')
    assert.equal(req.headers.authorization, undefined)
    if (req.method === 'POST') {
      assert.deepEqual(await body(req), {camera_index:1})
      session = 'test-session-' + ++sequence
      status = 'running'; events = []; suspectedEvents = []
    } else if (req.method === 'DELETE') status = 'stopped'
    json(res,{session_id:session, status, events, suspected_events:suspectedEvents})
  })
  const core = createServer(async (req,res) => {
    assert.equal(req.headers.authorization,'Bearer admin-1')
    if(req.url === '/api/elder/42') return json(res,{id:42,name:'demo elder',address:'demo address'})
    if(req.url === '/api/alert/create') {
      const payload = await body(req)
      if(rejectOnce){rejectOnce=false;return json(res,null,503)}
      created.push(payload)
      return json(res,created.length+100)
    }
    json(res,null,403)
  })
  await listen(algo);await listen(core)
  const bridge = createLiveAlertBridge({algorithmOrigin:origin(algo),backendOrigin:origin(core),apiKey:'internal'})
  const relay = createServer(async (req,res)=>{
    if(!await bridge(req,res,req.url,req.headers.authorization?.slice(7) || '')) json(res,null,404)
  })
  await listen(relay)
  const request = (suffix, payload, token='admin-1', method='POST') => fetch(origin(relay)+'/stream/sessions'+suffix,{
    method,headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},
    body:payload === undefined ? undefined : JSON.stringify(payload)
  })
  try {
    assert.equal((await request('',{camera_index:1,elder_id:99})).status,403)
    const pure = (await (await request('',{camera_index:1})).json()).data
    events=[{type:'fall',epoch:0,event_id:1,start_frame:10,confirmed_frame:20,confidence:.8,ts:Date.now()}]
    assert.equal((await (await request('/'+pure.session_id+'/business-alerts',{})).json()).data.enabled,false)
    suspectedEvents=[{type:'suspected_fall',epoch:0,event_id:90,episode_id:'ep-90',start_frame:10,warning_frame:20,ts:Date.now()}]
    assert.equal((await (await request('/'+pure.session_id+'/business-alerts',{})).json()).data.enabled,false)
    assert.equal(created.length,0)
    const data = (await (await request('',{camera_index:1,elder_id:42})).json()).data
    assert.equal(data.business_alerts_enabled,true)
    const path='/'+data.session_id+'/business-alerts'
    events=[
      {type:'candidate',epoch:0,event_id:1,start_frame:10,confirmed_frame:20,confidence:.9,ts:Date.now()},
      {type:'fall',epoch:0,event_id:2,start_frame:10,confidence:.9,ts:Date.now()}
    ]
    assert.equal((await request(path,{event_id:999,confirmed_frame:1})).status,400)
    assert.equal((await request(path,{},'different-admin')).status,403)
    assert.equal((await (await request(path,{})).json()).data.delivered.length,0)
    assert.equal(created.length,0)
    events.push({type:'fall',epoch:0,event_id:3,start_frame:10,confirmed_frame:20,confidence:.9,ts:Date.now()})
    rejectOnce=true
    const failed=(await(await request(path,{})).json()).data
    assert.equal(failed.errors.length,1)
    const results=await Promise.all([request(path,{}),request(path,{})].map(async p=>(await(await p).json()).data))
    assert.equal(results[0].delivered[0].alertId,'101')
    assert.equal(results[1].delivered[0].alertId,'101')
    assert.equal(created.length,1)
    assert.equal(created[0].elderId,'42')
    assert.equal(created[0].detectionTaskId,'live_'+data.session_id+'_0')
    assert.equal(created[0].endFrame,20)
    events.push({type:'fall',epoch:1,event_id:3,start_frame:22,confirmed_frame:30,confidence:.9,ts:Date.now()})
    assert.equal((await(await request(path,{})).json()).data.delivered.length,2)
    assert.equal(created.length,2)
    // The logged real algorithm event from the user's trial had onset frame 1931,
    // confirmation 1932 and confidence .96. A NEW isolated session uses those
    // non-image metadata values; no old real event is reissued.
    events.push({type:'fall',epoch:1,event_id:4,start_frame:1931,confirmed_frame:1932,confidence:.96,ts:Date.now(),key:'1:4'})
    const telemetry=(await(await request('/'+data.session_id,undefined,'admin-1','GET')).json()).data
    assert.equal(telemetry.business_alerts_enabled,true)
    for(let i=0;i<20 && created.length<3;i++) await new Promise(r=>setTimeout(r,20))
    assert.equal(created.length,3)
    assert.equal(created[2].startFrame,1931)
    assert.equal(created[2].endFrame,1932)
    // A short WARNING phase is not a sustained suspected_fall event.
    suspectedEvents=[{type:'WARNING',epoch:1,event_id:20,episode_id:'ep-short',start_frame:30,warning_frame:31,ts:Date.now()}]
    assert.equal((await (await request(path,{})).json()).data.delivered.length,3)
    assert.equal(created.length,3)
    // Sustained suspected event has no actual model confidence: persist NULL.
    suspectedEvents.push({type:'suspected_fall',epoch:1,event_id:21,episode_id:'episode-stable-21',person_id:1,start_frame:40,warning_frame:45,ts:Date.now()})
    assert.equal((await request(path,{suspected_events:suspectedEvents})).status,400)
    const suspect=(await(await request(path,{})).json()).data
    assert.equal(suspect.delivered.length,4)
    assert.equal(created[3].confidence,null)
    assert.equal(created[3].detectionStage,'SUSPECTED')
    assert.equal(created[3].modelVersion,'live-camera-suspected')
    assert.equal(created[3].eventId,1)
    const suspectedAlert = suspect.delivered.find(e=>e.key==='suspected:1:21').alertId
    events.push({type:'fall',epoch:1,event_id:23,episode_id:'episode-stable-21',start_frame:40,confirmed_frame:49,confidence:.91,ts:Date.now()})
    const both=(await(await request(path,{})).json()).data
    assert.equal(both.delivered.find(e=>e.key==='1:23').alertId,suspectedAlert)
    assert.equal(created.length,4)
    // A final confirmation appears only on the last DELETE response.
    events.push({type:'fall',epoch:1,event_id:5,start_frame:1933,confirmed_frame:1934,confidence:.95,ts:Date.now(),key:'1:5'})
    assert.equal((await request('/'+data.session_id,undefined,'different-admin','DELETE')).status,403)
    assert.equal((await request('/'+data.session_id,undefined,'admin-1','DELETE')).status,200)
    assert.equal((await (await request(path,{})).json()).data.delivered.length,6)
    assert.equal(created.length,5)
  } finally {
    for(const s of [relay,core,algo])s.closeAllConnections()
    await Promise.all([relay,core,algo].map(s=>new Promise(r=>s.close(r))))
  }
})