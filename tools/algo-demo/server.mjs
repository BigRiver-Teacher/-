#!/usr/bin/env node
/**
 * 朝夕护行 · 算法测试演示中转服务（轻量、零依赖、只监听 127.0.0.1）
 *
 * 职责：
 *   1. 默认 stream：业务 JWT 鉴权、代理 Python WebRTC 信令和 SSE，不处理媒体。
 *   2. 显式 ALGO_DEMO_MODE=slice 时开放旧 FFmpeg/MJPEG 切片接口用于对照。
 *
 * Python stream 独占本机摄像头，API Key 只保存在服务端；页面只收单个视频轨道。
 *
 * 启动：node tools/algo-demo/server.mjs
 * 环境变量：ALGO_DEMO_PORT(8091) CAMERA_NAME(Integrated Camera) DEMO_WIDTH(640) DEMO_FPS(12)
 *          DEMO_SLICE_SEC(3) DEMO_MAX_QUEUE_AGE_MS(6000) DEMO_MAX_QUEUE_LEN(1)
 *          DEMO_INFER_TIMEOUT_MS(60000) ALGORITHM_ORIGIN(http://127.0.0.1:8001)
 *          BACKEND_ORIGIN(http://127.0.0.1:8080) FALL_API_KEY / FFMPEG_BIN
 */
import { spawn } from 'node:child_process'
import { createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, unlinkSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { basename, join } from 'node:path'
import { tmpdir } from 'node:os'
import { fileURLToPath } from 'node:url'
import { parseSegmentManifest } from './segment-manifest.mjs'
import { resolveFfmpeg } from './ffmpeg-path.mjs'
import { proxyStream } from './stream-proxy.mjs'
import { createLiveAlertBridge } from './live-alert-bridge.mjs'

const PORT = Number(process.env.ALGO_DEMO_PORT || 8091)
const HOST = '127.0.0.1'
const ALGO_BASE = process.env.ALGORITHM_ORIGIN || 'http://127.0.0.1:8001'
const BACKEND_BASE = process.env.BACKEND_ORIGIN || 'http://127.0.0.1:8080'
const CAMERA = process.env.CAMERA_NAME || 'Integrated Camera'
const WIDTH = Number(process.env.DEMO_WIDTH || 640)
const FPS = Number(process.env.DEMO_FPS || 12)
const SLICE_SEC = Number(process.env.DEMO_SLICE_SEC || 3)
// 连续会话链路开关：默认开启。关闭时回退到「每片独立文件检测」的旧路径，
// 仅用于对照，因为旧路径每段都会重置 LSTM 窗口与候选证据。
const LIVE_ENABLED = (process.env.ALGO_DEMO_LIVE_ENABLED || 'true').toLowerCase() !== 'false'
const INFER_TIMEOUT_MS = Number(process.env.DEMO_INFER_TIMEOUT_MS || 60000)
// 有界队列：积压超过这个年龄、或长度超过上限时丢最旧的切片，宁可显式丢片
// 也不让「落后于采集」的片段挤在一起假装连续。算法端同样按上限校验。
const MAX_QUEUE_AGE_MS = Number(process.env.DEMO_MAX_QUEUE_AGE_MS || 6000)
const MAX_QUEUE_LEN = Math.max(1, Number(process.env.DEMO_MAX_QUEUE_LEN || 1))

/** 优先取环境变量，其次读 algorithm/.env（与 Vite 代理保持一致，避免把 Key 写进前端） */
function resolveApiKey() {
  if (process.env.FALL_API_KEY) return process.env.FALL_API_KEY.trim()
  try {
    const envPath = fileURLToPath(new URL('../../algorithm/.env', import.meta.url))
    if (!existsSync(envPath)) return ''
    const m = readFileSync(envPath, 'utf-8').match(/^FALL_API_KEY=(.+)$/m)
    return m ? m[1].trim() : ''
  } catch {
    return ''
  }
}
const API_KEY = resolveApiKey()

const FFMPEG = resolveFfmpeg()
const FFMPEG_FOUND = Boolean(FFMPEG)

const ROOT = join(tmpdir(), 'zhaoxi-algo-demo')
const SEG_DIR = join(ROOT, 'seg')
const CLIP_DIR = join(ROOT, 'clips')
for (const d of [ROOT, SEG_DIR, CLIP_DIR]) mkdirSync(d, { recursive: true })

const state = {
  running: false,
  sessionId: '',
  // 会话归属令牌：异步回调必须带着自己的 epoch 回来，与当前值不一致就丢弃结果，
  // 否则「A 停止、B 启动」后 A 的迟到响应会写进 B 的计数（旧会话污染新会话）。
  epoch: 0,
  // 本次会话独占的切片目录：两次会话共用目录时，A 的清理会删掉 B 的同名切片。
  segDir: '',
  clipDir: '',
  manifestSequence: -1,
  status: 'stopped',
  // Wall-clock is only used for display; source PTS comes from the manifest.
  captureT0: 0,
  // 有界待处理队列：[{ file, capturedAtMs }]，按采集顺序排列。
  queue: [],
  // 在途请求的中止控制器：停止时立刻取消，不再等它超时。
  abort: null,
  // 算法侧 live 会话（连续切片）：与页面会话 id 分开记录
  algorithmSessionId: '',
  sequence: 0,
  continuityEpoch: 0,
  coverageComplete: true,
  liveMode: false,
  startedAt: 0,
  slices: 0,
  dropped: 0,
  failed: 0,
  processing: false,
  persons: 0,
  falls: 0,
  totalFalls: 0,
  latencyMs: 0,
  clip: '',
  events: [],
  samples: [],
  camera: CAMERA,
  error: '',
}

let ffmpegProc = null
let segTimer = null
let startingPromise = null
let stoppingPromise = null
const pendingCloseSessions = new Set()
// 正在推理的切片：它已出队但文件还在磁盘上，必须避免下一轮扫描重复入队。
let inFlightFile = ''
const sseClients = new Set()
const mjpegClients = new Set()
let latestFrame = null
// 标注流：算法返回的标注 mp4 由 ffmpeg 以 1x 速度回放成 MJPEG，叠加检测框/标签/置信度
let latestAnnotated = null
let annotatedReady = false
let playerProc = null
let pendingClip = null
let annotBuf = Buffer.alloc(0)
const authCache = new Map()
const liveAlertBridge = createLiveAlertBridge({ algorithmOrigin: ALGO_BASE, apiKey: API_KEY, backendOrigin: BACKEND_BASE })

// ==================== 工具 ====================
function json(res, code, payload) {
  const body = JSON.stringify({ code, message: payload?.message || (code === 200 ? '操作成功' : '操作失败'), data: payload?.data ?? null })
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(body)
}

function broadcast(obj) {
  const line = `data: ${JSON.stringify({ sessionId: state.sessionId, ...obj })}\n\n`
  for (const res of sseClients) {
    try {
      res.write(line)
    } catch {
      sseClients.delete(res)
    }
  }
}

async function authorize(token) {
  if (!token) return null
  const cached = authCache.get(token)
  if (cached && cached.exp > Date.now()) return cached.role
  try {
    const r = await fetch(`${BACKEND_BASE}/api/user/profile`, {
      headers: { Authorization: `Bearer ${token}` },
      signal: AbortSignal.timeout(5000),
    })
    if (!r.ok) return null
    const body = await r.json()
    const role = body?.data?.role || body?.data?.user?.role || ''
    if (!['admin', 'staff'].includes(role)) return null
    authCache.set(token, { role, exp: Date.now() + 60000 })
    return role
  } catch {
    return null
  }
}

function readToken(req, url) {
  const h = req.headers.authorization || ''
  if (h.startsWith('Bearer ')) return h.slice(7).trim()
  return url.searchParams.get('token') || ''
}

// ==================== 摄像头采集 ====================
function startCapture(segDir) {
  const segPattern = join(segDir, 'seg_%05d.mp4')
  // 采集进程也归属会话：旧进程的 close/error 迟到时不能把新会话的 running 关掉。
  const ownerEpoch = state.epoch
  const owns = () => ownerEpoch === state.epoch
  // 源时间原点 = 采集真正开始的时刻（建会话/加载模型的时间不能算进去）。
  state.captureT0 = Date.now()
  const args = [
    '-hide_banner', '-loglevel', 'error', '-y',
    '-f', 'dshow', '-rtbufsize', '32M', '-i', `video=${CAMERA}`,
    '-filter_complex', `[0:v]scale=${WIDTH}:-2,fps=${FPS},split=2[a][b]`,
    '-map', '[a]', '-c:v', 'mjpeg', '-q:v', '5', '-f', 'mjpeg', 'pipe:1',
    '-map', '[b]', '-c:v', 'libx264', '-preset', 'veryfast', '-tune', 'zerolatency',
    '-g', String(FPS * SLICE_SEC), '-pix_fmt', 'yuv420p',
    '-force_key_frames', `expr:gte(t,n_forced*${SLICE_SEC})`,
    '-f', 'segment', '-segment_time', String(SLICE_SEC), '-reset_timestamps', '1',
    '-segment_list', join(segDir, 'segments.csv'), '-segment_list_type', 'csv',
    '-segment_list_size', '128',
    '-strftime', '0', segPattern,
  ]
  ffmpegProc = spawn(FFMPEG, args, { windowsHide: true })
  let errBuf = ''
  ffmpegProc.stderr.on('data', (d) => {
    errBuf = (errBuf + d.toString()).slice(-2000)
  })
  ffmpegProc.stdout.on('data', (chunk) => { if (owns() && state.running) pushFrames(chunk) })
  ffmpegProc.on('close', (code) => {
    if (!owns()) return
    const wasRunning = state.running
    state.running = false
    state.error = code === 0 || !wasRunning ? state.error : `ffmpeg 退出(${code})：${lastLine(errBuf)}`
    if (wasRunning) stopSession().catch(() => {})
  })
  ffmpegProc.on('error', (e) => {
    if (!owns()) return
    state.running = false
    state.error = `无法启动 ffmpeg：${e.message}`
    stopSession().catch(() => {})
  })
}

function lastLine(text) {
  const lines = (text || '').trim().split(/\r?\n/).filter(Boolean)
  return lines.length ? lines[lines.length - 1].slice(0, 200) : ''
}

/** 把 ffmpeg stdout 的 MJPEG 字节流拆成单帧，缓存最新帧并广播 */
function pushFrames(chunk) {
  frameBuf = frameBuf.length ? Buffer.concat([frameBuf, chunk]) : chunk
  for (;;) {
    const start = frameBuf.indexOf(Buffer.from([0xff, 0xd8, 0xff]))
    if (start < 0) {
      frameBuf = Buffer.alloc(0)
      return
    }
    const end = frameBuf.indexOf(Buffer.from([0xff, 0xd9]), start + 3)
    if (end < 0) {
      frameBuf = frameBuf.subarray(start)
      return
    }
    const jpg = frameBuf.subarray(start, end + 2)
    frameBuf = frameBuf.subarray(end + 2)
    latestFrame = jpg
    // 标注流就绪后，原始帧只保留给新连接的兜底首帧，不再推给客户端
    if (annotatedReady) continue
    const header = Buffer.concat([
      Buffer.from(`--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpg.length}\r\n\r\n`),
      jpg,
      Buffer.from('\r\n'),
    ])
    for (const res of mjpegClients) {
      try {
        res.write(header)
      } catch {
        mjpegClients.delete(res)
      }
    }
  }
}
/**
 * 回放一段标注视频为 MJPEG，推给前端。
 * 只保留最新一段（pendingClip 深度=1），避免延迟越积越多。
 */
function playClip(name, owner = { epoch: state.epoch, clipDir: state.clipDir }) {
  if (owner.epoch !== state.epoch || !state.running) return
  if (playerProc) { pendingClip = name; return }
  const full = join(owner.clipDir, basename(name))
  if (!existsSync(full)) return
  const proc = spawn(FFMPEG, [
    '-hide_banner', '-loglevel', 'error', '-re', '-i', full,
    '-an', '-f', 'mjpeg', '-q:v', '5', 'pipe:1',
  ], { windowsHide: true })
  playerProc = proc
  const owns = () => owner.epoch === state.epoch && playerProc === proc
  proc.stdout.on('data', (chunk) => { if (owns() && state.running) pushAnnotated(chunk) })
  proc.stderr.on('data', () => {})
  proc.on('close', () => {
    if (!owns()) return
    playerProc = null
    const next = pendingClip
    pendingClip = null
    if (next) playClip(next, owner)
  })
  proc.on('error', () => {
    if (!owns()) return
    playerProc = null
    pendingClip = null
  })
}

function pushAnnotated(chunk) {
  annotBuf = annotBuf.length ? Buffer.concat([annotBuf, chunk]) : chunk
  for (;;) {
    const start = annotBuf.indexOf(Buffer.from([0xff, 0xd8, 0xff]))
    if (start < 0) {
      annotBuf = Buffer.alloc(0)
      return
    }
    const end = annotBuf.indexOf(Buffer.from([0xff, 0xd9]), start + 3)
    if (end < 0) {
      annotBuf = annotBuf.subarray(start)
      return
    }
    const jpg = annotBuf.subarray(start, end + 2)
    annotBuf = annotBuf.subarray(end + 2)
    latestAnnotated = jpg
    annotatedReady = true
    const header = Buffer.concat([
      Buffer.from(`--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpg.length}\r\n\r\n`),
      jpg,
      Buffer.from('\r\n'),
    ])
    for (const res of mjpegClients) {
      try {
        res.write(header)
      } catch {
        mjpegClients.delete(res)
      }
    }
  }
}

function terminateProcess(proc) {
  if (!proc || proc.exitCode != null || proc.signalCode != null) return Promise.resolve()
  return new Promise((resolve) => {
    proc.once('close', resolve)
    try { proc.kill() } catch { resolve() }
  })
}

function stopPlayback() {
  pendingClip = null
  annotBuf = Buffer.alloc(0)
  latestAnnotated = null
  annotatedReady = false
  const proc = playerProc
  playerProc = null
  return terminateProcess(proc)
}

let frameBuf = Buffer.alloc(0)

function stopCapture() {
  const playbackStopped = stopPlayback()
  if (segTimer) {
    clearInterval(segTimer)
    segTimer = null
  }
  const proc = ffmpegProc
  ffmpegProc = null
  const captureStopped = terminateProcess(proc)
  frameBuf = Buffer.alloc(0)
  latestFrame = null
  for (const res of mjpegClients) {
    try {
      res.end()
    } catch {
      /* ignore */
    }
  }
  mjpegClients.clear()
  return Promise.all([playbackStopped, captureStopped])
}

// ==================== 切片 → 算法 ====================
/**
 * 采集侧只做「入队」：忙碌时也必须继续扫描，否则积压会静默堆在磁盘上，
 * 等空闲后又从最旧的开始追，画面就永远落后于摄像头。
 *
 * 队列有界：超过 MAX_QUEUE_AGE_MS 的切片直接丢弃（此时它已落后采集太久，
 * 推理结果对当前画面没有意义），超过 MAX_QUEUE_LEN 时丢最旧的。丢片一定会
 * 把 coverageComplete 置 false —— 不允许把「没检测」伪装成「连续检测」。
 */
function scanSegments() {
  if (!state.running) return
  let ready
  try {
    ready = parseSegmentManifest(readFileSync(join(state.segDir, 'segments.csv'), 'utf8'))
  } catch { return }
  for (const { name, startMs, endMs } of ready) {
    const sequence = sequenceFromName(name)
    if (sequence <= state.manifestSequence) continue
    const full = join(state.segDir, name)
    let mtime
    try { mtime = statSync(full).mtimeMs } catch { continue }
    state.manifestSequence = sequence
    purgeStaleQueued()
    if (state.queue.length >= MAX_QUEUE_LEN) dropSlice(state.queue.shift(), 'QUEUE_FULL')
    state.queue.push({ file: full, capturedAtMs: mtime, startMs, endMs })
  }
  purgeStaleQueued()
  pumpQueue()
}

function purgeStaleQueued() {
  while (state.queue.length && Date.now() - state.queue[0].capturedAtMs > MAX_QUEUE_AGE_MS) {
    dropSlice(state.queue.shift(), 'QUEUE_AGE')
  }
}

function dropSlice(item, reason) {
  if (!item) return
  try {
    unlinkSync(item.file)
  } catch {
    /* ignore */
  }
  const first = state.dropped === 0
  state.dropped++
  state.coverageComplete = false
  if (first) {
    broadcast({ type: 'error', message: `切片积压被丢弃（${reason}），覆盖不完整` })
  }
}

/** 单飞行：一次只用一段推理，队列按采集顺序出队。 */
function pumpQueue() {
  purgeStaleQueued()
  if (!state.running || state.processing || state.queue.length === 0) return
  const item = state.queue.shift()
  processSlice(item, {
    epoch: state.epoch,
    algoSessionId: state.algorithmSessionId,
    segDir: state.segDir,
    clipDir: state.clipDir,
    signal: state.abort ? state.abort.signal : null,
    captureT0: state.captureT0,
  }).catch(() => {})
}

function sequenceFromName(file) {
  const m = basename(file).match(/(\d+)\.mp4$/)
  return m ? Number(m[1]) : 0
}

async function processSlice({ file, capturedAtMs, startMs, endMs }, owner) {
  // 归属校验：旧会话的异步回调绝不能写新会话的计数/事件/序号。
  const owns = () => owner.epoch === state.epoch
  state.processing = true
  inFlightFile = file
  const t0 = Date.now()
  // Source PTS is supplied by FFmpeg, independent of write scheduling.
  const seq = sequenceFromName(file)
  const queueAgeMs = Math.max(0, Math.round(t0 - capturedAtMs))
  const timeout = AbortSignal.timeout(INFER_TIMEOUT_MS)
  const signal = owner.signal ? AbortSignal.any([owner.signal, timeout]) : timeout
  try {
    const buf = readFileSync(file)
    const fd = new FormData()
    fd.append('file', new Blob([buf], { type: 'video/mp4' }), basename(file))

    let data
    if (owner.algoSessionId) {
      // 连续会话：按采集序号提交（失败/丢片不补号，于是缺口可见），
      // 服务端保留 tracker / LSTM 窗口 / 候选证据。
      fd.append('sequence', String(seq))
      fd.append('segment_id', basename(file, '.mp4'))
      fd.append('start_pts_ms', String(startMs))
      fd.append('end_pts_ms', String(endMs))
      fd.append('continuity_epoch', String(state.continuityEpoch))
      fd.append('queue_age_ms', String(queueAgeMs))
      const res = await fetch(
        `${ALGO_BASE}/api/fall-detection/live/sessions/${owner.algoSessionId}/segments`,
        {
          method: 'POST',
          body: fd,
          headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
          signal,
        },
      )
      const body = await res.json()
      if (!res.ok || body.code !== 200) throw new Error(body?.message || `算法返回 ${res.status}`)
      if (!owns()) return
      data = body.data || {}
      if (data.session_id !== owner.algoSessionId || data.segment_id !== basename(file, '.mp4')) {
        throw new Error('算法返回的会话或片段不匹配')
      }
      if (typeof data.continuity_epoch === 'number') state.continuityEpoch = data.continuity_epoch
      if (data.coverage_complete === false) state.coverageComplete = false
      if (data.skipped) {
        state.dropped++
        state.coverageComplete = false
      } else if (data.discontinuity) {
        broadcast({ type: 'error', message: '检测时间轴出现缺口，已重新预热（该段可能漏检）' })
      }
    } else {
      fd.append('with_output', 'true')
      const res = await fetch(`${ALGO_BASE}/api/fall-detection/detect`, {
        method: 'POST',
        body: fd,
        headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
        signal,
      })
      const body = await res.json()
      if (!res.ok || body.code !== 200) throw new Error(body?.message || `算法返回 ${res.status}`)
      if (!owns()) return
      data = body.data || {}
    }

    if (data.skipped) {
      broadcast({
        type: 'error',
        message: `切片排队过久未送检（${data.skip_reason || 'QUEUE_AGE_EXCEEDED'}），覆盖不完整`,
      })
      return
    }

    const summary = data.summary || {}
    state.slices++
    state.sequence = seq
    state.persons = summary.persons_tracked ?? 0
    if (owner.algoSessionId) {
      // 服务端累计：直接反映本会话真实跌倒数，不做客户端二次累加
      state.falls = summary.session_total_falls ?? 0
      state.totalFalls = state.falls
    } else {
      state.falls = summary.total_falls ?? 0
      state.totalFalls += state.falls
    }
    state.latencyMs = Date.now() - capturedAtMs
    state.error = ''
    const events = [...(data.new_events || []), ...(data.events || [])]
    for (const e of events) {
      const key = e.event_uid || `${owner.epoch}-${e.event_id}-${e.timestamp_start}-${e.track_id}`
      if (!state.events.some((x) => x.key === key)) {
        state.events.unshift({ key, type: e.type, confidence: e.confidence, ts: Date.now(), at: e.timestamp_start })
      }
    }
    state.events = state.events.slice(0, 20)
    if (data.output_url) {
      const prev = state.clip
      const fetched = await fetchClip(data.output_url, owner)
      // fetchClip 内部有 await：回来时可能已经换了会话，不能再写。
      if (!owns()) return
      state.clip = fetched
      // 只回放新出现的标注片段，取回失败时沿用旧片段不重复播放
      if (state.clip && state.clip !== prev) playClip(state.clip, owner)
    }
    state.samples.push({ ts: Date.now(), persons: state.persons, falls: state.falls })
    state.samples = state.samples.slice(-120)
    broadcast({
      type: 'stats',
      sessionId: state.sessionId,
      annotated: annotatedReady,
      failed: state.failed,
      coverageComplete: state.coverageComplete,
      persons: state.persons,
      falls: state.falls,
      totalFalls: state.totalFalls,
      latencyMs: state.latencyMs,
      slices: state.slices,
      dropped: state.dropped,
      events: state.events,
      clip: state.clip,
      sample: state.samples[state.samples.length - 1],
    })
  } catch (e) {
    if (!owns()) return
    // 被停止操作主动取消不算失败，避免停止瞬间刷一条红字。
    if (e?.name === 'AbortError') return
    state.failed++
    state.error = `切片检测失败：${e.message}`
    broadcast({ type: 'error', message: state.error })
  } finally {
    try {
      unlinkSync(file)
    } catch {
      /* ignore */
    }
    if (inFlightFile === file) inFlightFile = ''
    // 只有仍是当前会话才清标志：旧会话迟到时不能把新会话的 processing 关掉，
    // 否则新会话会并发跑第二段推理。
    if (owns()) {
      state.processing = false
      pumpQueue()
    }
  }
}

async function fetchClip(outputUrl, owner) {
  try {
    const name = `clip_${Date.now()}.mp4`
    const r = await fetch(`${ALGO_BASE}${outputUrl}`, {
      headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
      signal: owner.signal ? AbortSignal.any([owner.signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000),
    })
    if (!r.ok) return state.clip
    const buf = Buffer.from(await r.arrayBuffer())
    if (owner.epoch !== state.epoch || !state.running) return ''
    // 只保留最近 5 段，避免占满磁盘
    const olds = readdirSync(owner.clipDir).filter((n) => n.endsWith('.mp4')).sort()
    for (const old of olds.slice(0, -4)) {
      try {
        rmSync(join(owner.clipDir, old))
      } catch {
        /* ignore */
      }
    }
    writeFileSync(join(owner.clipDir, name), buf)
    return name
  } catch {
    return state.clip
  }
}

// ==================== 会话 ====================
function publicState() {
  return {
    running: state.running,
    status: state.status,
    camera: state.camera,
    sessionId: state.sessionId,
    startedAt: state.startedAt,
    slices: state.slices,
    dropped: state.dropped,
    failed: state.failed,
    persons: state.persons,
    falls: state.falls,
    totalFalls: state.totalFalls,
    latencyMs: state.latencyMs,
    clip: state.clip,
    events: state.events,
    samples: state.samples,
    annotated: annotatedReady,
    error: state.error,
    fps: FPS,
    width: WIDTH,
    sliceSec: SLICE_SEC,
    // 连续会话可观测性：序列号、连续性编号与覆盖缺口都必须能看见
    liveMode: state.liveMode,
    algorithmSessionId: state.algorithmSessionId,
    sequence: state.sequence,
    continuityEpoch: state.continuityEpoch,
    coverageComplete: state.coverageComplete,
    // 有界队列可观测性：积压深度与年龄上限都要能在页面上看见
    queueDepth: state.queue.length,
    maxQueueAgeMs: MAX_QUEUE_AGE_MS,
    maxQueueLen: MAX_QUEUE_LEN,
  }
}

/** Close is complete only when the algorithm confirms the worker has exited. */
async function closeAlgoSession(id) {
  if (!id) return
  pendingCloseSessions.add(id)
  for (let attempt = 0; attempt < 60; attempt++) {
    const res = await fetch(`${ALGO_BASE}/api/fall-detection/live/sessions/${id}`, {
      method: 'DELETE',
      headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
      signal: AbortSignal.timeout(10000),
    })
    if (res.status === 404 || res.status === 410) { pendingCloseSessions.delete(id); return }
    const body = await res.json()
    if (!res.ok || body.code !== 200) throw new Error(body.message || '关闭算法会话失败')
    if (body.data?.status === 'closed') { pendingCloseSessions.delete(id); return }
    await new Promise((resolve) => setTimeout(resolve, 250))
  }
  throw new Error('算法仍在停止，请稍后再次结束演示')
}

async function createAlgoSession(epoch) {
  const res = await fetch(`${ALGO_BASE}/api/fall-detection/live/sessions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(API_KEY ? { 'X-API-Key': API_KEY } : {}) },
    body: JSON.stringify({ fps: FPS, width: WIDTH, height: Math.round(WIDTH * 3 / 4), confidence: 0.4, with_output: true }),
    signal: AbortSignal.timeout(120000),
  })
  const body = await res.json()
  if (!res.ok || body.code !== 200) throw new Error(body.message || `HTTP ${res.status}`)
  const id = body.data.session_id
  if (epoch !== state.epoch || state.status !== 'starting') {
    try { await closeAlgoSession(id) } catch (error) { error.cleanupFailed = true; throw error }
    throw new Error('启动已取消')
  }
  return id
}

function startSession() {
  if (stoppingPromise || state.status === 'stopping') return Promise.reject(new Error('正在停止，请等待资源释放'))
  if (startingPromise) return startingPromise
  if (state.status === 'running') return Promise.resolve(publicState())
  if (!FFMPEG_FOUND) {
    throw new Error('未找到 ffmpeg，请安装 ffmpeg 或执行 pip install imageio-ffmpeg，或设置 FFMPEG_BIN 指向 ffmpeg.exe')
  }
  state.epoch += 1
  const epoch = state.epoch
  state.status = 'starting'
  state.running = false
  state.sessionId = `demo-${Date.now()}-${epoch}`
  state.startedAt = Date.now()
  Object.assign(state, { slices: 0, dropped: 0, failed: 0, falls: 0, totalFalls: 0,
    persons: 0, latencyMs: 0, events: [], samples: [], error: '', clip: '',
    liveMode: LIVE_ENABLED, algorithmSessionId: '', sequence: 0, continuityEpoch: 0,
    coverageComplete: true, queue: [], processing: false, manifestSequence: -1 })
  state.abort = new AbortController()
  state.segDir = join(SEG_DIR, state.sessionId)
  state.clipDir = join(CLIP_DIR, state.sessionId)
  mkdirSync(state.segDir, { recursive: true })
  mkdirSync(state.clipDir, { recursive: true })
  startingPromise = (async () => {
    try {
      if (state.liveMode) {
        const id = await createAlgoSession(epoch)
        if (epoch !== state.epoch) { await closeAlgoSession(id); throw new Error('启动已取消') }
        state.algorithmSessionId = id
      }
      if (epoch !== state.epoch || state.status !== 'starting') throw new Error('启动已取消')
      state.status = 'running'
      state.running = true
      startCapture(state.segDir)
      segTimer = setInterval(scanSegments, 700)
      broadcast({ type: 'status', ...publicState() })
      return publicState()
    } catch (error) {
      if (epoch === state.epoch) {
        state.running = false
        state.status = 'failed'
        state.error = error.message
        if (state.algorithmSessionId) {
          await closeAlgoSession(state.algorithmSessionId)
          state.algorithmSessionId = ''
        }
        broadcast({ type: 'status', ...publicState() })
      }
      throw error
    }
  })().finally(() => { startingPromise = null })
  return startingPromise
}

function stopSession() {
  if (stoppingPromise) return stoppingPromise
  if (state.status === 'stopped') return Promise.resolve(publicState())
  state.status = 'stopping'
  state.running = false
  state.epoch += 1
  const sid = state.algorithmSessionId
  const segDir = state.segDir
  const clipDir = state.clipDir
  state.abort?.abort()
  const processesStopped = stopCapture()
  const startFinished = startingPromise
  state.queue = []
  state.processing = false
  stoppingPromise = (async () => {
    await Promise.all([processesStopped,
      ...[...new Set([sid, ...pendingCloseSessions])].map((id) => closeAlgoSession(id)),
      startFinished?.catch((error) => {
      if (error.cleanupFailed) throw error
    })])
    state.algorithmSessionId = ''
    for (const dir of [segDir, clipDir]) {
      if (dir && (dir.startsWith(ROOT + '\\') || dir.startsWith(ROOT + '/'))) {
        try { rmSync(dir, { recursive: true, force: true }) } catch { /* late file handle: clean on next maintenance */ }
      }
    }
    state.status = 'stopped'
    broadcast({ type: 'status', ...publicState() })
    return publicState()
  })().finally(() => { stoppingPromise = null })
  return stoppingPromise
}

// ==================== HTTP ====================
const server = createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || HOST}`)
  const path = url.pathname.replace(/^\/api\/algo-demo/, '')
  const token = readToken(req, url)

  if (req.method === 'OPTIONS') {
    res.writeHead(204, { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': '*', 'Access-Control-Allow-Methods': '*' })
    res.end()
    return
  }

  const role = await authorize(token)
  if (!role) return json(res, 403, { message: '无权访问，仅管理员端可用' })

  if (path.startsWith('/stream/')) {
    if (await liveAlertBridge(req, res, path, token)) return
    return proxyStream(req, res, path, { algorithmOrigin: ALGO_BASE, apiKey: API_KEY })
  }
  // Legacy slice endpoints require explicit opt-in and are never a stream fallback.
  if ((process.env.ALGO_DEMO_MODE || 'stream') !== 'slice') {
    return json(res, 410, { message: '已启用连续视频，请使用 stream 会话接口' })
  }

  // SSE：统计/事件推送
  if (req.method === 'GET' && path === '/events') {
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache, no-transform',
      Connection: 'keep-alive',
      'X-Accel-Buffering': 'no',
    })
    res.write(`data: ${JSON.stringify({ type: 'status', ...publicState() })}\n\n`)
    sseClients.add(res)
    const beat = setInterval(() => {
      try {
        res.write(': ping\n\n')
      } catch {
        /* ignore */
      }
    }, 15000)
    req.on('close', () => {
      clearInterval(beat)
      sseClients.delete(res)
    })
    return
  }

  // MJPEG 实时画面
  if (req.method === 'GET' && path === '/live.mjpg') {
    res.writeHead(200, {
      'Content-Type': 'multipart/x-mixed-replace; boundary=frame',
      'Cache-Control': 'no-cache, no-store',
      Connection: 'keep-alive',
    })
    mjpegClients.add(res)
    const first = latestAnnotated || latestFrame
    if (first) res.write(Buffer.concat([Buffer.from(`--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${first.length}\r\n\r\n`), first, Buffer.from('\r\n')]))
    req.on('close', () => mjpegClients.delete(res))
    return
  }

  if (req.method === 'GET' && path === '/status') return json(res, 200, { data: publicState() })

  if (req.method === 'POST' && path === '/session/start') {
    try {
      return json(res, 200, { data: await startSession() })
    } catch (e) {
      return json(res, 500, { message: `启动失败：${e.message}` })
    }
  }

  if (req.method === 'POST' && path === '/session/stop') {
    try {
      return json(res, 200, { data: await stopSession() })
    } catch (e) {
      return json(res, 500, { message: `停止失败：${e.message}` })
    }
  }

  if (req.method === 'GET' && path.startsWith('/clip/')) {
    const name = basename(decodeURIComponent(path.slice('/clip/'.length)))
    const full = join(state.clipDir, name)
    if (!existsSync(full)) return json(res, 404, { message: '切片不存在' })
    res.writeHead(200, { 'Content-Type': 'video/mp4', 'Cache-Control': 'no-store' })
    createReadStream(full).pipe(res)
    return
  }

  json(res, 404, { message: '接口不存在' })
})

server.listen(PORT, HOST, () => {
  console.log(`[algo-demo] mode=${process.env.ALGO_DEMO_MODE || 'stream'} (stream: Python camera/WebRTC; slice: legacy)`)
  console.log(`[algo-demo] relay listening on http://${HOST}:${PORT}`)
  console.log(`[algo-demo] algorithm=${ALGO_BASE} backend=${BACKEND_BASE} apiKey=${API_KEY ? 'on' : 'off'}`)
  if (process.env.ALGO_DEMO_MODE === 'slice') {
    console.log(`[algo-demo] legacy camera="${CAMERA}" ${WIDTH}px@${FPS}fps/${SLICE_SEC}s live=${LIVE_ENABLED}`)
    console.log(`[algo-demo] ffmpeg=${FFMPEG}${FFMPEG_FOUND ? '' : ' （未找到，请设置 FFMPEG_BIN）'}`)
  }
})

process.on('SIGINT', () => {
  // 先关闭算法 live 会话（释放接管中的 pipeline），再退出
  Promise.resolve(stopSession())
    .catch(() => {})
    .finally(() => server.close(() => process.exit(0)))
})
