// stores/alertStore.ts — 告警数据管理
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import {
  getAlertList,
  fetchAlertPages,
  processAlert,
  ignoreAlert,
  markAlertRead,
  type AlertVO,
  type AlertQueryDTO,
} from '@/api/alert'

export const useAlertStore = defineStore('alertStore', () => {
  // ===== State =====
  const alertList = ref<AlertVO[]>([])
  const total = ref(0)
  const loading = ref(false)

  // ===== Getters =====
  const pendingCount = computed(() => alertList.value.filter((a) => a.status === 'pending').length)
  const processingCount = computed(
    () => alertList.value.filter((a) => a.status === 'processing').length,
  )
  const resolvedCount = computed(
    () => alertList.value.filter((a) => a.status === 'resolved').length,
  )

  // ===== Actions =====

  let revision = 0
  /** 加载告警列表（分页+筛选） */
  async function fetchAlerts(params?: AlertQueryDTO): Promise<void> {
    const current = ++revision
    loading.value = true
    try {
      if (!params) {
        const rows = await fetchAlertPages()
        if (current !== revision) return
        alertList.value = rows
        total.value = alertList.value.length
        return
      }
      const res = await getAlertList(params)
      if (current !== revision) return
      const data = res.data.data
      alertList.value = data.list ?? []
      total.value = data.total ?? 0
    } finally {
      if (current === revision) loading.value = false
    }
  }

  /** 处理告警 */
  async function handleAlert(
    id: string | number,
    data: { handler?: string; handleNote: string },
  ): Promise<void> {
    await processAlert(id, data)
    window.dispatchEvent(new CustomEvent('care-changed', { detail: 'alert-store' }))
    await fetchAlerts()
  }

  /** 忽略告警 */
  async function ignoreAlertById(id: string | number): Promise<void> {
    await ignoreAlert(id)
    window.dispatchEvent(new CustomEvent('care-changed', { detail: 'alert-store' }))
    await fetchAlerts()
  }

  /** 标记已读 */
  async function markRead(id: string | number): Promise<void> {
    await markAlertRead(id)
  }

  return {
    // state
    alertList,
    total,
    loading,
    // getters
    pendingCount,
    processingCount,
    resolvedCount,
    // actions
    fetchAlerts,
    handleAlert,
    ignoreAlertById,
    markRead,
  }
})
