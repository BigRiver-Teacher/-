<script setup lang="ts">
import { ref, computed, onActivated, onMounted, onUnmounted, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'
import { getElderHealth } from '@/api/elderPortal'
import type { ElderHealth } from '@/api/elderPortal'
import { useMenuStore } from '@/stores/menuStore'
import { get, stamp, useRefresh, type Items } from '../care/api'
import type { Alarm } from '../care/alarm'
import DispatchPosition from '../care/DispatchPosition.vue'

const elderName = ref('')
const health = ref<ElderHealth | null>(null)
const loading = ref(false)
const menu = useMenuStore()
const allowed = (path: string) => menu.defaults.some(item => item.path === path)
const latestAlarm = ref<Alarm>()
const { failed: progressFailed, busy: progressBusy, refresh: refreshProgress } = useRefresh(async () => {
  if (!allowed('/care/alerts') || !health.value?.elderId) return
  const elderId = health.value.elderId
  const { list } = await get<Items>('/work-center/items', { type: 'ALERT', tab: 'related', elderId, size: 100 })
  const latest = [...list].sort((a, b) => b.created.localeCompare(a.created) || b.id.localeCompare(a.id, undefined, { numeric: true }))[0]
  latestAlarm.value = latest ? await get<Alarm>('/alert/' + latest.id + '/timeline') : undefined
}, 5000)
const alarmStatus = computed(() => {
  const alarm = latestAlarm.value
  if (!alarm) return ''
  if (['已完成', '已处置'].includes(alarm.label)) return alarm.label
  if (alarm.arrived_at) return '陪护已到场'
  if (alarm.departed_at) return '陪护已出发'
  if (alarm.responded_at) return '陪护已接单'
  return '等待陪护接单'
})

// 指标卡片配置
const CARDS = [
  { key: 'BLOOD_PRESSURE', label: '血压', unit: 'mmHg' },
  { key: 'HEART_RATE', label: '心率', unit: 'bpm' },
  { key: 'BLOOD_SUGAR', label: '血糖', unit: 'mmol/L' },
  { key: 'BLOOD_OXYGEN', label: '血氧', unit: '%' },
  { key: 'TEMPERATURE', label: '体温', unit: '℃' },
]

function cardValue(key: string): string {
  const l = health.value?.latest?.[key]
  if (!l) return '-'
  if (key === 'BLOOD_PRESSURE') return `${l.systolic}/${l.diastolic}`
  return `${l.value}`
}
function cardTime(key: string): string {
  return health.value?.latest?.[key]?.time || ''
}

// ===== 血压趋势图 =====
const bpChartRef = ref<HTMLDivElement>()
let bpChart: echarts.ECharts | null = null

function renderBpChart() {
  const trend = health.value?.trend?.BLOOD_PRESSURE || []
  if (!bpChartRef.value) return
  if (!bpChart) bpChart = echarts.init(bpChartRef.value)
  bpChart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['收缩压', '舒张压'] },
    grid: { left: 50, right: 20, top: 40, bottom: 30 },
    xAxis: { type: 'category', data: trend.map((p) => p.time), boundaryGap: false },
    yAxis: { type: 'value', min: 40, max: 180 },
    series: [
      { name: '收缩压', type: 'line', smooth: true, data: trend.map((p) => p.systolic), itemStyle: { color: '#f56c6c' }, areaStyle: { opacity: 0.1 } },
      { name: '舒张压', type: 'line', smooth: true, data: trend.map((p) => p.diastolic), itemStyle: { color: '#409eff' } },
    ],
  })
}

// ===== 单值指标趋势图（心率/血糖/血氧/体温 tab 切换） =====
const singleChartRef = ref<HTMLDivElement>()
let singleChart: echarts.ECharts | null = null
const singleKey = ref('HEART_RATE')
const SINGLE_OPTS = [
  { key: 'HEART_RATE', label: '心率', unit: 'bpm' },
  { key: 'BLOOD_SUGAR', label: '血糖', unit: 'mmol/L' },
  { key: 'BLOOD_OXYGEN', label: '血氧', unit: '%' },
  { key: 'TEMPERATURE', label: '体温', unit: '℃' },
]

function renderSingleChart() {
  const opt = SINGLE_OPTS.find((o) => o.key === singleKey.value)
  const trend = health.value?.trend?.[singleKey.value] || []
  if (!singleChartRef.value) return
  if (!singleChart) singleChart = echarts.init(singleChartRef.value)
  singleChart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 50, right: 20, top: 30, bottom: 30 },
    xAxis: { type: 'category', data: trend.map((p) => p.time), boundaryGap: false },
    yAxis: { type: 'value', scale: true },
    series: [
      {
        name: opt?.label || '',
        type: 'line',
        smooth: true,
        data: trend.map((p) => p.value),
        itemStyle: { color: '#52c41a' },
        areaStyle: { opacity: 0.12 },
      },
    ],
  })
}

async function load() {
  loading.value = true
  try {
    const res = await getElderHealth()
    if (res.data.code === 200) {
      health.value = res.data.data || null
      elderName.value = res.data.data?.elderName || ''
      void refreshProgress()
      await nextTick()
      renderBpChart()
      renderSingleChart()
    }
  } catch (e) {
    ElMessage.error('加载健康数据失败')
  } finally {
    loading.value = false
  }
}

function switchSingle(k: string) {
  singleKey.value = k
  nextTick(() => renderSingleChart())
}

function handleResize() {
  bpChart?.resize()
  singleChart?.resize()
}

onMounted(() => {
  load()
  window.addEventListener('resize', handleResize)
})
onActivated(() => { void refreshProgress() })
onUnmounted(() => {
  window.removeEventListener('resize', handleResize)
  bpChart?.dispose()
  singleChart?.dispose()
})
</script>

<template>
  <div class="elder-home" v-loading="loading">
    <header class="family-home-heading">
      <h1>家人概况</h1>
      <p>{{ elderName || '当前照护对象' }}</p>
    </header>
    <section v-if="allowed('/care/alerts')" class="family-overview">
      <h2>最新求助进度</h2>
      <p v-if="progressFailed" role="status">求助进度暂时无法同步</p>
      <template v-else-if="latestAlarm">
        <p><strong>{{ alarmStatus }}</strong><span v-if="latestAlarm.responded_at && latestAlarm.ownerName"> · {{ latestAlarm.ownerName }}</span></p>
        <p v-if="latestAlarm.eta && !latestAlarm.arrived_at">
          {{ latestAlarm.serverTime && latestAlarm.eta <= latestAlarm.serverTime ? '尚未确认到场，原预计' : '陪护填写的预计到达' }} {{ stamp(latestAlarm.eta) }}
        </p>
        <DispatchPosition v-if="latestAlarm.dispatchLocation" :position="latestAlarm.dispatchLocation" />
        <RouterLink :to="{ path: '/care/alerts', query: { id: latestAlarm.id } }">查看求助详情</RouterLink>
      </template>
      <p v-else>{{ progressBusy ? '正在查询' : '暂无求助记录' }}</p>
    </section>
    <section v-if="allowed('/care/visits')" class="family-overview">
      <h2>日常照护</h2>
      <div class="family-links">
        <RouterLink :to="{ path: '/care/visits', query: { elderId: health?.elderId, view: 'today' } }">今日服务</RouterLink>
        <RouterLink :to="{ path: '/care/visits', query: { elderId: health?.elderId, view: 'history' } }">服务照片与记录</RouterLink>
      </div>
    </section>
    <h2 class="health-heading">健康数据 <small>模拟数据</small></h2>

    <!-- 指标卡片 -->
    <div class="cards">
      <div v-for="c in CARDS" :key="c.key" class="metric-card">
        <div class="metric-label">{{ c.label }}</div>
        <div class="metric-value">{{ cardValue(c.key) }} <span class="metric-unit">{{ c.unit }}</span></div>
        <div class="metric-time">{{ cardTime(c.key) }}</div>
      </div>
    </div>

    <!-- 血压趋势 -->
    <div class="chart-card">
      <div class="chart-title">血压趋势（近 7 天）</div>
      <div ref="bpChartRef" class="chart"></div>
    </div>

    <!-- 单值指标趋势 -->
    <div class="chart-card">
      <div class="chart-head">
        <div class="chart-title">其他指标趋势</div>
        <el-radio-group v-model="singleKey" size="small" @change="switchSingle">
          <el-radio-button v-for="o in SINGLE_OPTS" :key="o.key" :value="o.key">{{ o.label }}</el-radio-button>
        </el-radio-group>
      </div>
      <div ref="singleChartRef" class="chart"></div>
    </div>
  </div>
</template>

<style scoped>
.elder-home {
  padding: 20px;
  background: #f0f2f5;
  min-height: 100%;
}
.family-home-heading h1 { margin: 0; font-size: 24px; color: #18334f; }
.family-home-heading p { margin: 4px 0 12px; color: #41566e; font-size: 17px; }
.family-overview { border: 1px solid #d9e3ee; border-radius: 8px; background: #fff; padding: 14px; margin: 0 0 10px; }
.family-overview h2, .health-heading { font-size: 18px; margin: 0 0 8px; color: #18334f; }
.family-overview p { margin: 5px 0; overflow-wrap: anywhere; }
.family-overview a { display: inline-flex; align-items: center; min-height: 44px; color: #1b5290; font-weight: 650; }
.family-links { display: flex; flex-wrap: wrap; gap: 0 18px; }
.health-heading { margin-top: 18px; }
.health-heading small { margin-left: 4px; font-size: 13px; color: #4b5f76; font-weight: 500; }
.cards {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 14px;
  margin-bottom: 16px;
}
.metric-card {
  background: #fff;
  border-radius: 12px;
  padding: 16px;
  text-align: center;
  box-shadow: 0 1px 6px rgba(0, 0, 0, 0.06);
}
.metric-label {
  margin-top: 6px;
  color: #909399;
  font-size: 13px;
}
.metric-value {
  margin-top: 6px;
  font-size: 24px;
  font-weight: 700;
  color: #303133;
}
.metric-unit {
  font-size: 12px;
  color: #909399;
  font-weight: 400;
}
.metric-time {
  margin-top: 6px;
  font-size: 11px;
  color: #c0c4cc;
}
.chart-card {
  background: #fff;
  border-radius: 12px;
  padding: 16px;
  margin-bottom: 16px;
  box-shadow: 0 1px 6px rgba(0, 0, 0, 0.06);
}
.chart-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 8px;
}
.chart-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.chart {
  width: 100%;
  height: 260px;
}
@media (max-width: 1100px) {
  .cards {
    grid-template-columns: repeat(auto-fit, minmax(min(138px, 100%), 1fr));
  }
  .chart-head {
    flex-wrap: wrap;
    gap: 8px;
  }
}
@media (max-width: 768px) {
  .elder-home {
    padding: 12px;
  }
  .metric-card {
    padding: 14px 8px;
  }
}

@media (max-width: 768px) {
  .elder-home { background: #eff6fb; }
  .family-home-heading {
    padding: 16px 18px; margin-bottom: 14px; border-radius: 18px;
    background: linear-gradient(120deg, #183c63 0%, #266a9f 100%);
  }
  .family-home-heading h1 { color: #fff; }
  .family-home-heading p { margin: 6px 0 0; color: #e3f0fa; }
  .family-overview { border-radius: 17px; border-color: #e1ebf3; margin-bottom: 12px; padding: 16px; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045); }
  .metric-card { border: 1px solid #e1ebf3; border-radius: 13px; box-shadow: 0 3px 12px rgba(27, 78, 119, 0.045); }
  .metric-label, .metric-unit, .metric-time { color: #536b84; }
  .metric-value { color: #24435e; }
  .chart-card { border: 1px solid #e1ebf3; border-radius: 17px; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045); }
}
</style>
