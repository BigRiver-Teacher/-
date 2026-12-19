import { computed, reactive, ref } from 'vue'
import { getElderList } from '@/api/elder'
import { getInterventionList } from '@/api/intervention'
import { formatDateTime, parseJsonArray } from '@/utils/serializedFields'

function mapIntervention(item: any) {
  return {
    ...item,
    associatedElders: parseJsonArray(item.associatedElders),
    goals: parseJsonArray(item.goals),
    measures: parseJsonArray(item.measures),
    records: Array.isArray(item.records) ? item.records : [],
    startDate: formatDateTime(item.startDate),
    endDate: formatDateTime(item.endDate),
    createTime: formatDateTime(item.createTime),
  }
}

function normalize(value: unknown): string {
  return String(value ?? '').trim()
}

export function useInterventionData() {
  const stats = reactive({ total: 0, ongoing: 0, completed: 0, pendingReview: 0, avgRating: 0 })
  const interventionList = ref<any[]>([])
  const elderOptions = ref<{ label: string; value: number }[]>([])
  const filterForm = reactive({ name: '', type: '', status: '', priority: '', elderName: '' })
  const currentPage = ref(1)
  const pageSize = ref(5)

  async function loadElderOptions() {
    try {
      const response = await getElderList({ page: 1, size: 1000 })
      elderOptions.value = (response.data.data?.list ?? []).map((elder: any) => ({
        label: elder.name,
        value: elder.id,
      }))
    } catch {
      elderOptions.value = []
    }
  }

  function elderNameOf(id: unknown): string {
    const matched = elderOptions.value.find((option) => option.value === Number(id))
    return matched ? matched.label : String(id ?? '')
  }

  function updateStats() {
    const list = interventionList.value
    stats.total = list.length
    stats.ongoing = list.filter((item) => normalize(item.status).toLowerCase() === 'ongoing').length
    stats.completed = list.filter(
      (item) => normalize(item.status).toLowerCase() === 'completed',
    ).length
    stats.pendingReview = list.filter(
      (item) => normalize(item.status).toLowerCase() === 'pending',
    ).length
    const rated = list.filter((item) => item.rating > 0)
    stats.avgRating = rated.length
      ? parseFloat((rated.reduce((sum, item) => sum + item.rating, 0) / rated.length).toFixed(1))
      : 0
  }

  async function loadData() {
    try {
      const response = await getInterventionList({ page: 1, size: 1000 })
      interventionList.value = (response.data.data?.list ?? []).map(mapIntervention)
      updateStats()
    } catch {
      // 错误由响应拦截器统一提示，保留当前列表。
    }
  }

  const filteredList = computed(() => {
    let list = [...interventionList.value]
    if (filterForm.name)
      list = list.filter((item) => String(item.name || '').includes(filterForm.name))
    if (filterForm.type) {
      list = list.filter(
        (item) => normalize(item.type).toUpperCase() === filterForm.type.toUpperCase(),
      )
    }
    if (filterForm.status) {
      list = list.filter(
        (item) => normalize(item.status).toLowerCase() === filterForm.status.toLowerCase(),
      )
    }
    if (filterForm.priority) {
      list = list.filter(
        (item) => normalize(item.priority).toLowerCase() === filterForm.priority.toLowerCase(),
      )
    }
    if (filterForm.elderName) {
      list = list.filter((item) =>
        (item.associatedElders || []).some((elderId: unknown) =>
          elderNameOf(elderId).includes(filterForm.elderName),
        ),
      )
    }
    return list
  })

  const total = computed(() => filteredList.value.length)
  const paginatedList = computed(() => {
    const start = (currentPage.value - 1) * pageSize.value
    return filteredList.value.slice(start, start + pageSize.value)
  })

  return {
    stats,
    interventionList,
    elderOptions,
    filterForm,
    currentPage,
    pageSize,
    filteredList,
    total,
    paginatedList,
    loadElderOptions,
    elderNameOf,
    loadData,
    updateStats,
  }
}
