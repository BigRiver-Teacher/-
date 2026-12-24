import {collectPages} from '@/utils/reportRows'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { getSpaceList } from '@/api/space'
import { formatDateTime, parseJsonArray } from '@/utils/serializedFields'

export type SpaceFilter = {
  building: string
  floor: string | number
  occupancyStatus: string
  safetyRating: string
  elderName: string
}

export function mapSpace(item: any) {
  return {
    ...item,
    facilities: parseJsonArray(item.facilities),
    risks: parseJsonArray(item.risks),
    moveInDate: formatDateTime(item.moveInDate),
    lastOccupied: formatDateTime(item.lastOccupied),
    lastInspection: formatDateTime(item.lastInspection),
    nextInspection: formatDateTime(item.nextInspection),
  }
}

export function buildSpaceQuery(filterForm: SpaceFilter) {
  const params: Record<string, any> = { page: 1, size: 1000 }
  if (filterForm.building) params.building = filterForm.building
  if (filterForm.floor) params.floor = filterForm.floor
  if (filterForm.occupancyStatus) params.occupancyStatus = filterForm.occupancyStatus
  if (filterForm.safetyRating) params.safetyRating = filterForm.safetyRating
  if (filterForm.elderName) params.elderName = filterForm.elderName
  return params
}

export function calculateSpaceStats(list: any[]) {
  return {
    total: list.length,
    occupied: list.filter((item) => item.occupancyStatus === 'occupied').length,
    vacant: list.filter((item) => item.occupancyStatus === 'vacant').length,
    safeRooms: list.filter((item) => item.safetyRating === 'A' || item.safetyRating === 'B').length,
  }
}

export function useSpaceData() {
  const stats = reactive({ total: 0, occupied: 0, vacant: 0, safeRooms: 0 })
  const spaceList = ref<any[]>([])
  const filterForm = reactive<SpaceFilter>({
    building: '',
    floor: '',
    occupancyStatus: '',
    safetyRating: '',
    elderName: '',
  })
  const currentPage = ref(1)
  const pageSize = ref(6)
  const buildingFallback = ['A栋', 'B栋', 'C栋']
  let filterTimer: ReturnType<typeof setTimeout> | null = null

  const buildingChoices = computed(() => {
    const fromData = spaceList.value.map((item) => item.building).filter(Boolean)
    return [...new Set([...fromData, ...buildingFallback])].sort((a, b) =>
      String(a).localeCompare(String(b), 'zh'),
    )
  })
  const buildingOptions = computed(() => [
    { label: '全部', value: '' },
    ...buildingChoices.value.map((building) => ({ label: building, value: building })),
  ])
  const floorOptions = computed(() => {
    const floors = [...new Set(spaceList.value.map((item) => item.floor).filter(Boolean))]
    floors.sort((a, b) => parseInt(String(a)) - parseInt(String(b)))
    return [{ label: '全部', value: '' }, ...floors.map((floor) => ({ label: floor, value: floor }))]
  })

  function updateStats() {
    Object.assign(stats, calculateSpaceStats(filteredList.value))
  }

  async function loadData() {
    try {
      spaceList.value=(await collectPages(getSpaceList,buildSpaceQuery(filterForm))).map(mapSpace)
      updateStats()
    } catch {
      // 错误已由响应拦截器统一提示，保留当前页面数据。
    }
  }

  function scheduleLoad() {
    if (filterTimer) clearTimeout(filterTimer)
    filterTimer = setTimeout(() => {
      filterTimer = null
      currentPage.value = 1
      void loadData()
    }, 300)
  }

  watch(filterForm, scheduleLoad, { deep: true })
  onBeforeUnmount(() => {
    if (filterTimer) clearTimeout(filterTimer)
    filterTimer = null
  })

  const filteredList = computed(() => {
    let list = [...spaceList.value]
    if (filterForm.building) list = list.filter((item) => item.building === filterForm.building)
    if (filterForm.floor) list = list.filter((item) => item.floor === filterForm.floor)
    if (filterForm.occupancyStatus)
      list = list.filter((item) => item.occupancyStatus === filterForm.occupancyStatus)
    if (filterForm.safetyRating)
      list = list.filter((item) => item.safetyRating === filterForm.safetyRating)
    if (filterForm.elderName)
      list = list.filter((item) => item.elderName && item.elderName.includes(filterForm.elderName))
    return list
  })
  watch(filteredList,updateStats)
  const total = computed(() => filteredList.value.length)
  const paginatedList = computed(() => {
    const start = (currentPage.value - 1) * pageSize.value
    return filteredList.value.slice(start, start + pageSize.value)
  })

  return {
    stats,
    spaceList,
    filterForm,
    currentPage,
    pageSize,
    buildingChoices,
    buildingOptions,
    floorOptions,
    filteredList,
    total,
    paginatedList,
    loadData,
    updateStats,
  }
}
