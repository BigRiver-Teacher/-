import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

// keep-alive 中仅响应当前档案页，避免其他页面携带的 elderId 触发后台请求。
export function useElderHistory(reload: () => void) {
  const route = useRoute()
  const router = useRouter()
  const path = route.path
  const elderId = computed(() => {
    const raw = route.query.elderId
    if (raw === undefined) return undefined
    return typeof raw === 'string' && Number.isSafeInteger(Number(raw)) && Number(raw) > 0
      ? Number(raw)
      : 0
  })
  watch([() => route.path, elderId], () => {
    if (route.path === path) reload()
  })
  return { elderId, showAll: () => router.push({ path }) }
}

// 历史页面的图表和筛选依赖完整记录，按稳定排序逐页读取，避免固定上限截断。
export async function loadHistory<T extends { id: number; elderId?: number }>(
  fetchPage: (params: { page: number; size: number; elderId?: number }) => Promise<{
    data: { data: { list: T[]; total: number } }
  }>,
  elderId: number | undefined,
  stale: () => boolean,
) {
  const records = new Map<number, T>()
  for (let page = 1; ; page++) {
    const { data } = await fetchPage({ page, size: 500, elderId })
    if (stale()) return []
    const previous = records.size
    for (const row of data.data.list) records.set(row.id, row)
    if (previous === records.size || records.size >= data.data.total) break
  }
  return [...records.values()].filter(row => elderId === undefined || row.elderId === elderId)
}
