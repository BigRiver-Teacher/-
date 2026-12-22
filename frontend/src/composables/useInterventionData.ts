import { collectPages } from '@/utils/reportRows'
import { computed, reactive, ref, watch } from 'vue'
import { getElderList } from '@/api/elder'
import { getInterventionList } from '@/api/intervention'
import { formatDateTime, parseJsonArray } from '@/utils/serializedFields'

export function mapIntervention(item: any) {
  return {
    ...item,
    status: normalize(item.status).toLowerCase(),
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
  const stats = reactive({
    total: 0,
    ongoing: 0,
    completed: 0,
    paused: 0,
    pendingReview: 0,
    avgRating: 0,
  })
  const interventionList = ref<any[]>([])
  const elderOptions = ref<{ label: string; value: number }[]>([])
  const filterForm = reactive({ name: '', type: '', status: '', priority: '', elderName: '' })
  const currentPage = ref(1)
  const pageSize = ref(5)

  async function loadElderOptions() {
    try {
      elderOptions.value = (await collectPages(getElderList, { size: 500 })).map((elder) => ({
        label: elder.name,
        value: elder.id,
      }))
    } catch {
      elderOptions.value = []
    }
  }

  function elderNameOf(id: unknown): string {
    const matched = elderOptions.value.find((option) => String(option.value) === String(id))
    return matched ? matched.label : String(id ?? '')
  }

  function updateStats() {
    const list = filteredList.value
    stats.total = list.length
    stats.ongoing = list.filter((item) => normalize(item.status).toLowerCase() === 'ongoing').length
    stats.paused = list.filter((item) => item.status === 'paused').length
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
      interventionList.value = (await collectPages(getInterventionList, { size: 1000 })).map(
        mapIntervention,
      )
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

  watch(filteredList, updateStats)
  watch(filterForm, () => {
    currentPage.value = 1
  })
  const total = computed(() => filteredList.value.length)
  watch(total, (count) => {
    currentPage.value = Math.min(currentPage.value, Math.ceil(count / pageSize.value) || 1)
  })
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
