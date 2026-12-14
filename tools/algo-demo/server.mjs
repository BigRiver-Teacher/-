#!/usr/bin/env node
/**
 * 朝夕护行 · 算法测试演示中转服务（轻量、零依赖、只监听 127.0.0.1）
 *
 * 职责：
 *   1. 独占摄像头采集（ffmpeg dshow），实时输出 MJPEG 给前端预览（延迟≈0）
 *   2. 每 3 秒切一段 mp4，调用算法服务 /api/fall-detection/detect（不改算法代码）
 *   3. 聚合人数/事件/延迟，通过 SSE 推给前端
 *
 * 为什么要中转：Windows 摄像头是独占设备，浏览器 getUserMedia 与 ffmpeg 不能同时打开；
 * 且算法只接受视频文件、单实例串行推理，因此采集与切片必须集中在一个进程里做。
 *
 * 启动：node tools/algo-demo/server.mjs
 * 环境变量：ALGO_DEMO_PORT(8091) CAMERA_NAME(Integrated Camera) DEMO_WIDTH(640) DEMO_FPS(12)
 *          DEMO_SLICE_SEC(3) ALGORITHM_ORIGIN(http://127.0.0.1:8001) BACKEND_ORIGIN(http://127.0.0.1:8080)
 *          FALL_API_KEY / FFMPEG_BIN
 */
import { spawn } from 'node:child_process'
import { createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, unlinkSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { basename, join } from 'node:path'
import { homedir, tmpdir } from 'node:os'
import { fileURLToPath } from 'node:url'

const PORT = Number(process.env.ALGO_DEMO_PORT || 8091)
const HOST = '127.0.0.1'
const ALGO_BASE = process.env.ALGORITHM_ORIGIN || 'http://127.0.0.1:8001'
const BACKEND_BASE = process.env.BACKEND_ORIGIN || 'http://127.0.0.1:8080'
const CAMERA = process.env.CAMERA_NAME || 'Integrated Camera'
const WIDTH = Number(process.env.DEMO_WIDTH || 640)
const FPS = Number(process.env.DEMO_FPS || 12)
const SLICE_SEC = Number(process.env.DEMO_SLICE_SEC || 3)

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

/**
 * 定位 ffmpeg：FFMPEG_BIN → PATH → 常见安装位置 → Python 环境自带的 imageio-ffmpeg。
 * 演示机常常只装了 Python 版 ffmpeg（pip install imageio-ffmpeg），PATH 里并没有，
 * 这里自动兜住，避免页面只报一句「无法启动 ffmpeg」。
 */
function resolveFfmpeg() {
  const explicit = (process.env.FFMPEG_BIN || '').trim()
  if (explicit) return explicit
  const candidates = []
  const home = homedir()
  if (process.platform === 'win32') {
    const localApp = process.env.LOCALAPPDATA
    candidates.push('C:\\ffmpeg\\bin\\ffmpeg.exe', 'C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe')
    if (localApp) candidates.push(join(localApp, 'Microsoft', 'WinGet', 'Links', 'ffmpeg.exe'))
    // conda / venv 环境自带的 imageio-ffmpeg 二进制
    const envRoots = [
      join(home, 'miniconda3'),
      join(home, 'anaconda3'),
      join(home, 'AppData', 'Local', 'miniconda3'),
      join(home, 'AppData', 'Local', 'anaconda3'),
    ]
    for (const envName of ['CONDA_PREFIX', 'VIRTUAL_ENV']) {
      const base = process.env[envName]
      if (base) envRoots.unshift(base)
    }
    for (const root of envRoots) {
      candidates.push(join(root, 'lib', 'site-packages', 'imageio_ffmpeg', 'binaries', 'ffmpeg-win64-v4.2.2.exe'))
      const envsDir = join(root, 'envs')
      if (!existsSync(envsDir)) continue
      try {
        for (const envName of readdirSync(envsDir)) {
          const binDir = join(envsDir, envName, 'lib', 'site-packages', 'imageio_ffmpeg', 'binaries')
          if (!existsSync(binDir)) continue
          for (const f of readdirSync(binDir)) {
            if (f.toLowerCase().endsWith('.exe') && f.toLowerCase().includes('ffmpeg')) candidates.push(join(binDir, f))
          }
        }
      } catch {
        /* 目录不可读就跳过 */
      }
    }
  } else {
    candidates.push('/usr/bin/ffmpeg', '/usr/local/bin/ffmpeg', '/opt/homebrew/bin/ffmpeg')
  }
  for (const c of candidates) {
    if (existsSync(c)) return c
  }
  return 'ffmpeg' // 交给 PATH
}
const FFMPEG = resolveFfmpeg()
const FFMPEG_FOUND = FFMPEG.includes('/') || FFMPEG.includes('\\') ? existsSync(FFMPEG) : true

const ROOT = join(tmpdir(), 'zhaoxi-algo-demo')
const SEG_DIR = join(ROOT, 'seg')
const CLIP_DIR = join(ROOT, 'clips')
for (const d of [ROOT, SEG_DIR, CLIP_DIR]) mkdirSync(d, { recursive: true })

const state = {
  running: false,
  sessionId: '',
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

// ==================== 工具 ====================
function json(res, code, payload) {
  const body = JSON.stringify({ code, message: payload?.message || (code === 200 ? '操作成功' : '操作失败'), data: payload?.data ?? null })
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(body)
}

function broadcast(obj) {
  const line = `data: ${JSON.stringify(obj)}\n\n`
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
function startCapture() {
  const segPattern = join(SEG_DIR, 'seg_%05d.mp4')
  const args = [
    '-hide_banner', '-loglevel', 'error', '-y',
    '-f', 'dshow', '-rtbufsize', '32M', '-i', `video=${CAMERA}`,
    '-filter_complex', `[0:v]scale=${WIDTH}:-2,fps=${FPS},split=2[a][b]`,
    '-map', '[a]', '-c:v', 'mjpeg', '-q:v', '5', '-f', 'mjpeg', 'pipe:1',
    '-map', '[b]', '-c:v', 'libx264', '-preset', 'veryfast', '-tune', 'zerolatency',
    '-g', String(FPS * SLICE_SEC), '-pix_fmt', 'yuv420p',
    '-f', 'segment', '-segment_time', String(SLICE_SEC), '-reset_timestamps', '1',
    '-strftime', '0', segPattern,
  ]
  ffmpegProc = spawn(FFMPEG, args, { windowsHide: true })
  let errBuf = ''
  ffmpegProc.stderr.on('data', (d) => {
    errBuf = (errBuf + d.toString()).slice(-2000)
  })
  ffmpegProc.stdout.on('data', (chunk) => pushFrames(chunk))
  ffmpegProc.on('close', (code) => {
    const wasRunning = state.running
    state.running = false
    state.error = code === 0 || !wasRunning ? state.error : `ffmpeg 退出(${code})：${lastLine(errBuf)}`
    if (wasRunning) broadcast({ type: 'status', ...publicState() })
  })
  ffmpegProc.on('error', (e) => {
    state.running = false
    state.error = `无法启动 ffmpeg：${e.message}`
    broadcast({ type: 'status', ...publicState() })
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
function playClip(name) {
  if (playerProc) {
    pendingClip = name
    return
  }
  const full = join(CLIP_DIR, basename(name))
  if (!existsSync(full)) return
  playerProc = spawn(FFMPEG, [
    '-hide_banner', '-loglevel', 'error', '-re', '-i', full,
    '-an', '-f', 'mjpeg', '-q:v', '5', 'pipe:1',
  ], { windowsHide: true })
  playerProc.stdout.on('data', (chunk) => pushAnnotated(chunk))
  playerProc.on('close', () => {
    playerProc = null
    const next = pendingClip
    pendingClip = null
    if (next) playClip(next)
  })
  playerProc.on('error', () => {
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

function stopPlayback() {
  pendingClip = null
  annotBuf = Buffer.alloc(0)
  latestAnnotated = null
  annotatedReady = false
  if (playerProc) {
    try {
      playerProc.kill()
    } catch {
      /* ignore */
    }
    playerProc = null
  }
}

let frameBuf = Buffer.alloc(0)

function stopCapture() {
  stopPlayback()
  if (segTimer) {
    clearInterval(segTimer)
    segTimer = null
  }
  if (ffmpegProc) {
    try {
      ffmpegProc.kill()
    } catch {
      /* ignore */
    }
    ffmpegProc = null
  }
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
}

// ==================== 切片 → 算法 ====================
function scanSegments() {
  if (!state.running || state.processing) return
  let names = []
  try {
    names = readdirSync(SEG_DIR).filter((n) => n.endsWith('.mp4')).sort()
  } catch {
    return
  }
  // 只处理「已经写完」的切片：最后一段仍在写，跳过
  const ready = names.slice(0, -1)
  for (const name of ready) {
    const full = join(SEG_DIR, name)
    let mtime = 0
    try {
      mtime = statSync(full).mtimeMs
    } catch {
      continue
    }
    if (Date.now() - mtime < 400) continue
    processSlice(full).catch(() => {})
    return
  }
}

async function processSlice(file) {
  if (state.processing) {
    try {
      unlinkSync(file)
    } catch {
      /* ignore */
    }
    state.dropped++
    return
  }
  state.processing = true
  const t0 = Date.now()
  try {
    const buf = readFileSync(file)
    const fd = new FormData()
    fd.append('file', new Blob([buf], { type: 'video/mp4' }), basename(file))
    fd.append('with_output', 'true')
    const res = await fetch(`${ALGO_BASE}/api/fall-detection/detect`, {
      method: 'POST',
      body: fd,
      headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
      signal: AbortSignal.timeout(60000),
    })
    const body = await res.json()
    if (!res.ok || body.code !== 200) throw new Error(body?.message || `算法返回 ${res.status}`)
    const data = body.data || {}
    const summary = data.summary || {}
    state.slices++
    state.persons = summary.persons_tracked ?? 0
    state.falls = summary.total_falls ?? 0
    state.totalFalls += state.falls
    state.latencyMs = Date.now() - t0 + SLICE_SEC * 1000
    state.error = ''
    const events = Array.isArray(data.events) ? data.events : []
    for (const e of events) {
      const key = `${e.timestamp_start}-${e.track_id}-${e.type}`
      if (!state.events.some((x) => x.key === key)) {
        state.events.unshift({ key, type: e.type, confidence: e.confidence, ts: Date.now(), at: e.timestamp_start })
      }
    }
    state.events = state.events.slice(0, 20)
    if (data.output_url) {
      const prev = state.clip
      state.clip = await fetchClip(data.output_url)
      // 只回放新出现的标注片段，取回失败时沿用旧片段不重复播放
      if (state.clip && state.clip !== prev) playClip(state.clip)
    }
    state.samples.push({ ts: Date.now(), persons: state.persons, falls: state.falls })
    state.samples = state.samples.slice(-120)
    broadcast({
      type: 'stats',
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
    state.failed++
    state.error = `切片检测失败：${e.message}`
    broadcast({ type: 'error', message: state.error })
  } finally {
    try {
      unlinkSync(file)
    } catch {
      /* ignore */
    }
    state.processing = false
  }
}

async function fetchClip(outputUrl) {
  try {
    const name = `clip_${Date.now()}.mp4`
    const r = await fetch(`${ALGO_BASE}${outputUrl}`, {
      headers: API_KEY ? { 'X-API-Key': API_KEY } : {},
      signal: AbortSignal.timeout(15000),
    })
    if (!r.ok) return state.clip
    const buf = Buffer.from(await r.arrayBuffer())
    // 只保留最近 5 段，避免占满磁盘
    const olds = readdirSync(CLIP_DIR).filter((n) => n.endsWith('.mp4')).sort()
    for (const old of olds.slice(0, -4)) {
      try {
        rmSync(join(CLIP_DIR, old))
      } catch {
        /* ignore */
      }
    }
    writeFileSync(join(CLIP_DIR, name), buf)
    return name
  } catch {
    return state.clip
  }
}

// ==================== 会话 ====================
function publicState() {
  return {
    running: state.running,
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
  }
}

function startSession() {
  if (state.running) return publicState()
  if (!FFMPEG_FOUND) {
    throw new Error('未找到 ffmpeg，请安装 ffmpeg 或执行 pip install imageio-ffmpeg，或设置 FFMPEG_BIN 指向 ffmpeg.exe')
  }
  state.running = true
  state.sessionId = `demo-${Date.now()}`
  state.startedAt = Date.now()
  state.slices = 0
  state.dropped = 0
  state.failed = 0
  state.falls = 0
  state.totalFalls = 0
  state.persons = 0
  state.latencyMs = 0
  state.events = []
  state.samples = []
  state.error = ''
  // 清掉上一次的残留切片
  for (const n of readdirSync(SEG_DIR)) {
    try {
      unlinkSync(join(SEG_DIR, n))
    } catch {
      /* ignore */
    }
  }
  startCapture()
  segTimer = setInterval(scanSegments, 700)
  broadcast({ type: 'status', ...publicState() })
  return publicState()
}

function stopSession() {
  if (!state.running) return publicState()
  state.running = false
  stopCapture()
  broadcast({ type: 'status', ...publicState() })
  return publicState()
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
      return json(res, 200, { data: startSession() })
    } catch (e) {
      return json(res, 500, { message: `启动失败：${e.message}` })
    }
  }

  if (req.method === 'POST' && path === '/session/stop') return json(res, 200, { data: stopSession() })

  if (req.method === 'GET' && path.startsWith('/clip/')) {
    const name = basename(decodeURIComponent(path.slice('/clip/'.length)))
    const full = join(CLIP_DIR, name)
    if (!existsSync(full)) return json(res, 404, { message: '切片不存在' })
    res.writeHead(200, { 'Content-Type': 'video/mp4', 'Cache-Control': 'no-store' })
    createReadStream(full).pipe(res)
    return
  }

  json(res, 404, { message: '接口不存在' })
})

server.listen(PORT, HOST, () => {
  console.log(`[algo-demo] relay listening on http://${HOST}:${PORT}  camera="${CAMERA}" ${WIDTH}px@${FPS}fps/${SLICE_SEC}s`)
  console.log(`[algo-demo] algorithm=${ALGO_BASE} backend=${BACKEND_BASE} apiKey=${API_KEY ? 'on' : 'off'}`)
  console.log(`[algo-demo] ffmpeg=${FFMPEG}${FFMPEG_FOUND ? '' : '  （未找到，请设置 FFMPEG_BIN 或安装 ffmpeg）'}`)
})

process.on('SIGINT', () => {
  stopSession()
  server.close(() => process.exit(0))
})
