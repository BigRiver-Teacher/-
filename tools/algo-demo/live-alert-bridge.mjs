import { createHash } from 'node:crypto'

const digest = token => createHash('sha256').update(token).digest('hex')
const integer = x => Number.isSafeInteger(x) && x >= 0
const sessionPattern = /^[A-Za-z0-9-]{1,40}$/
const episodePattern = /^[A-Za-z0-9_-]{1,64}$/
const detected = state => [
  ...(Array.isArray(state.events) ? state.events.filter(e => e?.type === 'fall').map(e => ({ e, suspected:false })) : []),
  ...(Array.isArray(state.suspected_events) ? state.suspected_events.filter(e => e?.type === 'suspected_fall').map(e => ({ e, suspected:true })) : []),
]
const eventKey = (e, suspected) => (suspected ? 'suspected:' : '') + e.epoch + ':' + e.event_id
const parseId = value => {
  const id = String(value ?? '')
  return /^[1-9][0-9]{0,18}$/.test(id) ? id : null
}
const error = (code, message) => Object.assign(new Error(message), { code })
async function jsonBody(req) {
  let bytes = 0
  const chunks = []
  for await (const chunk of req) {
    bytes += chunk.length
    if (bytes > 70000) throw error(413, '请求内容过大')
    chunks.push(chunk)
  }
  try { return JSON.parse(Buffer.concat(chunks).toString() || '{}') }
  catch { throw error(400, '请求格式不正确') }
}
async function call(url, opts = {}) {
  const response = await fetch(url, { ...opts, signal: AbortSignal.timeout(10000) })
  const b = await response.json()
  if (!response.ok || b.code !== 200) {
    throw error(response.ok ? (Number.isInteger(b.code) && b.code >= 400 && b.code <= 599 ? b.code : 502) : response.status,
      b.message || '上游服务请求失败')
  }
  return b.data
}

/** Server-only bridge from trusted algorithm session snapshots to existing scoped AlertFlow API.
 * Clients choose the resident before starting; they never supply detection event fields.
 * Backend keeps the durable unique (detection_task_id,event_id) constraint for reconnect/retry.
 */
export function createLiveAlertBridge({ algorithmOrigin, apiKey, backendOrigin }) {
  const bindings = new Map()
  const algo = (suffix, options = {}) => call(algorithmOrigin + '/api/fall-detection/stream/sessions' + suffix,
    { ...options, headers: { 'Content-Type': 'application/json', ...(apiKey ? { 'X-API-Key': apiKey } : {}) } })
  const core = (path, token, options = {}) => call(backendOrigin + path,
    { ...options, headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token } })
  const prune = () => {
    for (const [session, b] of bindings) if (Date.now() > b.expires) bindings.delete(session)
  }
  const sweep = setInterval(prune, 60000)
  sweep.unref()
  async function start(payload, token) {
    prune()
    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw error(400, '请求格式不正确')
    const index = payload.camera_index
    if (!integer(index) || index > 20) throw error(400, '请选择有效摄像头索引')
    const selected = payload.elder_id
    let elder = null
    if (selected !== '' && selected != null) {
      const id = parseId(selected)
      if (!id) throw error(400, '请选择有效老人')
      // Real backend performs authenticated elder data-scope check.
      elder = await core('/api/elder/' + id, token)
      if (!elder || String(elder.id) !== id || !elder.name) throw error(403, '无法访问所选老人档案')
    }
    const data = await algo('', { method: 'POST', body: JSON.stringify({ camera_index: index }) })
    const session = data?.session_id
    if (!sessionPattern.test(session || '')) throw error(502, '算法未返回有效会话')
    const b = { owner: digest(token), elder, created: Date.now(), expires: Date.now() + 6 * 3600000,
      delivered: new Map(), episodes: new Map(), pending: null }
    bindings.set(session, b)
    console.info('[live-alert] session started; business binding=' + Boolean(elder))
    // No more than 32 recent session records; camera service itself allows one active session.
    if (bindings.size > 32) bindings.delete(bindings.keys().next().value)
    return { ...data, business_alerts_enabled: Boolean(elder), business_elder_name: elder?.name || null }
  }
  function getBinding(session, token) {
    prune()
    const b = bindings.get(session)
    if (!b || b.owner !== digest(token)) throw error(403, '当前会话未绑定到您的登录，请重新开始演示')
    return b
  }
  async function sync(session, token, trustedState) {
    const b = getBinding(session, token)
    if (b.finalReceipt) return b.finalReceipt
    if (!b.elder) return { enabled: false, delivered: [], errors: [] }
    if (b.pending) return b.pending
    b.pending = (async () => {
      const state = trustedState || await algo('/' + session)
      if (state?.session_id !== session || !Array.isArray(state.events)) throw error(502, '算法会话状态不匹配')
      const errors = []
      // Confirmations are processed first when both stages are already present.
      // A previously delivered suspected episode retains its alert ID when confirmed.
      for (const { e, suspected } of detected(state)) {
        const stageFrame = suspected ? e.warning_frame : e.confirmed_frame
        const episode = typeof e.episode_id === 'string' && episodePattern.test(e.episode_id) ? e.episode_id : null
        const confidenceValid = e.confidence != null && Number.isFinite(e.confidence) && e.confidence >= 0 && e.confidence <= 1
        // The trusted algorithm snapshot is the only source; bare WARNING labels never enter this list.
        if (!integer(e.epoch) || !integer(e.event_id) || !integer(e.start_frame) ||
          !integer(stageFrame) || stageFrame < e.start_frame ||
          (suspected && !episode) || (!suspected && !confidenceValid) ||
          (suspected && e.confidence != null && !confidenceValid) ||
          (e.episode_id != null && !episode) ||
          !integer(e.ts) || e.ts < b.created - 30000) {
          const rejected = eventKey(e, suspected)
          b.rejected ||= new Set()
          if (!b.rejected.has(rejected)) {
            b.rejected.add(rejected)
            console.warn('[live-alert] trusted event rejected: invalid or stale snapshot fields')
          }
          continue
        }
        const key = eventKey(e, suspected)
        if (b.delivered.has(key)) continue
        // Stable DB identity is identical for a suspected and confirmed phase of the
        // same episode, across retries. Legacy confirmed events retain prior identity.
        const group = episode ? e.epoch + ':' + episode : null
        if (group && b.episodes.has(group)) {
          b.delivered.set(key, { key, alertId: b.episodes.get(group), suspected })
          continue
        }
        try {
          const task = group ? 'live_' + session + '_' + digest(group).slice(0,16) : 'live_' + session + '_' + e.epoch
          const payload = {
            elderId: String(b.elder.id), elderName: b.elder.name, alertType: 'FALL', level: 'high',
            description: suspected ? '摄像头检测到疑似跌倒预警（待人工核验），请尽快核实老人状况，尚未确认跌倒。'
              : '实时摄像头检测模型确认跌倒事件，请尽快人工核实老人状况。',
            location: b.elder.address || '', detectionTaskId: task,
            eventId: group ? 1 : e.event_id, confidence: confidenceValid ? e.confidence : null,
            detectionStage: suspected ? 'SUSPECTED' : 'CONFIRMED',
            modelVersion: suspected ? 'live-camera-suspected' : 'live-camera',
            startFrame: e.start_frame, endFrame: stageFrame,
          }
          const id = await core('/api/alert/create', token, { method: 'POST', body: JSON.stringify(payload) })
          if (!parseId(id)) throw error(502, '后台未返回有效告警编号')
          const alertId = String(id)
          if (group) b.episodes.set(group, alertId)
          b.delivered.set(key, { key, alertId, suspected })
          console.info('[live-alert] ' + (suspected ? 'suspected' : 'confirmed') + ' event synchronized')
        } catch (err) {
          console.warn('[live-alert] event synchronization failed; backend status=' + (err.code || 'unavailable'))
          errors.push({ key, message: '告警未同步，请检查业务后台及老人授权后重试' })
        }
      }
      const receipt = { enabled: true, elderName: b.elder.name, delivered: [...b.delivered.values()], errors }
      b.lastReceipt = receipt
      // A stopped session no longer needs the elder profile. Keep only brief
      // receipt metadata to answer the last browser retry; failed delivery may retry within the closed snapshot TTL.
      if (state.status === 'stopped') {
        b.expires = Date.now() + 60000
        if (!errors.length) {
          b.finalReceipt = receipt
          b.elder = null
        }
      }
      return receipt
    })().finally(() => { b.pending = null })
    return b.pending
  }
  const respond = (res, code, data, message = '') => {
    res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
    res.end(JSON.stringify({ code, data, message }))
  }
  return async function handle(req, res, path, token) {
    const syncMatch = /^\/stream\/sessions\/([A-Za-z0-9-]{1,40})\/business-alerts$/.exec(path)
    const starting = path === '/stream/sessions' && req.method === 'POST'
    const stopMatch = /^\/stream\/sessions\/([A-Za-z0-9-]{1,40})$/.exec(path)
    const stopping = stopMatch && req.method === 'DELETE' && bindings.has(stopMatch[1])
    const status = stopMatch && req.method === 'GET' && bindings.has(stopMatch[1])
    if (!starting && !syncMatch && !stopping && !status) return false
    try {
      if (!token) throw error(403, '请先登录')
      if (starting) respond(res, 200, await start(await jsonBody(req), token))
      else if (status) {
        const session = stopMatch[1]
        const b = getBinding(session, token)
        const data = await algo('/' + session)
        // The regular one-second browser status poll is sufficient to drive the
        // business bridge even if the SSE/UI missed the event or is rendering slowly.
        // Never block video telemetry on a business write.
        if (b.elder && data?.session_id === session && Array.isArray(data.events)
          && detected(data).some(({e,suspected}) => !b.delivered.has(eventKey(e,suspected)))) {
          if (!b.pending && (!b.lastAttempt || Date.now() - b.lastAttempt >= 1000)) {
            b.lastAttempt = Date.now()
            void sync(session, token, data).catch(() => {})
          }
        }
        respond(res, 200, { ...data, business_alerts_enabled: Boolean(b.elder || b.finalReceipt),
          business_elder_name: b.elder?.name || b.finalReceipt?.elderName || null,
          business_receipt: b.lastReceipt || null })
      }
      else if (stopping) {
        const session = stopMatch[1]
        const b = getBinding(session, token)
        const data = await algo('/' + session, { method: 'DELETE' })
        b.expires = Date.now() + 60000
        respond(res, 200, data)
        // DELETE returns the final trusted snapshot. If a prior write is in flight,
        // finish it, then process the final snapshot to avoid missing a last event.
        if (b.elder) void (b.pending || Promise.resolve()).catch(() => {})
          .then(() => sync(session, token, data)).catch(() => {})
      }
      else if (req.method === 'POST') {
        // Consume and reject attempted event payloads rather than trusting them.
        const payload = await jsonBody(req)
        if (!payload || typeof payload !== 'object' || Array.isArray(payload) || Object.keys(payload).length)
          throw error(400, '此接口只支持同步算法服务已确认事件')
        respond(res, 200, await sync(syncMatch[1], token))
      } else throw error(405, '请求方法不支持')
    } catch (err) {
      const code = Number.isInteger(err.code) && err.code >= 400 && err.code <= 599 ? err.code : 502
      respond(res, code, null, code === 502 ? '算法或业务后台不可用，请检查服务' : err.message)
    }
    return true
  }
}