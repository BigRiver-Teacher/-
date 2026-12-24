<template>
  <div class="algo-demo">
    <div class="head">
      <div class="title">
        <h2>算法测试</h2>
        <span class="sub">本地摄像头 · 连续姿态与跌倒检测</span>
      </div>
      <div class="actions">
        <el-select v-model="selectedElderId" clearable filterable remote :remote-method="loadElders"
          :loading="eldersLoading" :disabled="running || starting || stopping || sessionStatus === 'stopping'"
          placeholder="先选择演示老人（联动告警）" aria-label="演示老人" style="width: 240px">
          <el-option v-for="elder in elderOptions" :key="elder.id" :label="elder.name + ' · #' + elder.id" :value="String(elder.id)" />
        </el-select>
        <el-input-number v-model="cameraIndex" :min="0" :max="20" :disabled="running || starting || stopping" aria-label="摄像头设备索引" />
        <el-tag :type="level.tag" effect="dark" size="large">{{ level.text }}</el-tag>
        <el-tag type="info" effect="plain" size="large">已运行 {{ durationText }}</el-tag>
        <el-button type="primary" :loading="starting" :disabled="running || stopping || sessionStatus === 'stopping'" @click="startSession">
          <el-icon><VideoPlay /></el-icon><span>开始演示</span>
        </el-button>
        <el-button type="danger" plain :loading="stopping" :disabled="!running && !starting && sessionStatus !== 'stopping'" @click="stopSession">
          <el-icon><VideoPause /></el-icon><span>结束演示</span>
        </el-button>
        <el-button :disabled="!diagnostics.length" @click="exportDiagnostics">导出性能记录</el-button>
      </div>
    </div>

    <div class="business-alert-note" role="status">
      <b>{{ businessEnabled ? '联动告警：' + businessElderName : '算法测试模式（未选老人时不派发业务告警）' }}</b>
      <span v-if="businessEnabled">已同步 {{ new Set(Object.values(deliveredAlerts)).size }} 条真实检测告警至业务系统</span>
      <span v-else>仅在演示已获授权的老人档案时选择老人，检测确认后自动通知主责陪护。</span>
      <span v-if="businessError" class="business-alert-error">{{ businessError }} <el-button size="small" @click="syncBusinessAlerts(true)">重试同步</el-button></span>
    </div>
    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" class="err" />
    <el-alert v-if="performanceWarning" :title="performanceWarning" type="warning" show-icon :closable="false" class="err" />

    <el-row :gutter="12">
      <el-col :span="16">
        <el-card shadow="never" class="video-card" :body-style="{ padding: '0' }">
          <div class="video-wrap">
            <video ref="videoRef" v-show="running" autoplay playsinline muted class="live" @pause="onVideoPause" @playing="videoPaused = false" />
            <div v-if="!running" class="placeholder">
              <el-icon :size="42"><VideoCamera /></el-icon>
              <p>点击「开始演示」后将独占本机摄像头</p>
              <p class="tip">选择本机摄像头索引；首次播放约缓冲 1.2 秒，检测窗口独立预热</p>
            </div>
            <div class="badge badge-left" :class="'lv-' + level.key">{{ level.text }}</div>
            <div class="badge badge-right">已跟踪目标 <b>{{ persons ?? '—' }}</b></div>
            <div class="badge badge-bottom">
              采集 {{ fps }}fps · 分析 {{ analysisFps }}fps · 呈现 {{ presentedFps }}fps ·
              视频延迟 {{ latencyMs === null ? '测量中' : `${(latencyMs / 1000).toFixed(2)}s` }} · {{ analysisLabel }}
            </div>
          </div>
        </el-card>

        <el-row :gutter="12" class="chips">
          <el-col :span="6"><div class="chip"><span>已分析帧</span><b>{{ analyzed }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>本次跌倒</span><b class="danger">{{ totalFalls }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>采样缺口</span><b>{{ dropped }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>呈现掉帧</span><b>{{ browserDropped }}</b></div></el-col>
        </el-row>
      </el-col>

      <el-col :span="8">
        <el-card shadow="never" class="side">
          <template #header><span>最近事件</span></template>
          <el-empty v-if="!displayEvents.length" description="暂无跌倒事件" :image-size="60" />
          <el-timeline v-else>
            <el-timeline-item v-for="e in displayEvents" :key="e.receiptKey" :timestamp="fmtTime(e.ts)" :type="e.suspected ? 'warning' : 'danger'">
              {{ e.suspected ? '疑似跌倒 · 待人工核验' : '模型确认跌倒 · 待人工核验' }}
              <span v-if="typeof e.confidence === 'number'"> · 模型分数 {{ Math.round(e.confidence * 100) }}%</span>
              <div v-if="businessEnabled" class="business-event-status">
                {{ deliveredAlerts[e.receiptKey] ? '业务告警 #' + deliveredAlerts[e.receiptKey] : '等待业务同步' }}
              </div>
            </el-timeline-item>
          </el-timeline>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" class="charts">
      <el-col :span="14">
        <el-card shadow="never">
          <template #header><span>已跟踪目标趋势</span><span class="hint">每秒取样，缺少分析结果时留空</span></template>
          <div ref="lineRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :span="10">
        <el-card shadow="never">
          <template #header><span>跌倒事件分布</span><span class="hint">按分钟聚合</span></template>
          <div ref="barRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, onMounted, ref } from 'vue'
import * as echarts from 'echarts'
import { ElMessageBox } from 'element-plus'
import { getElderList, type ElderVO } from '@/api/elder'

const BASE = '/api/algo-demo/stream/sessions'
const videoRef = ref<HTMLVideoElement | null>(null)
const cameraIndex = ref(Number(localStorage.getItem('fallCameraIndex') || 0))
const running = ref(false)
const starting = ref(false)
const stopping = ref(false)
const sessionId = ref('')
const sessionStatus = ref('stopped')
const errorMsg = ref('')
const persons = ref<number | null>(null)
const personsReady = ref<number | null>(null)
const totalFalls = ref(0)
const analyzed = ref(0)
const dropped = ref(0)
const browserDropped = ref(0)
const latencyMs = ref<number | null>(null)
const fps = ref(0)
const analysisFps = ref(0)
const presentedFps = ref(0)
const analysisState = ref('warming')
const overlayStale = ref(true)
const videoPaused = ref(false)
const diagnostics = ref<any[]>([])
const captureInputQuality = ref('')
const performanceWarning = computed(() => {
  if (!running.value) return ''
  if (captureInputQuality.value === 'black' || captureInputQuality.value === 'uniform')
    return '摄像头采集源正在返回黑帧或纯色帧。请结束演示，核对超级互联的摄像头已对本机应用提供画面，再重新选择设备。'
  if (Date.now() - startedAt.value < 10000) return ''
  if (analysisFps.value < (latestState?.effective_config?.analysis_fps || 12) * .85)
    return '分析性能不足，采样可能不连续；请降低分析分辨率或调整硬件后重新验证识别效果'
  if (fps.value < 25 || presentedFps.value > 0 && presentedFps.value < 25)
    return '当前画面帧率低于 25fps，请检查摄像头档位、浏览器负载和设备性能'
  return ''
})
const events = ref<any[]>([])
const suspectedEvents = ref<any[]>([])
const displayEvents = computed(() => [
  ...events.value.map(e => ({ ...e, suspected: false, receiptKey: e.epoch + ':' + e.event_id })),
  ...suspectedEvents.value.map(e => ({ ...e, suspected: true, receiptKey: 'suspected:' + e.epoch + ':' + e.event_id })),
].sort((a, b) => b.ts - a.ts))
const selectedElderId = ref('')
const elderOptions = ref<ElderVO[]>([])
const eldersLoading = ref(false)
const businessEnabled = ref(false)
const businessElderName = ref('')
const businessError = ref('')
const deliveredAlerts = ref<Record<string, string>>({})
let businessSyncSession = ''
let businessSyncPromise: Promise<void> | null = null
let lastBusinessSync = 0
let elderQuery = 0

async function loadElders(query = '') {
  const requestId = ++elderQuery
  eldersLoading.value = true
  try {
    const response = await getElderList({ name: query || undefined, page: 1, size: 50 })
    if (requestId === elderQuery) {
      const result = response.data.data.list || []
      const selected = elderOptions.value.find(elder => String(elder.id) === selectedElderId.value)
      elderOptions.value = selected && !result.some(elder => String(elder.id) === selectedElderId.value)
        ? [selected, ...result] : result
    }
  } catch { /* keep the previous valid list; algorithm-only mode remains available */ }
  finally { if (requestId === elderQuery) eldersLoading.value = false }
}

async function syncBusinessAlerts(force = false) {
  const id = sessionId.value
  if (!id || !businessEnabled.value) return
  if (!force && !displayEvents.value.some(e => !deliveredAlerts.value[e.receiptKey])) return
  if (businessSyncPromise && businessSyncSession === id) return businessSyncPromise
  if (!force && Date.now() - lastBusinessSync < 1000) return
  lastBusinessSync = Date.now()
  businessSyncSession = id
  const run = (async () => {
    try {
      const result = await api('/' + id + '/business-alerts', 'POST', {})
      if (sessionId.value !== id) return
      const next: Record<string, string> = {}
      for (const e of result.delivered || []) next[e.key] = e.alertId
      deliveredAlerts.value = next
      businessError.value = result.errors?.length ? '有检测告警尚未同步，系统将自动重试。' : ''
    } catch {
      if (sessionId.value === id) businessError.value = '业务告警同步失败，请检查后台并重试。'
    }
  })()
  businessSyncPromise = run
  try { await run }
  finally {
    if (businessSyncPromise === run) businessSyncPromise = null
  }
}
const samples = ref<{ ts: number; persons: number | null; falls: number }[]>([])
const startedAt = ref(0)
const now = ref(Date.now())
const lineRef = ref<HTMLElement | null>(null)
const barRef = ref<HTMLElement | null>(null)
let lineChart: echarts.ECharts | null = null
let barChart: echarts.ECharts | null = null
let peer: RTCPeerConnection | null = null
let es: EventSource | null = null
let generation = 0
let clockTimer = 0
let monitorTimer = 0
let frameCallback = 0
let lastSample = 0
let latestState: any = null
let mappedClockOffset = 0
let clockUncertainty = Infinity
let videoFrames: { at: number; rtp: number }[] = []
let frameTimes: number[] = []
let firstPresentedMs: number | null = null
let clickAt = 0
let connectionStats: any = {}

const token = () => localStorage.getItem('token') || ''
const fmtTime = (ts: number) => new Date(ts).toLocaleTimeString('zh-CN', { hour12: false })
const durationText = computed(() => {
  const seconds = startedAt.value ? Math.max(0, Math.floor((now.value - startedAt.value) / 1000)) : 0
  return `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`
})
const analysisLabel = computed(() => {
  if (overlayStale.value) return '分析结果暂缺'
  if (persons.value === 0) return '暂无稳定跟踪目标'
  const ready = personsReady.value
  const total = persons.value
  if (ready != null && total != null && ready < total)
    return ready ? `${ready} 个目标持续检测 · ${total - ready} 个预热` : '跟踪目标预热中'
  return analysisState.value === 'warming' ? '检测预热中' : '持续检测中'
})
const level = computed(() => {
  if (sessionStatus.value === 'stopping') return { key: 'idle', text: '正在释放设备', tag: 'info' as const }
  if (starting.value) return { key: 'idle', text: '正在启动摄像头与连接', tag: 'info' as const }
  if (videoPaused.value) return { key: 'idle', text: '视频已暂停，请重新开始', tag: 'warning' as const }
  if (events.value[0] && now.value - events.value[0].ts < 15000) return { key: 'fall', text: '检测到跌倒', tag: 'danger' as const }
  if (running.value && suspectedEvents.value[0] && now.value - suspectedEvents.value[0].ts < 15000) return { key: 'fall', text: '疑似跌倒待核验', tag: 'warning' as const }
  if (running.value && (overlayStale.value || persons.value === 0 || analysisState.value === 'warming')) return { key: 'idle', text: analysisLabel.value, tag: 'warning' as const }
  if (running.value) return { key: 'normal', text: '持续检测中', tag: 'success' as const }
  return { key: 'idle', text: '未开始', tag: 'info' as const }
})

async function api(path = '', method = 'GET', payload?: any, keepalive = false) {
  const res = await fetch(`${BASE}${path}`, {
    method, keepalive,
    headers: { Authorization: `Bearer ${token()}`, 'Content-Type': 'application/json' },
    body: payload === undefined ? undefined : JSON.stringify(payload),
  })
  const body = await res.json().catch(() => ({}))
  if (!res.ok || body.code !== 200) throw new Error(body.message || `请求失败(${res.status})`)
  return body.data
}

function applyState(data: any) {
  latestState = data
  captureInputQuality.value = data.capture_input_quality || ''
  sessionStatus.value = data.status
  fps.value = data.capture_fps || 0
  analysisFps.value = data.observed_analysis_fps || 0
  analyzed.value = data.analyzed_frames || 0
  dropped.value = data.skipped_samples || 0
  persons.value = data.overlay_stale ? null : data.persons ?? null
  personsReady.value = data.persons_ready ?? null
  totalFalls.value = data.total_falls || 0
  analysisState.value = data.analysis_state
  overlayStale.value = data.overlay_stale
  events.value = data.events || []
  suspectedEvents.value = data.suspected_events || []
  if (data.business_alerts_enabled !== undefined) {
    businessEnabled.value = data.business_alerts_enabled
    businessElderName.value = data.business_elder_name || ''
  }
  if (data.business_receipt) {
    const result = data.business_receipt
    const next: Record<string, string> = {}
    for (const e of result.delivered || []) next[e.key] = e.alertId
    deliveredAlerts.value = { ...deliveredAlerts.value, ...next }
    businessError.value = result.errors?.length ? '有检测告警尚未同步，系统将自动重试。' : ''
  }
  void syncBusinessAlerts()
  if (data.error) errorMsg.value = data.error
  if (Date.now() - lastSample >= 1000) {
    lastSample = Date.now()
    samples.value = [...samples.value, { ts: lastSample, persons: persons.value, falls: totalFalls.value }].slice(-60)
    renderCharts()
  }
  updateLatency()
  if (data.status === 'stopped' || data.status === 'stopping') {
    running.value = false
    closeMedia()
    if (data.status === 'stopped') es?.close()
  }
}

function updateLatency() {
  const state = latestState
  if (!state || state.rtp_origin == null || !Number.isFinite(clockUncertainty)) return
  const origin = state.rtp_origin
  const values: number[] = []
  for (const shown of videoFrames) {
    const pts = (shown.rtp - origin + 0x100000000) % 0x100000000
    const source = state.frame_mappings?.find((m: any) => Math.abs(m.rtp_pts - pts) <= 1)
    if (source) values.push(shown.at - (source.capture_monotonic_ns / 1e6 + mappedClockOffset))
  }
  if (values.length) latencyMs.value = Math.round(values[values.length - 1]!)
}

function observeVideo(owner: number) {
  const video = videoRef.value
  if (!video || !('requestVideoFrameCallback' in video)) return
  const callback = (_: number, meta: any) => {
    if (owner !== generation) return
    const at = performance.now()
    if (firstPresentedMs === null) firstPresentedMs = at - clickAt
    frameTimes.push(at)
    frameTimes = frameTimes.filter(t => at - t < 2000)
    if (frameTimes.length > 1) presentedFps.value = Math.round((frameTimes.length - 1) * 1000 / (at - frameTimes[0]!))
    if (meta.rtpTimestamp !== undefined) {
      videoFrames.push({ at: meta.presentationTime ?? at, rtp: meta.rtpTimestamp })
      videoFrames = videoFrames.slice(-120)
      updateLatency()
    }
    browserDropped.value = video.getVideoPlaybackQuality?.().droppedVideoFrames || 0
    frameCallback = video.requestVideoFrameCallback(callback)
  }
  frameCallback = video.requestVideoFrameCallback(callback)
}

function closeMedia() {
  if (frameCallback) videoRef.value?.cancelVideoFrameCallback(frameCallback)
  frameCallback = 0
  peer?.close()
  peer = null
  const video = videoRef.value
  if (video?.srcObject) {
    (video.srcObject as MediaStream).getTracks().forEach(track => track.stop())
    video.srcObject = null
  }
}

function connectSse(id: string, owner: number) {
  es?.close()
  es = new EventSource(`${BASE}/${id}/events?token=${encodeURIComponent(token())}`)
  es.onmessage = event => {
    if (owner !== generation) return
    try { applyState(JSON.parse(event.data)) } catch { /* SSE keepalive */ }
  }
  es.onerror = () => {
    if (owner === generation) errorMsg.value = '统计连接中断，正在重连；长时间中断会释放摄像头'
  }
}

async function waitIce(pc: RTCPeerConnection) {
  if (pc.iceGatheringState === 'complete') return
  await new Promise<void>((resolve, reject) => {
    const finish = (error?: Error) => {
      clearTimeout(timer)
      pc.removeEventListener('icegatheringstatechange', changed)
      pc.removeEventListener('connectionstatechange', disconnected)
      error ? reject(error) : resolve()
    }
    const changed = () => { if (pc.iceGatheringState === 'complete') finish() }
    const disconnected = () => { if (pc.connectionState === 'closed') finish(new Error('连接已取消')) }
    const timer = setTimeout(() => finish(new Error('本地网络协商超时，请重新开始')), 4000)
    pc.addEventListener('icegatheringstatechange', changed)
    pc.addEventListener('connectionstatechange', disconnected)
  })
}

async function startSession() {
  if (starting.value || running.value || stopping.value || sessionStatus.value === 'stopping') return
  if (!selectedElderId.value) {
    try {
      await ElMessageBox.confirm(
        '没有选择老人档案，本次仅进行算法视觉测试，不会向任何陪护人员发出业务告警。若要演示陪护接单，请返回选择对应老人。',
        '确认仅算法测试', { confirmButtonText: '仅测试', cancelButtonText: '返回选择老人', type: 'warning' },
      )
    } catch { return }
    if (starting.value || running.value || stopping.value || sessionStatus.value === 'stopping') return
  }
  const owner = ++generation
  starting.value = true
  startedAt.value = 0
  sessionId.value = ''
  businessEnabled.value = false
  businessElderName.value = ''
  businessError.value = ''
  deliveredAlerts.value = {}
  lastBusinessSync = 0
  errorMsg.value = ''
  captureInputQuality.value = ''
  events.value = []
  suspectedEvents.value = []
  samples.value = []
  frameTimes = []
  videoFrames = []
  latencyMs.value = null
  presentedFps.value = 0
  clockUncertainty = Infinity
  diagnostics.value = []
  firstPresentedMs = null
  clickAt = performance.now()
  videoPaused.value = false
  let created = ''
  try {
    const data = await api('', 'POST', { camera_index: cameraIndex.value, elder_id: selectedElderId.value || null })
    created = data.session_id
    if (owner !== generation) {
      const stopped = await api(`/${created}`, 'DELETE')
      sessionId.value = created
      sessionStatus.value = stopped.status
      return
    }
    sessionId.value = created
    applyState(data)
    localStorage.setItem('fallCameraIndex', String(cameraIndex.value))
    startedAt.value = Date.now()
    connectSse(created, owner)
    const pc = new RTCPeerConnection({ iceServers: [] })
    peer = pc
    const transceiver = pc.addTransceiver('video', { direction: 'recvonly' })
    const codecs = RTCRtpReceiver.getCapabilities('video')?.codecs
    if (codecs && transceiver.setCodecPreferences) {
      transceiver.setCodecPreferences([...codecs].sort((a, b) =>
        Number(a.mimeType.toLowerCase() !== 'video/h264') - Number(b.mimeType.toLowerCase() !== 'video/h264')))
    }
    pc.ontrack = event => {
      if (owner !== generation) return
      const video = videoRef.value!
      if (!video.srcObject) video.srcObject = new MediaStream([event.track])
      event.track.onended = () => {
        if (owner === generation) {
          errorMsg.value = '视频轨道已结束，请重新开始'
          stopSession().catch(() => {})
        }
      }
      running.value = true
      video.play().catch(() => { errorMsg.value = '浏览器暂停了播放，请重新开始' })
      observeVideo(owner)
    }
    pc.onconnectionstatechange = () => {
      if (owner !== generation) return
      if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') {
        errorMsg.value = '视频连接中断，正在释放摄像头，请重新开始'
        stopSession().catch(() => {})
      }
    }
    await pc.setLocalDescription(await pc.createOffer())
    await waitIce(pc)
    if (owner !== generation) return
    const answer = await api(`/${created}/offer`, 'POST', { sdp: pc.localDescription!.sdp, type: 'offer' })
    if (owner !== generation) return
    await pc.setRemoteDescription(answer)
  } catch (error: any) {
    if (created) await api(`/${created}`, 'DELETE').catch(() => {})
    if (owner === generation) {
      errorMsg.value = error.message || '摄像头启动失败'
      running.value = false
      closeMedia()
      es?.close()
    }
  } finally {
    if (owner === generation) starting.value = false
  }
}

async function stopSession() {
  if (stopping.value) return
  generation += 1
  starting.value = false
  stopping.value = true
  running.value = false
  sessionStatus.value = 'stopping'
  closeMedia()
  es?.close()
  es = null
  try {
    if (sessionId.value) applyState(await api(`/${sessionId.value}`, 'DELETE'))
    else sessionStatus.value = 'stopped'
    if (businessEnabled.value) void syncBusinessAlerts(true)
  } catch (error: any) {
    errorMsg.value = error.message || '停止请求失败，等待会话自动回收'
  } finally { stopping.value = false }
}

function onVideoPause() {
  if (running.value) videoPaused.value = true
}

async function pollState() {
  const id = sessionId.value
  if (!id || sessionStatus.value === 'stopped') return
  const owner = generation
  const sent = performance.now()
  try {
    const data = await api(`/${id}`)
    const received = performance.now()
    if (owner !== generation) return
    // NTP-style midpoint mapping of monotonic clocks. Retain best RTT and
    // record uncertainty; SSE arrival time alone is never a capture timestamp.
    const uncertainty = (received - sent) / 2
    if (uncertainty < clockUncertainty) {
      clockUncertainty = uncertainty
      mappedClockOffset = (sent + received) / 2 - data.server_monotonic_ns / 1e6
    }
    applyState(data)
    if (peer) {
      const stats = await peer.getStats()
      stats.forEach(report => {
        if (report.type === 'inbound-rtp' && report.kind === 'video') browserDropped.value = report.framesDropped || browserDropped.value
        if (report.type === 'inbound-rtp' && report.kind === 'video') connectionStats = {
          framesDecoded: report.framesDecoded, framesDropped: report.framesDropped,
          packetsLost: report.packetsLost, jitter: report.jitter,
          jitterBufferDelay: report.jitterBufferDelay, freezeCount: report.freezeCount,
        }
      })
    }
    diagnostics.value = [...diagnostics.value, {
      at_ms: performance.now() - clickAt, capture_fps: data.capture_fps,
      analysis_fps: data.observed_analysis_fps, output_fps: data.output_fps,
      presented_fps: presentedFps.value, latency_ms: latencyMs.value,
      clock_uncertainty_ms: clockUncertainty, buffer_bytes: data.buffer_bytes,
      buffer_frames: data.buffer_frames, result_count: data.result_count,
      skipped_samples: data.skipped_samples, continuity_epoch: data.continuity_epoch,
      inference_p95_ms: data.inference_p95_ms, max_output_gap_ms: data.max_output_gap_ms,
      last_frame_id: data.frame_mappings?.at(-1)?.frame_id,
      ...connectionStats,
    }].slice(-1800)
  } catch (error: any) { if (owner === generation) errorMsg.value = error.message }
}

function exportDiagnostics() {
  const delays = diagnostics.value.map(d => d.latency_ms).filter(v => v !== null && Number.isFinite(v)).sort((a, b) => a - b)
  const payload = {
    session_id: sessionId.value, first_presented_ms: firstPresentedMs,
    latency_p95_ms: delays.length ? delays[Math.ceil(delays.length * .95) - 1] : null,
    config: latestState?.effective_config,
    note: '采集到呈现延迟按源帧/RTP映射及单调时钟中点校准；精度受 clock_uncertainty_ms 影响。事件确认延迟单独统计。',
    events: events.value, samples: diagnostics.value,
  }
  const url = URL.createObjectURL(new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }))
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = `camera-performance-${sessionId.value}.json`
  anchor.click()
  URL.revokeObjectURL(url)
}

function renderCharts() {
  if (!lineChart || !barChart) return
  const points = samples.value.slice(-60)
  lineChart.setOption({
    animation: false,
    grid: { left: 40, right: 16, top: 20, bottom: 28 },
    xAxis: { type: 'category', data: points.map((p) => fmtTime(p.ts)), axisLabel: { fontSize: 10 } },
    yAxis: { type: 'value', minInterval: 1, axisLabel: { fontSize: 10 } },
    series: [
      {
        type: 'line',
        connectNulls: false,
        showSymbol: false,
        areaStyle: { opacity: 0.15 },
        lineStyle: { width: 2, color: '#409eff' },
        itemStyle: { color: '#409eff' },
        data: points.map((p) => p.persons),
      },
    ],
  })
  // 按分钟聚合跌倒事件
  const buckets = new Map<string, number>()
  for (const e of events.value) {
    const key = fmtTime(e.ts).slice(0, 5)
    buckets.set(key, (buckets.get(key) || 0) + 1)
  }
  const keys = [...buckets.keys()].slice(-10)
  barChart.setOption({
    animation: false,
    grid: { left: 36, right: 12, top: 20, bottom: 28 },
    xAxis: { type: 'category', data: keys, axisLabel: { fontSize: 10 } },
    yAxis: { type: 'value', minInterval: 1, axisLabel: { fontSize: 10 } },
    series: [{ type: 'bar', barWidth: 18, itemStyle: { color: '#f56c6c', borderRadius: [4, 4, 0, 0] }, data: keys.map((k) => buckets.get(k) || 0) }],
  })
}

function resizeCharts() {
  lineChart?.resize()
  barChart?.resize()
}

onMounted(() => {
  void loadElders()
  lineChart = echarts.init(lineRef.value!)
  barChart = echarts.init(barRef.value!)
  renderCharts()
  window.addEventListener('resize', resizeCharts)
  window.addEventListener('pagehide', leavePage)
  clockTimer = window.setInterval(() => { if (running.value || starting.value) now.value = Date.now() }, 1000)
  monitorTimer = window.setInterval(pollState, 1000)
})

function leavePage() {
  const id = sessionId.value
  if (id && sessionStatus.value !== 'stopped') api(`/${id}`, 'DELETE', undefined, true).catch(() => {})
}

onDeactivated(() => {
  if (running.value || starting.value) void stopSession()
})

onBeforeUnmount(() => {
  leavePage()
  generation += 1
  running.value = false
  closeMedia()
  es?.close()
  clearInterval(clockTimer)
  clearInterval(monitorTimer)
  window.removeEventListener('pagehide', leavePage)
  window.removeEventListener('resize', resizeCharts)
  lineChart?.dispose()
  barChart?.dispose()
})
</script>
<style scoped>
.algo-demo { padding: 8px 4px 24px; }
.head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.head h2 { margin: 0 8px 0 0; font-size: 20px; display: inline-block; }
.head .sub { color: #909399; font-size: 12px; }
.actions { display: flex; align-items: center; gap: 8px; }
.err { margin-bottom: 12px; }
.video-wrap { position: relative; width: 100%; aspect-ratio: 16 / 9; background: #101418; border-radius: 6px; overflow: hidden; }
.video-wrap .live { width: 100%; height: 100%; object-fit: contain; display: block; }
.placeholder { height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; color: #8a93a0; gap: 6px; }
.placeholder .tip { font-size: 12px; color: #6b7480; margin: 0; }
.badge { position: absolute; padding: 4px 10px; border-radius: 6px; font-size: 13px; color: #fff; background: rgba(0, 0, 0, 0.55); }
.badge-left { top: 12px; left: 12px; font-weight: 600; }
.badge-right { top: 12px; right: 12px; }
.badge-right b { font-size: 18px; margin-left: 4px; }
.badge-bottom { bottom: 10px; right: 12px; font-size: 12px; color: #dfe4ea; }
.lv-normal { background: rgba(16, 124, 65, 0.85); }
.lv-fall { background: rgba(196, 32, 32, 0.9); animation: blink 1s infinite; }
.lv-idle { background: rgba(96, 98, 102, 0.85); }
@keyframes blink { 50% { opacity: 0.55; } }
.chips { margin-top: 12px; }
.chip { background: #fff; border: 1px solid #ebeef5; border-radius: 6px; padding: 10px 12px; display: flex; align-items: center; justify-content: space-between; }
.chip span { color: #909399; font-size: 12px; }
.chip b { font-size: 20px; }
.chip b.danger { color: #f56c6c; }
.side { height: 100%; }
.side :deep(.el-card__body) { max-height: 430px; overflow-y: auto; }
.charts { margin-top: 12px; }
.chart { height: 220px; }
.hint { float: right; color: #a8abb2; font-size: 12px; }
  .business-alert-note { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 16px; padding: 10px 14px; margin: 12px 0; border: 1px solid #d9e5ef; background: #f2f7fb; border-radius: 6px; font-size: 13px; color: #27455f; }
  .business-alert-error { color: #9b341f; }
  .business-event-status { font-size: 12px; color: #506375; margin-top: 4px; }
</style>
