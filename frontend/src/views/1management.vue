<template>
  <div class="management-page">
    <div class="page-header">
      <h1>管理工作台</h1>
      <nav aria-label="工作台快捷入口">
        <RouterLink v-if="canReadAlerts" to="/home/alert/list">全部告警</RouterLink>
        <RouterLink v-if="canReadAlerts" :to="{ path: '/home/alert/list', query: { type: 'SOS' } }">呼叫预警</RouterLink>
        <a href="#operations">运营统计</a>
      </nav>
    </div>

    <!-- 统计卡片 -->
    <div class="stats-grid">
      <div v-for="card in visibleStats" :key="card.id" :style="{ '--card-width': card.colspan }">
        <span>{{ card.name }}</span>
        <strong>{{ card.value }}</strong>
        <small v-if="card.changeLabel">{{ card.changeLabel }} {{ card.changeValue }}</small>
      </div>
    </div>

    <Work v-if="menuStore.canUseWork" embedded />

    <!-- 图表区域 -->
    <section id="operations" class="chart-section">
      <h2>运营统计</h2>
      <div class="chart-row">
        <div class="chart-box">
          <div class="chart-header">
            <span class="chart-title">预警数量趋势</span
            ><span class="chart-subtitle">近7天预警数量变化</span>
          </div>
          <div ref="trendChartRef" class="chart-container"></div>
        </div>
        <div class="chart-box">
          <div class="chart-header">
            <span class="chart-title">设备状态</span
            ><span class="chart-subtitle">在线、离线及故障维修分布</span>
          </div>
          <div ref="deviceChartRef" class="chart-container"></div>
        </div>
      </div>
      <div class="chart-row">
        <div class="chart-box">
          <div class="chart-header">
            <span class="chart-title">设备趋势</span
            ><span class="chart-subtitle">按设备最后在线日期与告警日期统计</span>
          </div>
          <div ref="elderChartRef" class="chart-container"></div>
        </div>
        <div class="chart-box">
          <div class="chart-header">
            <span class="chart-title">最近活动</span
            ><span class="chart-subtitle">最新通知消息</span>
          </div>
          <div class="activity-list">
            <div v-for="item in recentActivities" :key="item.id" class="activity-item">
              <div
                class="activity-dot"
                :class="
                  item.type === 'warning' ? 'danger' : item.type === 'notice' ? 'info' : 'success'
                "
              ></div>
              <div class="activity-content">
                <span class="activity-name">{{ item.title }}</span>
                <span class="activity-desc"
                  >{{ item.content?.substring(0, 30)
                  }}{{ item.content?.length > 30 ? '...' : '' }}</span
                >
              </div>
              <span class="activity-time">{{ item.time }}</span>
            </div>
            <div v-if="recentActivities.length === 0" class="activity-empty">暂无活动记录</div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onActivated, onDeactivated, onMounted, onUnmounted, nextTick } from 'vue'
import * as echarts from 'echarts'
import type { EChartsOption } from 'echarts'
import { useDashboardStore } from '@/stores/dashboard'
import { useStatsStore } from '@/stores/statsStore'
import { useUserStore } from '@/stores/user'
import { useNotificationStore } from '@/stores/notificationStore'
import { useMenuStore } from '@/stores/menuStore'
import { useRouter } from 'vue-router'
import Work from './care/Work.vue'

const menuStore = useMenuStore()
const router = useRouter()
const dashboardStore = useDashboardStore()
const statsStore = useStatsStore()
const userStore = useUserStore()
const notificationStore = useNotificationStore()
const alertRoles = router.resolve('/home/alert/list').meta.roles as string[] | undefined
const canReadAlerts = computed(() => alertRoles?.includes(userStore.userInfo?.role || '') ?? false)

// 配置只决定展示，实时指标始终按 ID 从统计接口取值。
const visibleStats = computed(() =>
  dashboardStore.visibleCards.map((card) => {
    const stat = statsStore.managementStats.find((metric) => metric.id === card.id)
    return {
      ...stat,
      ...card,
      value: stat?.value ?? '--',
    }
  }),
)

// ===== 最近活动（来自通知列表） =====
const recentActivities = computed(() => {
  return notificationStore.notifications.slice(0, 8)
})

// ===== 图表 =====
const trendChartRef = ref<HTMLElement | null>(null)
const deviceChartRef = ref<HTMLElement | null>(null)
const elderChartRef = ref<HTMLElement | null>(null)
let trendChartInstance: echarts.ECharts | null = null
let deviceChartInstance: echarts.ECharts | null = null
let elderChartInstance: echarts.ECharts | null = null

function createChartInstance(
  container: HTMLElement | null,
  existing: echarts.ECharts | null,
  option: EChartsOption,
): echarts.ECharts | null {
  if (!container) return null
  const instance = existing ?? echarts.init(container)
  instance.setOption(option, true)
  instance.resize()
  return instance
}

function getTrendOption(): EChartsOption {
  const trend = statsStore.deviceAlertTrend
  if (trend && trend.categories?.length > 0) {
    return {
      tooltip: {
        trigger: 'axis',
        formatter: (p: any) => `${p[0].axisValue}<br/>告警：${p[0].value} 条`,
      },
      grid: { left: 40, right: 20, top: 20, bottom: 30 },
      xAxis: {
        type: 'category',
        data: trend.categories,
        axisLabel: { fontSize: 12, color: '#999' },
      },
      yAxis: {
        type: 'value',
        splitLine: { lineStyle: { color: '#f0f0f0', type: 'dashed' } },
        axisLabel: { fontSize: 12, color: '#999' },
      },
      series: [
        {
          type: 'line',
          data: trend.series[0]?.data || [],
          smooth: true,
          symbol: 'circle',
          symbolSize: 8,
          lineStyle: { color: '#f56c6c', width: 3 },
          itemStyle: { color: '#f56c6c' },
          areaStyle: { color: 'rgba(245,108,108,0.15)' },
        },
      ],
    }
  }
  // fallback
  return {
    tooltip: { trigger: 'axis' },
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: {
      type: 'category',
      data: ['--', '--', '--', '--', '--', '--', '--'],
      axisLabel: { fontSize: 12 },
    },
    yAxis: { type: 'value' },
    series: [
      {
        type: 'line',
        data: [0, 0, 0, 0, 0, 0, 0],
        smooth: true,
        lineStyle: { color: '#f56c6c', width: 3 },
      },
    ],
  }
}

function getDeviceOption(): EChartsOption {
  // 设备在线率：在线/离线/故障分布饼图
  const stats = statsStore.deviceStats
  return {
    tooltip: { trigger: 'item', formatter: '{b}: {c}台 ({d}%)' },
    color: ['#67c23a', '#909399', '#f56c6c'],
    legend: { orient: 'vertical', right: 20, top: 'center' },
    series: [
      {
        type: 'pie',
        radius: ['45%', '70%'],
        center: ['40%', '50%'],
        data: [
          { name: '在线', value: stats?.onlineDevices || 0 },
          { name: '离线', value: stats?.offlineDevices || 0 },
          { name: '故障及维修', value: stats?.faultDevices || 0 },
          {
            name: '待启用及其他',
            value: stats
              ? Math.max(
                  0,
                  stats.totalDevices -
                    stats.onlineDevices -
                    stats.offlineDevices -
                    stats.faultDevices,
                )
              : 0,
          },
        ],
      },
    ],
  }
}

function getElderOption(): EChartsOption {
  // 设备趋势：在线设备（折线）+ 告警数量（柱状），按日期合并
  const online = statsStore.deviceOnlineTrend
  const alertTrend = statsStore.deviceAlertTrend
  if (online && online.categories?.length > 0) {
    const cats: string[] = [...(online.categories || [])]
    ;(alertTrend?.categories || []).forEach((x: string) => {
      if (!cats.includes(x)) cats.push(x)
    })
    // 后端已按时间排序，跨年时不能对 MM-dd 做字符串排序。
    const pick = (
      list:
        | { categories?: string[]; series?: Array<{ data?: Array<number | string> }> }
        | null
        | undefined,
      c: string,
    ) => {
      const idx = list?.categories?.indexOf(c) ?? -1
      return idx >= 0 ? (list?.series?.[0]?.data?.[idx] ?? 0) : 0
    }
    const onlineData = cats.map((c2) => pick(online, c2))
    const alertData = cats.map((c2) => pick(alertTrend, c2))
    return {
      tooltip: { trigger: 'axis' },
      legend: { data: ['最后在线设备', '告警数量'], bottom: 0 },
      grid: { left: 50, right: 20, top: 20, bottom: 40 },
      xAxis: { type: 'category', data: cats, axisLabel: { fontSize: 12, color: '#999' } },
      yAxis: { type: 'value', splitLine: { lineStyle: { color: '#f0f0f0', type: 'dashed' } } },
      series: [
        {
          name: '最后在线设备',
          type: 'line',
          data: onlineData,
          smooth: true,
          lineStyle: { color: '#409eff', width: 3 },
          itemStyle: { color: '#409eff' },
        },
        {
          name: '告警数量',
          type: 'bar',
          data: alertData,
          itemStyle: { color: '#e6a23c', borderRadius: [4, 4, 0, 0] },
        },
      ],
    }
  }
  return {
    tooltip: { trigger: 'axis' },
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: {
      type: 'category',
      data: ['--', '--', '--', '--', '--', '--', '--'],
      axisLabel: { fontSize: 12 },
    },
    yAxis: { type: 'value' },
    series: [
      {
        type: 'bar',
        data: [0, 0, 0, 0, 0, 0, 0],
        barWidth: '40%',
        itemStyle: { color: '#409eff', borderRadius: [4, 4, 0, 0] },
      },
    ],
  }
}

function initCharts() {
  trendChartInstance = createChartInstance(
    trendChartRef.value,
    trendChartInstance,
    getTrendOption(),
  )
  deviceChartInstance = createChartInstance(
    deviceChartRef.value,
    deviceChartInstance,
    getDeviceOption(),
  )
  elderChartInstance = createChartInstance(
    elderChartRef.value,
    elderChartInstance,
    getElderOption(),
  )
}

function resizeCharts() {
  trendChartInstance?.resize()
  deviceChartInstance?.resize()
  elderChartInstance?.resize()
}

let active = false
let revision = 0
async function refreshOverview() {
  const current = ++revision
  await Promise.all([statsStore.fetchManagementStats(), statsStore.fetchDeviceTrends()])
  await nextTick()
  if (active && current === revision) initCharts()
}
onMounted(() => {
  dashboardStore.loadConfig()
  userStore.fetchUserInfo()
})
onActivated(() => {
  active = true
  window.addEventListener('care-changed', refreshOverview)
  window.addEventListener('resize', resizeCharts, { passive: true })
  notificationStore.fetchNotifications({ page: 1, size: 10 })
  refreshOverview()
})
onDeactivated(() => {
  active = false
  window.removeEventListener('care-changed', refreshOverview)
  window.removeEventListener('resize', resizeCharts)
})

onUnmounted(() => {
  trendChartInstance?.dispose()
  deviceChartInstance?.dispose()
  elderChartInstance?.dispose()
})
</script>

<style scoped>
.management-page { min-height: 100%; padding: 20px; background: #f6f8fb; color: #17283d; }
.page-header { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 10px; margin-bottom: 16px; }
.page-header h1 { font-size: 25px; margin: 0; }
.page-header a { color: #24548f; }
.page-header nav { display: flex; flex-wrap: wrap; gap: 8px 16px; }
.stats-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); margin-bottom: 18px; gap: 1px; overflow: hidden; background: #dce5ee; border: 1px solid #dce5ee; border-radius: 6px; }
.stats-grid > div { min-width: 0; grid-column: span min(var(--card-width), var(--columns, 5)); display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 12px; background: #fff; padding: 10px 14px; }
.stats-grid strong { font-size: 22px; }
.stats-grid small { color: #526177; }
.chart-section { margin-top: 24px; }
.chart-section h2 { margin: 0; font-size: 20px; }
.chart-section .chart-box { box-shadow: none; border: 1px solid #dce5ee; border-radius: 6px; }
.chart-section {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.chart-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}
.chart-box {
  min-width: 0;
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}
.chart-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 12px;
}
.chart-title {
  font-size: 15px;
  font-weight: 600;
  color: #333;
}
.chart-subtitle {
  font-size: 12px;
  color: #999;
}
.chart-container {
  width: 100%;
  height: 220px;
  touch-action: pan-y;
}
.activity-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 4px 0;
}
.activity-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 8px;
  transition: background 0.2s;
}
.activity-item:hover {
  background: #f0f2f5;
}
.activity-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}
.activity-dot.danger {
  background: #f56c6c;
}
.activity-dot.warning {
  background: #e6a23c;
}
.activity-dot.info {
  background: #409eff;
}
.activity-dot.success {
  background: #67c23a;
}
.activity-content {
  flex: 1;
  display: flex;
  gap: 6px;
  align-items: center;
  min-width: 0;
}
.activity-name {
  font-size: 14px;
  font-weight: 500;
  color: #333;
  white-space: nowrap;
}
.activity-desc {
  font-size: 13px;
  color: #666;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.activity-time {
  font-size: 12px;
  color: #999;
  flex-shrink: 0;
}
.activity-empty {
  text-align: center;
  color: #999;
  font-size: 14px;
  padding: 20px 0;
}
@media (max-width: 1050px) {
  .stats-grid { --columns: 2; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .chart-row { grid-template-columns: 1fr; }
}
@media (max-width: 768px) {
  .management-page { padding: 12px; }
  .stats-grid > div { padding: 8px; }
  .chart-container { height: 180px; }
}
</style>
