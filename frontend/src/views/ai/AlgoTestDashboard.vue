<template>
  <div class="algo-demo">
    <div class="head">
      <div class="title">
        <h2>算法测试</h2>
        <span class="sub">本地摄像头 · 实时姿态与跌倒检测（算法服务零改动，秒级准实时）</span>
      </div>
      <div class="actions">
        <el-tag :type="level.tag" effect="dark" size="large">{{ level.text }}</el-tag>
        <el-tag type="info" effect="plain" size="large">已运行 {{ durationText }}</el-tag>
        <el-button type="primary" :loading="starting" :disabled="running" @click="startSession">
          <el-icon><VideoPlay /></el-icon><span>开始演示</span>
        </el-button>
        <el-button type="danger" plain :loading="stopping" :disabled="!running" @click="stopSession">
          <el-icon><VideoPause /></el-icon><span>结束演示</span>
        </el-button>
      </div>
    </div>

    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" class="err" />

    <el-row :gutter="12">
      <el-col :span="16">
        <el-card shadow="never" class="video-card" :body-style="{ padding: '0' }">
          <div class="video-wrap">
            <img v-if="running && frameSrc" :src="frameSrc" class="live" alt="live" @error="onFrameError" />
            <div v-else class="placeholder">
              <el-icon :size="42"><VideoCamera /></el-icon>
              <p>点击「开始演示」后将独占本机摄像头</p>
              <p class="tip">画面实时预览，检测结果约 4~5 秒后出现在右侧与图表</p>
            </div>
            <div class="badge badge-left" :class="'lv-' + level.key">{{ level.text }}</div>
            <div class="badge badge-right">当前人数 <b>{{ persons }}</b></div>
            <div class="badge badge-bottom">
              端到端 {{ (latencyMs / 1000).toFixed(1) }}s · 采集 {{ fps }}fps · 切片 {{ sliceSec }}s ·
              {{ annotated ? '算法标注画面' : '原始画面（等待首个标注结果）' }}
            </div>
          </div>
        </el-card>

        <el-row :gutter="12" class="chips">
          <el-col :span="6"><div class="chip"><span>已处理切片</span><b>{{ slices }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>本次跌倒</span><b class="danger">{{ totalFalls }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>丢弃切片</span><b>{{ dropped }}</b></div></el-col>
          <el-col :span="6"><div class="chip"><span>检测失败</span><b>{{ failed }}</b></div></el-col>
        </el-row>
      </el-col>

      <el-col :span="8">
        <el-card shadow="never" class="side">
          <template #header><span>最近事件</span></template>
          <el-empty v-if="!events.length" description="暂无跌倒事件" :image-size="60" />
          <el-timeline v-else>
            <el-timeline-item v-for="e in events" :key="e.key" :timestamp="fmtTime(e.ts)" type="danger">
              {{ e.type === 'fall' ? '检测到跌倒' : e.type }} · 置信度 {{ Math.round((e.confidence || 0) * 100) }}%
            </el-timeline-item>
          </el-timeline>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" class="charts">
      <el-col :span="14">
        <el-card shadow="never">
          <template #header><span>人员数量趋势</span><span class="hint">每个切片采样一次，保留最近 60 个点</span></template>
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
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import * as echarts from 'echarts'

/**
 * 算法测试大屏：只做「展示 + 控制」。
 * 摄像头采集、切片、调用算法全部由 tools/algo-demo 中转服务完成，
 * 浏览器不碰 getUserMedia（Windows 摄像头独占，避免与 ffmpeg 抢设备）。
 */
const BASE = '/api/algo-demo'

const running = ref(false)
const starting = ref(false)
const stopping = ref(false)
const errorMsg = ref('')
const persons = ref(0)
const totalFalls = ref(0)
const slices = ref(0)
const dropped = ref(0)
const failed = ref(0)
const latencyMs = ref(0)
const fps = ref(12)
const sliceSec = ref(3)
const events = ref<any[]>([])
const samples = ref<{ ts: number; persons: number; falls: number }[]>([])
const annotated = ref(false)
const startedAt = ref(0)
const now = ref(Date.now())
const frameSrc = ref('')

let es: EventSource | null = null
let clockTimer: number | null = null
let chartTimer: number | null = null
let frameRetry = 0
const lineRef = ref<HTMLElement | null>(null)
const barRef = ref<HTMLElement | null>(null)
let lineChart: echarts.ECharts | null = null
let barChart: echarts.ECharts | null = null

const token = () => localStorage.getItem('token') || ''

const durationText = computed(() => {
  if (!startedAt.value) return '00:00'
  const s = Math.max(0, Math.floor((now.value - startedAt.value) / 1000))
  const m = String(Math.floor(s / 60)).padStart(2, '0')
  return `${m}:${String(s % 60).padStart(2, '0')}`
})

/** 状态徽标：15 秒内有跌倒事件 → 红；运行中 → 绿；未开始 → 灰 */
const level = computed(() => {
  const latest = events.value[0]
  if (latest && now.value - latest.ts < 15000) return { key: 'fall', text: '检测到跌倒', tag: 'danger' as const }
  if (running.value) return { key: 'normal', text: '运行中 · 无异常', tag: 'success' as const }
  return { key: 'idle', text: '未开始', tag: 'info' as const }
})

const fmtTime = (ts: number) => new Date(ts).toLocaleTimeString('zh-CN', { hour12: false })

async function api(path: string, method = 'GET') {
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers: { Authorization: `Bearer ${token()}` },
  })
  const body = await res.json().catch(() => ({}))
  if (!res.ok || body.code !== 200) throw new Error(body.message || `请求失败(${res.status})`)
  return body.data
}

function applyState(data: any) {
  if (!data) return
  running.value = !!data.running
  persons.value = data.persons ?? 0
  totalFalls.value = data.totalFalls ?? 0
  slices.value = data.slices ?? 0
  dropped.value = data.dropped ?? 0
  failed.value = data.failed ?? 0
  latencyMs.value = data.latencyMs ?? 0
  fps.value = data.fps ?? fps.value
  sliceSec.value = data.sliceSec ?? sliceSec.value
  events.value = data.events ?? []
  samples.value = data.samples ?? []
  if (data.startedAt) startedAt.value = data.startedAt
  annotated.value = !!data.annotated
  if (data.error) errorMsg.value = data.error
  renderCharts()
}

function connectSse() {
  closeSse()
  es = new EventSource(`${BASE}/events?token=${encodeURIComponent(token())}`)
  es.onmessage = (e) => {
    try {
      const msg = JSON.parse(e.data)
      if (msg.type === 'stats') {
        persons.value = msg.persons ?? persons.value
        totalFalls.value = msg.totalFalls ?? totalFalls.value
        slices.value = msg.slices ?? slices.value
        dropped.value = msg.dropped ?? dropped.value
        latencyMs.value = msg.latencyMs ?? latencyMs.value
        events.value = msg.events ?? events.value
        if (msg.sample) samples.value = [...samples.value, msg.sample].slice(-120)
        errorMsg.value = ''
        renderCharts()
      } else if (msg.type === 'status') {
        applyState(msg)
      } else if (msg.type === 'error') {
        errorMsg.value = msg.message
      }
    } catch {
      /* 忽略无法解析的心跳 */
    }
  }
  es.onerror = () => {
    // 中转断开：3 次内自动重连，仍失败则提示
    frameRetry += 1
    if (frameRetry > 3) {
      errorMsg.value = '与分析中转的连接中断，请点击「结束演示」后重新开始'
      closeSse()
    }
  }
}

function closeSse() {
  if (es) {
    es.close()
    es = null
  }
}

async function startSession() {
  if (starting.value) return
  starting.value = true
  errorMsg.value = ''
  try {
    const data = await api('/session/start', 'POST')
    applyState(data)
    startedAt.value = data?.startedAt || Date.now()
    frameRetry = 0
    frameSrc.value = `${BASE}/live.mjpg?token=${encodeURIComponent(token())}&ts=${Date.now()}`
    connectSse()
  } catch (e: any) {
    errorMsg.value = e.message || '启动失败，请检查摄像头是否被其他程序占用'
  } finally {
    starting.value = false
  }
}

async function stopSession() {
  if (stopping.value) return
  stopping.value = true
  try {
    await api('/session/stop', 'POST')
  } catch (e: any) {
    errorMsg.value = e.message || '结束失败'
  } finally {
    running.value = false
    frameSrc.value = ''
    closeSse()
    stopping.value = false
  }
}

function onFrameError() {
  if (!running.value) return
  if (frameRetry >= 5) {
    errorMsg.value = '实时画面中断，请重新开始演示'
    return
  }
  frameRetry += 1
  setTimeout(() => {
    frameSrc.value = `${BASE}/live.mjpg?token=${encodeURIComponent(token())}&ts=${Date.now()}`
  }, 800)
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
        smooth: true,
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

onMounted(async () => {
  lineChart = echarts.init(lineRef.value!)
  barChart = echarts.init(barRef.value!)
  renderCharts()
  window.addEventListener('resize', resizeCharts)
  clockTimer = window.setInterval(() => {
    now.value = Date.now()
  }, 1000)
  try {
    const data = await api('/status')
    applyState(data)
    if (data?.running) {
      running.value = true
      frameSrc.value = `${BASE}/live.mjpg?token=${encodeURIComponent(token())}&ts=${Date.now()}`
      connectSse()
    }
  } catch {
    // 中转未启动时不打扰用户，开始演示时会给出明确错误
  }
})

onBeforeUnmount(() => {
  if (running.value) api('/session/stop', 'POST').catch(() => {})
  closeSse()
  if (clockTimer) window.clearInterval(clockTimer)
  if (chartTimer) window.clearInterval(chartTimer)
  window.removeEventListener('resize', resizeCharts)
  lineChart?.dispose()
  barChart?.dispose()
  lineChart = null
  barChart = null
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
</style>
