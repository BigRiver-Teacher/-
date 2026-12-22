// stores/statsStore.ts — 各页面概况卡片数据管理
import { getSystemOverview } from '@/api/stats'
import { defineStore } from 'pinia'
import { ref } from 'vue'
import {
  getDeviceStatistics,
  getExpertStatistics,
  getDeviceAlertTrend,
  getDeviceOnlineTrend,
  type EchartDeviceStatDTO,
  type EchartTrendDTO,
} from '@/api/stats'

// ===== 类型定义 =====
export interface StatItem {
  id: string
  name: string
  value: number | string
  changeValue?: string
  changeType?: 'up' | 'down'
  changeLabel?: string
  icon?: string
  color?: string
}

export const useStatsStore = defineStore('statsStore', () => {
  // ===== State =====
  const managementStats = ref<StatItem[]>([])
  const loading = ref(false)

  // ===== 图表数据状态 =====
  const deviceStats = ref<EchartDeviceStatDTO | null>(null)
  const deviceAlertTrend = ref<EchartTrendDTO | null>(null)
  const deviceOnlineTrend = ref<EchartTrendDTO | null>(null)

  let statsRevision = 0
  let trendRevision = 0
  // ===== Actions =====

  /** 加载管理主页统计数据 */
  async function fetchManagementStats(): Promise<void> {
    const current = ++statsRevision
    loading.value = true
    try {
      const [deviceRes, expertRes, overviewRes] = await Promise.allSettled([
        getDeviceStatistics(),
        getExpertStatistics(),
        getSystemOverview(),
      ])

      if (current !== statsRevision) return
      const statsData = deviceRes.status === 'fulfilled' ? deviceRes.value.data.data : null
      const expertStats = expertRes.status === 'fulfilled' ? expertRes.value.data.data : null

      // 保存设备统计数据供图表使用
      deviceStats.value = statsData

      managementStats.value = [
        {
          id: 'm1',
          name: '设备总数',
          value: statsData?.totalDevices ?? '--',
          changeLabel: '运行中',
          icon: 'Monitor',
          color: '#409eff',
        },
        {
          id: 'm2',
          name: '在线设备',
          value: statsData?.onlineDevices ?? '--',
          changeLabel: '当前在线',
          icon: 'Connection',
          color: '#67c23a',
        },
        {
          id: 'm3',
          name: '设备绑定率',
          value: `${statsData?.bindRate ?? '--'}%`,
          changeLabel: '已绑定老人',
          icon: 'Link',
          color: '#409eff',
        },
        {
          id: 'm4',
          name: '今日告警',
          value: statsData?.todayAlertCount ?? '--',
          changeLabel: '需及时处理',
          icon: 'Warning',
          color: '#f56c6c',
        },
        {
          id: 'm5',
          name: '专家人数',
          value: expertStats?.totalExperts ?? '--',
          changeLabel: '提供咨询服务',
          icon: 'StarFilled',
          color: '#e6a23c',
        },
        {
          id: 'm6',
          name: '待处理告警',
          icon: 'Bell',
          color: '#e6a23c',
          value:
            overviewRes.status === 'fulfilled' ? overviewRes.value.data.data.pendingWarnings : '--',
        },
      ]
    } finally {
      if (current === statsRevision) loading.value = false
    }
  }

  /** 加载设备趋势数据（供管理主页图表使用） */
  async function fetchDeviceTrends(): Promise<void> {
    const current = ++trendRevision
    const [alertRes, trendRes] = await Promise.allSettled([
      getDeviceAlertTrend(),
      getDeviceOnlineTrend(),
    ])
    if (current !== trendRevision) return
    deviceAlertTrend.value = alertRes.status === 'fulfilled' ? alertRes.value.data.data : null
    deviceOnlineTrend.value = trendRes.status === 'fulfilled' ? trendRes.value.data.data : null
  }

  return {
    // state
    managementStats,
    loading,
    deviceStats,
    deviceAlertTrend,
    deviceOnlineTrend,
    // actions
    fetchManagementStats,
    fetchDeviceTrends,
  }
})
