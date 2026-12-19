#!/usr/bin/env node
/**
 * 静态博客的本地后台服务（零依赖，只监听 127.0.0.1）
 *
 * 职责：
 *   1. 把 blog/ 作为根目录做静态服务（/ 返回 index.html）。
 *   2. GET/PUT /api/content 读写 blog/data/content.json（写入前自动备份）。
 *   3. POST /api/publish 把整个 blog 目录发布到线上静态站点。
 *
 * 启动：node tools/blog-admin/server.mjs
 * 访问：http://127.0.0.1:8092/admin.html
 * 环境变量：PORT(8092) TRAE_DEPLOY(发布命令行路径)
 */
import { execFile } from 'node:child_process'
import { copyFileSync, createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { dirname, extname, join, resolve, sep } from 'node:path'
import { randomBytes } from 'node:crypto'

const HERE = import.meta.dirname || dirname(resolve(process.argv[1]))
const BLOG_DIR = resolve(HERE, '..', '..', 'blog')
const DATA_FILE = join(BLOG_DIR, 'data', 'content.json')
const PORT = Number(process.env.PORT || 8092)
const HOST = '127.0.0.1'

const DEPLOY_BIN =
  process.env.TRAE_DEPLOY ||
  'C:\\Users\\27197\\.trae-cn\\plugins\\trae-remote-official\\deployment\\0.0.43\\skills\\deployment\\bin\\win32-x64\\trae-deploy.exe'
const SITE_ID = '37poz2nnjdg04hd0ti0'
const SITE_URL = `https://${SITE_ID}.traesite.cn`
// 发布可能耗时数十秒，给足超时，不要中途打断
const DEPLOY_TIMEOUT_MS = 10 * 60 * 1000
const MAX_BODY = 10 * 1024 * 1024

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.txt': 'text/plain; charset=utf-8'
}

function sendJson(res, code, data) {
  const body = JSON.stringify(data)
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(body)
}

function sendText(res, code, text) {
  res.writeHead(code, { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(text)
}

/** 读取请求体，超过上限直接拒绝 */
function readBody(req) {
  return new Promise((ok, fail) => {
    const chunks = []
    let size = 0
    req.on('data', (chunk) => {
      size += chunk.length
      if (size > MAX_BODY) {
        fail(new Error('请求体过大'))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => ok(Buffer.concat(chunks).toString('utf-8')))
    req.on('error', fail)
  })
}

function parseBody(text) {
  if (!text.trim()) return {}
  try {
    return JSON.parse(text)
  } catch {
    throw Object.assign(new Error('请求体不是合法的 JSON'), { code: 400 })
  }
}

function serveStatic(req, res, pathname) {
  let rel = pathname
  try {
    rel = decodeURIComponent(pathname)
  } catch {
    return sendText(res, 400, '路径格式错误')
  }
  if (rel.endsWith('/')) rel += 'index.html'
  const target = resolve(join(BLOG_DIR, rel))
  // 防目录穿越：必须落在 blog 目录内
  if (target !== BLOG_DIR && !target.startsWith(BLOG_DIR + sep)) return sendText(res, 403, '禁止访问')
  let stat
  try {
    stat = statSync(target)
  } catch {
    return sendText(res, 404, '页面不存在')
  }
  if (!stat.isFile()) return sendText(res, 404, '页面不存在')
  res.writeHead(200, {
    'Content-Type': MIME[extname(target).toLowerCase()] || 'application/octet-stream',
    'Content-Length': stat.size,
    'Cache-Control': 'no-store'
  })
  if (req.method === 'HEAD') return res.end()
  createReadStream(target).pipe(res)
}

/** 备份文件名：.backup-YYYYMMDDHHmmss.json */
function backupName(date = new Date()) {
  const p = (n) => String(n).padStart(2, '0')
  return `.backup-${date.getFullYear()}${p(date.getMonth() + 1)}${p(date.getDate())}${p(date.getHours())}${p(date.getMinutes())}${p(date.getSeconds())}.json`
}

/** 只放行后台需要的结构，避免把脏数据写坏 content.json */
function validate(data) {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return '内容必须是 JSON 对象'
  if (!data.profile || typeof data.profile !== 'object' || Array.isArray(data.profile)) return 'profile 必须是对象'
  if (!Array.isArray(data.orbs)) return 'orbs 必须是数组'
  if (!Array.isArray(data.posts)) return 'posts 必须是数组'
  return ''
}

/** 先备份，再写临时文件并 rename，避免中途失败留下半个文件 */
function saveContent(data) {
  copyFileSync(DATA_FILE, join(BLOG_DIR, 'data', backupName()))
  const tmp = join(BLOG_DIR, 'data', `.content-${randomBytes(4).toString('hex')}.tmp`)
  writeFileSync(tmp, JSON.stringify(data, null, 2) + '\n', 'utf-8')
  renameSync(tmp, DATA_FILE)
}

/** 递归复制目录，filter 返回 false 的条目跳过 */
function copyDir(src, dest, filter) {
  mkdirSync(dest, { recursive: true })
  for (const entry of readdirSync(src, { withFileTypes: true })) {
    if (filter && !filter(entry.name)) continue
    const from = join(src, entry.name)
    const to = join(dest, entry.name)
    if (entry.isDirectory()) copyDir(from, to, filter)
    else if (entry.isFile()) copyFileSync(from, to)
  }
}

function run(exe, args) {
  return new Promise((ok) => {
    execFile(exe, args, { windowsHide: true, timeout: DEPLOY_TIMEOUT_MS, maxBuffer: 32 * 1024 * 1024, encoding: 'utf-8' },
      (err, stdout, stderr) => ok({ err, stdout: stdout || '', stderr: stderr || '' }))
  })
}

/** 配平花括号，取出命令行输出里的 JSON 片段 */
function matchBrace(text, start) {
  let depth = 0
  let inString = false
  for (let i = start; i < text.length; i++) {
    const ch = text[i]
    if (inString) {
      if (ch === '\\') i++
      else if (ch === '"') inString = false
      continue
    }
    if (ch === '"') inString = true
    else if (ch === '{') depth++
    else if (ch === '}' && --depth === 0) return i
  }
  return -1
}

/** 发布命令行可能夹带日志，逐层尝试解析出 JSON */
function parseJsonFromOutput(text) {
  const raw = String(text || '')
  try {
    return JSON.parse(raw.trim())
  } catch {}
  const lines = raw.split(/\r?\n/).map((line) => line.trim()).filter(Boolean)
  for (let i = lines.length - 1; i >= 0; i--) {
    try {
      return JSON.parse(lines[i])
    } catch {}
  }
  for (let i = raw.indexOf('{'); i !== -1; i = raw.indexOf('{', i + 1)) {
    const end = matchBrace(raw, i)
    if (end === -1) continue
    try {
      return JSON.parse(raw.slice(i, end + 1))
    } catch {}
  }
  return null
}

/** 在嵌套 JSON 里找第一个匹配的字符串/数字字段 */
function pickDeep(json, keys) {
  const queue = [json]
  const seen = new Set()
  while (queue.length) {
    const node = queue.shift()
    if (!node || typeof node !== 'object' || seen.has(node)) continue
    seen.add(node)
    for (const key of keys) {
      const value = node[key]
      if (typeof value === 'string' && value) return value
      if (typeof value === 'number') return String(value)
    }
    for (const value of Object.values(node)) {
      if (value && typeof value === 'object') queue.push(value)
    }
  }
  return ''
}

function tail({ stdout, stderr }) {
  const text = `${stdout}\n${stderr}`.trim()
  return (text.slice(-400) || '无输出')
}

/** 发布整站：临时目录 public/ 打包 → 创建部署 → 等待结果 → 清理 */
async function publish(body) {
  const title = (typeof body.title === 'string' && body.title.trim()) || '后台更新内容'
  const description = (typeof body.description === 'string' && body.description.trim()) || '通过后台更新站点内容'
  const workDir = join(tmpdir(), `blog-publish-${randomBytes(6).toString('hex')}`)
  const out = { ok: false, deployment_id: '', status: '', url: SITE_URL, message: '' }
  try {
    copyDir(BLOG_DIR, join(workDir, 'public'), (name) => !name.startsWith('.backup-'))
    writeFileSync(join(workDir, 'exec.json'), '{}', 'utf-8')

    const created = await run(DEPLOY_BIN, [
      'deployments', 'create',
      '--site-id', SITE_ID,
      '--title', title,
      '--description', description,
      '--type', 'static-web',
      '--source-dir', workDir,
      '--execution-config', join(workDir, 'exec.json'),
      '--app-tags', '101,289'
    ])
    const createdJson = parseJsonFromOutput(created.stdout) || parseJsonFromOutput(created.stderr)
    out.deployment_id = pickDeep(createdJson, ['deployment_id', 'deploymentId'])
    if (!out.deployment_id) {
      out.message = `创建部署失败：${created.err ? created.err.message : '未返回 deployment_id'}｜${tail(created)}`
      return out
    }
    out.status = pickDeep(createdJson, ['status', 'state']) || ''

    const waited = await run(DEPLOY_BIN, ['deployments', 'wait', '--deployment-id', out.deployment_id])
    const waitedJson = parseJsonFromOutput(waited.stdout) || parseJsonFromOutput(waited.stderr)
    out.status = pickDeep(waitedJson, ['status', 'state', 'deployment_status', 'deploymentStatus']) || out.status

    const failed = Boolean(waited.err) || /fail|error|cancel/i.test(out.status)
    out.ok = !failed
    out.message = out.ok
      ? `发布成功（状态：${out.status === '9' ? '成功' : out.status || '完成'}）`
      : `发布未成功：${waited.err ? waited.err.message : '状态 ' + (out.status || '未知')}｜${tail(waited)}`
    return out
  } catch (error) {
    out.message = `发布异常：${error && error.message ? error.message : error}`
    return out
  } finally {
    // 不论成败都清理临时目录
    try {
      rmSync(workDir, { recursive: true, force: true })
    } catch {}
  }
}

const server = createServer(async (req, res) => {
  const { pathname } = new URL(req.url, `http://${HOST}`)
  try {
    if (pathname === '/api/content') {
      if (req.method === 'GET') {
        if (!existsSync(DATA_FILE)) return sendJson(res, 404, { ok: false, message: 'content.json 不存在' })
        return sendJson(res, 200, JSON.parse(readFileSync(DATA_FILE, 'utf-8')))
      }
      if (req.method === 'PUT') {
        const data = parseBody(await readBody(req))
        const problem = validate(data)
        if (problem) return sendJson(res, 400, { ok: false, message: problem })
        saveContent(data)
        return sendJson(res, 200, { ok: true })
      }
      return sendJson(res, 405, { ok: false, message: '只支持 GET / PUT' })
    }

    if (pathname === '/api/publish') {
      if (req.method !== 'POST') return sendJson(res, 405, { ok: false, message: '只支持 POST' })
      const body = parseBody(await readBody(req))
      return sendJson(res, 200, await publish(body || {}))
    }

    if (pathname.startsWith('/api/')) return sendJson(res, 404, { ok: false, message: '接口不存在' })
    if (req.method !== 'GET' && req.method !== 'HEAD') return sendText(res, 405, '不支持的请求方法')
    serveStatic(req, res, pathname)
  } catch (error) {
    sendJson(res, error.code === 400 ? 400 : 500, {
      ok: false,
      message: error && error.message ? error.message : '服务器内部错误'
    })
  }
})

server.listen(PORT, HOST, () => {
  console.log(`博客后台已启动：http://${HOST}:${PORT}/admin.html`)
  console.log(`博客前台预览：http://${HOST}:${PORT}/`)
})
