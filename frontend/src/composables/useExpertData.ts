import {collectPages} from '@/utils/reportRows'
import { computed, reactive, ref, watch } from 'vue'
import { getExpertList } from '@/api/expert'
import { getConsultList } from '@/api/consult'

export const TITLE_TEXT_MAP: Record<string, string> = {
  chief_physician: '主任医师',
  deputy_chief: '副主任医师',
  attendee: '主治医师',
  rehab_therapist: '康复师',
}

export const STATUS_TEXT_MAP: Record<string, string> = {
  ACTIVE: 'online',
  BUSY: 'busy',
  OFFLINE: 'offline',
  LEAVE: 'leave',
}

export const STATUS_CODE_MAP: Record<string, string> = {
  online: 'ACTIVE',
  busy: 'BUSY',
  offline: 'OFFLINE',
  leave: 'LEAVE',
}

export function formatSchedule(schedule: unknown) {
  if (!schedule) return schedule
  if (typeof schedule === 'string' && schedule.trim().startsWith('{')) {
    try {
      const obj = JSON.parse(schedule)
      const dayMap: Record<string, string> = {
        mon: '周一',
        tue: '周二',
        wed: '周三',
        thu: '周四',
        fri: '周五',
        sat: '周六',
        sun: '周日',
      }
      const slotMap: Record<string, string> = { AM: '上午', PM: '下午', FULL: '全天' }
      const parts = Object.keys(obj).map(
        (key) => `${dayMap[key] || key}(${slotMap[obj[key]] || obj[key]})`,
      )
      if (parts.length > 0) return parts.join(' ')
    } catch {
      // 非 JSON 排班直接原样展示
    }
  }
  return schedule
}

export function mapExpert(item: any) {
  return {
    ...item,
    title: TITLE_TEXT_MAP[item.titleText || item.title] || item.titleText || item.title,
    status: STATUS_TEXT_MAP[item.status] || item.status,
    schedule: formatSchedule(item.schedule),
  }
}

export function mapConsult(item: any) {
  return {
    ...item,
    time: (item.consultTime || '').replace('T', ' '),
  }
}

export function getTrendData(consults: any[], now = new Date()) {
  const days: string[] = []
  const data: number[] = []
  for (let i = 6; i >= 0; i -= 1) {
    const date = new Date(now)
    date.setDate(date.getDate() - i)
    const month = String(date.getMonth() + 1).padStart(2, '0')
    const day = String(date.getDate()).padStart(2, '0')
    days.push(`${month}-${day}`)
    const dayStr = `${date.getFullYear()}-${month}-${day}`
    data.push(consults.filter((item) => (item.time || '').startsWith(dayStr)).length)
  }
  return { days, data }
}

export function getConsultTypeDistribution(consults: any[], colors = ['#409eff', '#67c23a', '#e6a23c']) {
  const typeCount: Record<string, number> = {}
  consults.forEach((item) => {
    typeCount[item.type] = (typeCount[item.type] || 0) + 1
  })
  return Object.keys(typeCount).map((key, index) => ({
    name: key,
    value: typeCount[key],
    itemStyle: { color: colors[index % colors.length] },
  }))
}

export function useExpertData() {
  const stats = reactive({
    totalExperts: 0,
    todayConsultations: 0,
    pendingAssign: 0,
    ongoingConsultations: 0,
    avgSatisfaction: 0,
  })
  const expertList = ref<any[]>([])
  const consultList = ref<any[]>([])

  async function loadConsultList() {
    try {
      consultList.value=(await collectPages(getConsultList,{size:500})).map(mapConsult)
    } catch {
      consultList.value = []
    }
  }

  async function loadData() {
    try {
      expertList.value=(await collectPages(getExpertList,{size:500})).map(mapExpert)
      await loadConsultList()
      updateStats()
    } catch {
      // 错误提示已由响应拦截器统一处理，保留已显示的数据。
    }
  }

  function updateStats() {
    const experts = filteredExperts.value
    const consults = filteredConsults.value
    stats.totalExperts = experts.length
    const today = new Date().toLocaleDateString('sv-SE')
    stats.todayConsultations = consults.filter((item) => item.time.startsWith(today)).length
    stats.pendingAssign = consults.filter((item) => item.status === 'pending').length
    stats.ongoingConsultations = consults.filter((item) => item.status === 'ongoing').length
    const completed = consults.filter((item) => item.status === 'completed' && item.rating)
    stats.avgSatisfaction = completed.length
      ? parseFloat((completed.reduce((sum, item) => sum + item.rating, 0) / completed.length).toFixed(1))
      : 0
  }

  const expertFilter = reactive({ name: '', title: '', status: '' })
  const expertPage = ref(1)
  const expertPageSize = ref(5)
  const filteredExperts = computed(() => {
    let list = [...expertList.value]
    if (expertFilter.name) list = list.filter((item) => item.name.includes(expertFilter.name))
    if (expertFilter.title) list = list.filter((item) => item.title === expertFilter.title)
    if (expertFilter.status) list = list.filter((item) => item.status === expertFilter.status)
    return list
  })
  const expertTotal = computed(() => filteredExperts.value.length)
  const paginatedExperts = computed(() => {
    const start = (expertPage.value - 1) * expertPageSize.value
    return filteredExperts.value.slice(start, start + expertPageSize.value)
  })
  function resetExpertFilter() {
    expertFilter.name = ''
    expertFilter.title = ''
    expertFilter.status = ''
    expertPage.value = 1
  }

  const consultFilter = reactive<any>({ elderName: '', type: '', status: '', urgency: '', dateRange: [] })
  const consultPage = ref(1)
  const consultPageSize = ref(5)
  const filteredConsults = computed(() => {
    let list = [...consultList.value]
    if (consultFilter.elderName) list = list.filter((item) => item.elderName.includes(consultFilter.elderName))
    if (consultFilter.type) list = list.filter((item) => item.type === consultFilter.type)
    if (consultFilter.status) list = list.filter((item) => item.status === consultFilter.status)
    if (consultFilter.urgency) list = list.filter((item) => item.urgency === consultFilter.urgency)
    if (consultFilter.dateRange && consultFilter.dateRange.length === 2) {
      list = list.filter((item) => {
        const date = item.time.split(' ')[0]
        return date >= consultFilter.dateRange[0] && date <= consultFilter.dateRange[1]
      })
    }
    return list
  })
  watch([filteredExperts,filteredConsults],updateStats)
  watch(expertFilter,()=>{expertPage.value=1})
  watch(consultFilter,()=>{consultPage.value=1})
  const consultTotal = computed(() => filteredConsults.value.length)
  const paginatedConsults = computed(() => {
    const start = (consultPage.value - 1) * consultPageSize.value
    return filteredConsults.value.slice(start, start + consultPageSize.value)
  })
  function resetConsultFilter() {
    consultFilter.elderName = ''
    consultFilter.type = ''
    consultFilter.status = ''
    consultFilter.urgency = ''
    consultFilter.dateRange = []
    consultPage.value = 1
  }

  const expertWorkload = computed(() => {
    const counts: Record<string, number> = {}
    consultList.value.forEach((item) => {
      if (item.expertName) counts[item.expertName] = (counts[item.expertName] || 0) + 1
    })
    const sorted = Object.keys(counts)
      .map((name) => ({ name, count: counts[name] }))
      .sort((a, b) => b.count - a.count)
    const maxCount = sorted.length > 0 ? sorted[0].count : 1
    return sorted.map((item) => ({ ...item, percentage: Math.round((item.count / maxCount) * 100) }))
  })

  const satisfactionData = computed(() => {
    const completed = consultList.value.filter((item) => item.status === 'completed' && item.rating)
    const ratings: Record<string, number> = {}
    completed.forEach((item) => {
      const key = item.rating.toFixed(1)
      ratings[key] = (ratings[key] || 0) + 1
    })
    const total = completed.length || 1
    return Object.keys(ratings)
      .map((key) => ({ rating: parseFloat(key), count: ratings[key], percentage: Math.round((ratings[key] / total) * 100) }))
      .sort((a, b) => b.rating - a.rating)
  })

  const monthlyStats = computed(() => {
    const monthAgo = new Date()
    monthAgo.setMonth(monthAgo.getMonth() - 1)
    const monthConsults = consultList.value.filter((item) => new Date(item.time) >= monthAgo)
    const completed = monthConsults.filter((item) => item.status === 'completed')
    const avgRating = completed.length
      ? (completed.reduce((sum, item) => sum + (item.rating || 0), 0) / completed.length).toFixed(1)
      : 0
    return {
      total: monthConsults.length,
      completed: completed.length,
      ongoing: monthConsults.filter((item) => item.status === 'ongoing').length,
      pending: monthConsults.filter((item) => item.status === 'pending').length,
      avgRating,
      activeExperts: expertList.value.filter((item) => item.todayCount > 0).length,
    }
  })

  return {
    stats, expertList, consultList, loadConsultList, loadData, updateStats,
    expertFilter, expertPage, expertPageSize, filteredExperts, expertTotal, paginatedExperts, resetExpertFilter,
    consultFilter, consultPage, consultPageSize, filteredConsults, consultTotal, paginatedConsults, resetConsultFilter,
    expertWorkload, satisfactionData, monthlyStats,
  }
}
