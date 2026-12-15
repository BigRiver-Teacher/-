import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import vm from 'node:vm'
import { EventEmitter } from 'node:events'
import { parseSegmentManifest } from '../segment-manifest.mjs'

function harness(fetchImpl) {
  const source = fs.readFileSync(new URL('../server.mjs', import.meta.url), 'utf8')
  const body = source.split('// ==================== HTTP')[0]
    .split('\n').filter((line) => !line.startsWith('import ')).join('\n')
    .replaceAll('import.meta.url', "'file:///unused/server.mjs'")
  const procs = [], writes = [], removals = [], calls = []
  let manifest = '', timers = 0
  const context = vm.createContext({
    process: { env: {} }, Buffer, URL, FormData, Blob, AbortSignal, AbortController,
    console, Date, setTimeout, parseSegmentManifest, resolveFfmpeg: () => '/virtual/ffmpeg',
    join: path.join, basename: path.basename, tmpdir: () => '/virtual',
    existsSync: () => true, mkdirSync: () => {},
    readdirSync: () => [], statSync: () => ({ mtimeMs: Date.now() - 500 }),
    readFileSync: (name) => name.endsWith('segments.csv') ? manifest : Buffer.from('video'),
    unlinkSync: (name) => removals.push(name), rmSync: (name) => removals.push(name),
    writeFileSync: (name) => writes.push(name),
    setInterval: () => ++timers, clearInterval: () => {},
    spawn: () => {
      const proc = new EventEmitter()
      proc.stdout = new EventEmitter(); proc.stderr = new EventEmitter()
      proc.kill = () => queueMicrotask(() => { proc.exitCode = 0; proc.emit('close', 0) })
      procs.push(proc)
      return proc
    },
    fetch: async (url, options) => {
      calls.push({ url, options })
      return fetchImpl ? fetchImpl(url, options) : response({ status: 'closed', session_id: 'algo' })
    },
  })
  vm.runInContext(body, context)
  return {
    run: (code) => vm.runInContext(code, context), procs, writes, removals, calls,
    setManifest: (value) => { manifest = value },
    get timers() { return timers },
  }
}

function response(data) {
  return { ok: true, status: 200, json: async () => ({ code: 200, data }) }
}

test('stop during model loading closes the late algorithm session and never captures', async () => {
  let finishCreate
  const h = harness((url) => url.endsWith('/live/sessions')
    ? new Promise((resolve) => { finishCreate = resolve }) : response({ status: 'closed' }))
  const start = h.run('startSession()').catch((error) => error)
  const stop = h.run('stopSession()')
  finishCreate(response({ session_id: 'late' }))
  assert.match((await start).message, /取消/)
  await stop
  assert.equal(h.procs.length, 0)
  assert.equal(h.timers, 0)
  assert.equal(h.run('state.status'), 'stopped')
  assert.ok(h.calls.some(({ url, options }) => url.endsWith('/late') && options.method === 'DELETE'))
})

test('a late old player close or frame cannot alter the new player', async () => {
  const h = harness()
  h.run("state.running=true;state.status='running';state.clipDir='/virtual/clips/a';playClip('old.mp4')")
  const old = h.procs[0]
  await h.run('stopPlayback()')
  h.run("state.epoch++;playClip('new.mp4')")
  old.emit('close')
  old.stdout.emit('data', Buffer.from([0xff, 0xd8, 0xff, 0xd9]))
  assert.equal(h.run('playerProc !== null'), true)
  assert.equal(h.run('annotatedReady'), false)
})

test('download finishing after stop performs no writes or deletion', async () => {
  let finishDownload
  const h = harness(() => ({ ok: true, arrayBuffer: () => new Promise((r) => { finishDownload = r }) }))
  h.run("state.running=true;state.clipDir='/virtual/clips/old'")
  const download = h.run("fetchClip('/output.mp4',{epoch:state.epoch,clipDir:state.clipDir})")
  await new Promise((resolve) => setImmediate(resolve))
  h.run('state.epoch++;state.running=false')
  finishDownload(new ArrayBuffer(4))
  await download
  assert.equal(h.writes.length, 0)
  assert.equal(h.removals.length, 0)
})

test('busy capture keeps one latest pending segment and accounts for dropped coverage', () => {
  const h = harness()
  h.run("state.running=true;state.processing=true;state.segDir='/virtual/segments'")
  h.setManifest('seg_00000.mp4,0,3\nseg_00001.mp4,3,6\nseg_00002.mp4,6,9\n')
  h.run('scanSegments();scanSegments()')
  assert.equal(h.run('state.queue.length'), 1)
  assert.equal(h.run('state.queue[0].startMs'), 6000)
  assert.equal(h.run('state.dropped'), 2)
  assert.equal(h.run('state.coverageComplete'), false)
})

test('submitted timestamps use manifest PTS even when file modification time differs', async () => {
  const h = harness((url, options) => response({
    session_id: 'algo', segment_id: 'seg_00004', continuity_epoch: 0,
    summary: { session_total_falls: 0 }, events: [], new_events: [],
  }))
  h.run("state.running=true;state.algorithmSessionId='algo'")
  await h.run("processSlice({file:'/virtual/seg_00004.mp4',capturedAtMs:Date.now()-500,startMs:12500,endMs:15600},{epoch:state.epoch,algoSessionId:'algo'})")
  const fields = h.calls[0].options.body
  assert.equal(fields.get('start_pts_ms'), '12500')
  assert.equal(fields.get('end_pts_ms'), '15600')
})

test('old inference result cannot write new session counters', async () => {
  let finish
  const h = harness(() => new Promise((r) => { finish = r }))
  h.run('state.running=true')
  const job = h.run("processSlice({file:'/virtual/seg_00000.mp4',capturedAtMs:Date.now(),startMs:0,endMs:3000},{epoch:state.epoch,algoSessionId:'old'})")
  h.run('state.epoch++;state.totalFalls=0;state.processing=true')
  finish(response({ session_id: 'old', segment_id: 'seg_00000', summary: { session_total_falls: 9 } }))
  await job
  assert.equal(h.run('state.totalFalls'), 0)
  assert.equal(h.run('state.processing'), true)
})

test('a stop waits for actual child close and blocks restart meanwhile', async () => {
  const h = harness()
  h.run("state.running=true;state.status='running';state.clipDir='/virtual/clips/a';playClip('a.mp4')")
  const proc = h.procs[0]
  proc.kill = () => {}
  const stop = h.run('stopSession()')
  await assert.rejects(h.run('startSession()'), /正在停止/)
  assert.equal(h.run('state.status'), 'stopping')
  proc.emit('close')
  await stop
  assert.equal(h.run('state.status'), 'stopped')
})

test('concurrent starts reserve only one algorithm session', async () => {
  let finish
  const h = harness((url) => url.endsWith('/live/sessions')
    ? new Promise((resolve) => { finish = resolve }) : response({ status: 'closed' }))
  const first = h.run('startSession()')
  const second = h.run('startSession()')
  assert.equal(first, second)
  finish(response({ session_id: 'single' }))
  await first
  assert.equal(h.procs.length, 1)
  assert.equal(h.calls.filter(({ url }) => url.endsWith('/live/sessions')).length, 1)
  await h.run('stopSession()')
})

test('failure to close a late created session keeps stop blocked and can be retried', async () => {
  let finish, failClose = true
  const h = harness((url) => {
    if (url.endsWith('/live/sessions')) return new Promise((r) => { finish = r })
    if (failClose) throw new Error('network temporarily unavailable')
    return response({ status: 'closed' })
  })
  const start = h.run('startSession()').catch((e) => e)
  const stop = h.run('stopSession()')
  finish(response({ session_id: 'late' }))
  await start
  await assert.rejects(stop, /network/)
  await assert.rejects(h.run('startSession()'), /正在停止/)
  failClose = false
  await h.run('stopSession()')
  assert.equal(h.run('state.status'), 'stopped')
  assert.equal(h.run('pendingCloseSessions.size'), 0)
})

test('manifest accepts quoted completed records and ignores partial or invalid PTS', () => {
  assert.deepEqual(parseSegmentManifest('"seg_00001.mp4",3,6\nseg_00002.mp4,6,9'), [
    { name: 'seg_00001.mp4', startMs: 3000, endMs: 6000 },
  ])
  assert.deepEqual(parseSegmentManifest('seg_00001.mp4,6,3\n'), [])
})
