import {collectPages} from '@/utils/reportRows'
import { computed, reactive, ref, watch } from 'vue'
import { getCommunityList, reviewCommunity } from '@/api/community'

export interface CommunityItem {
  id: string | number
  code: string
  elderName: string
  alertType: string
  action: string
  handler: string
  handlerId: string
  result: string
  reviewStatus: string
  time: string
  fullTime: string
  description: string
  attachments: string[]
  community: string
  alertCode: string
  reviewer: string
  reviewTime: string
  rejectReason: string
}

export interface CommunityFilter {
  elderName: string
  handler: string
  result: string
  reviewStatus: string
  dateRange: string[]
}

const statusOrder: Record<string, number> = { pending_review: 0, approved: 1, rejected: 2 }

function formatShortTime(value: unknown): string {
  if (!value) return ''
  const normalized = String(value).replace('T', ' ')
  const match = normalized.match(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/)
  return match ? match[0].slice(11) : normalized.slice(0, 5)
}

export function mapCommunityRecord(item: any): CommunityItem {
  const fullTime = item.fullTime ? String(item.fullTime).replace('T', ' ') : ''
  let attachments: string[] = []
  if (Array.isArray(item.attachments)) {
    attachments = item.attachments.filter((value: unknown): value is string => typeof value === 'string')
  } else if (typeof item.attachments === 'string' && item.attachments.trim()) {
    try {
      const parsed: unknown = JSON.parse(item.attachments)
      if (Array.isArray(parsed)) {
        attachments = parsed.filter((value: unknown): value is string => typeof value === 'string')
      }
    } catch {
      // 旧记录可能保存为普通文本，无法解析时按无附件处理
    }
  }
  return {
    id: item.id,
    code: item.code,
    elderName: item.elderName,
    alertType: item.alertType,
    action: item.action,
    handler: item.handler,
    handlerId: item.handlerId,
    result: item.result,
    reviewStatus: String(item.reviewStatus || '').toLowerCase(),
    time: formatShortTime(item.time || item.fullTime),
    fullTime,
    description: item.description || '',
    attachments,
    community: item.community || '',
    alertCode: item.alertCode || '',
    reviewer: item.review || '',
    reviewTime: item.reviewTime ? String(item.reviewTime).replace('T', ' ') : '',
    rejectReason: item.rejectReason || '',
  }
}

export function useCommunityData() {
  const stats = reactive({ total: 0, today: 0, pendingReview: 0, completed: 0 })
  const communityList = ref<CommunityItem[]>([])
  const filterForm = reactive<CommunityFilter>({
    elderName: '',
    handler: '',
    result: '',
    reviewStatus: '',
    dateRange: [],
  })
  const currentPage = ref(1)
  const pageSize = ref(5)
  const loading = ref(false)
  const error = ref<unknown>(null)

  function updateStats() {
    const list = filteredList.value
    stats.total = list.length
    const today = new Date().toLocaleDateString('sv-SE')
    stats.today = list.filter((item) => item.fullTime.startsWith(today)).length
    stats.pendingReview = list.filter((item) => item.reviewStatus === 'pending_review').length
    stats.completed = list.filter(
      (item) => item.reviewStatus === 'approved' || item.reviewStatus === 'rejected',
    ).length
  }

  async function loadCommunity(filters: CommunityFilter = filterForm) {
    loading.value = true
    error.value = null
    const params: Record<string, any> = { page: 1, size: 1000 }
    if (filters.elderName) params.elderName = filters.elderName
    if (filters.handler) params.handler = filters.handler
    if (filters.result) params.result = filters.result
    if (filters.reviewStatus) params.reviewStatus = filters.reviewStatus
    if (filters.dateRange?.length === 2) {
      params.startDate = filters.dateRange[0]
      params.endDate = filters.dateRange[1]
    }
    try {
      communityList.value=(await collectPages(getCommunityList,params)).map(mapCommunityRecord)
      updateStats()
    } catch (loadError) {
      error.value = loadError
    } finally {
      loading.value = false
    }
  }

  const filteredList = computed(() => {
    let list = [...communityList.value]
    if (filterForm.elderName) {
      list = list.filter((item) => String(item.elderName || '').includes(filterForm.elderName))
    }
    if (filterForm.handler) {
      list = list.filter((item) => String(item.handler || '').includes(filterForm.handler))
    }
    if (filterForm.result) {
      list = list.filter((item) => String(item.result || '').includes(filterForm.result))
    }
    if (filterForm.reviewStatus) {
      list = list.filter((item) => item.reviewStatus === filterForm.reviewStatus)
    }
    if (filterForm.dateRange?.length === 2) {
      list = list.filter((item) => {
        const date = item.fullTime.split(' ')[0]
        return date >= filterForm.dateRange[0] && date <= filterForm.dateRange[1]
      })
    }
    return list
  })

  watch(filteredList,updateStats)
  const total = computed(() => filteredList.value.length)

  const groupedList = computed(() => {
    const sorted = [...filteredList.value].sort((a, b) => {
      const aOrder = statusOrder[a.reviewStatus] ?? 99
      const bOrder = statusOrder[b.reviewStatus] ?? 99
      if (aOrder !== bOrder) return aOrder - bOrder
      return new Date(b.fullTime).getTime() - new Date(a.fullTime).getTime()
    })
    const groups: Record<string, CommunityItem[]> = {}
    sorted.forEach((item) => {
      const date = item.fullTime.split(' ')[0] || ''
      if (!groups[date]) groups[date] = []
      groups[date].push(item)
    })
    return Object.keys(groups)
      .sort((a, b) => new Date(b).getTime() - new Date(a).getTime())
      .map((date) => ({ date, items: groups[date] }))
  })

  function removeItem(item: CommunityItem) {
    const index = communityList.value.findIndex((candidate) => candidate.id === item.id)
    if (index >= 0) communityList.value.splice(index, 1)
    updateStats()
  }

  function applyReviewResult(
    item: CommunityItem,
    result: string,
    comment: string,
    reviewTime: string,
  ) {
    const current = communityList.value.find((candidate) => candidate.id === item.id)
    if (!current) return
    current.reviewStatus = result.toLowerCase()
    current.reviewer = comment
    current.reviewTime = reviewTime
    current.rejectReason = current.reviewStatus === 'rejected' ? comment : ''
    updateStats()
  }

  async function reviewRecord(
    item: CommunityItem,
    payload: { reviewStatus: string; review: string; rejectReason: string },
  ) {
    error.value = null
    try {
      await reviewCommunity(item.id, payload)
    } catch (reviewError) {
      error.value = reviewError
      throw reviewError
    }
    applyReviewResult(item, payload.reviewStatus, payload.review, new Date().toLocaleString('zh-CN'))
  }

  function resetFilter() {
    filterForm.elderName = ''
    filterForm.handler = ''
    filterForm.result = ''
    filterForm.reviewStatus = ''
    filterForm.dateRange = []
    currentPage.value = 1
  }

  return {
    stats,
    communityList,
    filterForm,
    currentPage,
    pageSize,
    loading,
    error,
    filteredList,
    groupedList,
    total,
    loadCommunity,
    updateStats,
    removeItem,
    applyReviewResult,
    reviewRecord,
    resetFilter,
  }
}
