import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { getDashboardConfig, type DashboardCard } from '@/api/custom'

const defaults = [
  ['m1', '设备总数', 'Monitor', '#409eff'],
  ['m2', '在线设备', 'Connection', '#67c23a'],
  ['m3', '设备绑定率', 'Link', '#409eff'],
  ['m4', '今日告警', 'Warning', '#f56c6c'],
  ['m5', '专家人数', 'StarFilled', '#e6a23c'],
  ['m6', '待处理告警', 'Bell', '#e6a23c'],
].map(([id, name, icon, color]) => ({
  id,
  name,
  icon,
  color,
  visible: id !== 'm6',
  colspan: 1,
  type: '统计',
}))
export function mergeCards(saved: DashboardCard[] = []) {
  const remaining = new Map(defaults.map((c) => [c.id, c]))
  const result: typeof defaults = []
  const aliases: Record<string, string> = { '7': 'm4', '8': 'm2' }
  for (const item of saved || []) {
    if (!item) continue
    const id = aliases[item.id] || item.id,
      base = remaining.get(id)
    if (!base) continue
    result.push({
      ...base,
      name: item.name?.trim() || base.name,
      visible: item.visible !== false,
      color: /^(#[0-9a-f]{6}|rgba?[(][0-9., ]+[)])$/i.test(item.color) ? item.color : base.color,
      colspan: [1, 2, 3, 4].includes(item.colspan) ? item.colspan : 1,
    })
    remaining.delete(id)
  }
  return [...result, ...[...remaining.values()].map((c) => ({ ...c }))]
}
export const useDashboardStore = defineStore('dashboard', () => {
  const cards = ref(mergeCards())
  const visibleCards = computed(() => cards.value.filter((c) => c.visible))
  let revision = 0,
    owner = ''
  function apply(saved: DashboardCard[] = []) {
    revision++
    cards.value = mergeCards(saved)
  }
  async function loadConfig() {
    const token = localStorage.getItem('token') || ''
    if (token !== owner) {
      owner = token
      apply()
    }
    const n = ++revision
    try {
      const { data } = await getDashboardConfig()
      if (n === revision && token === localStorage.getItem('token')) apply(data.data?.cards || [])
      return true
    } catch {
      return false
    }
  }
  return { cards, visibleCards, loadConfig, apply }
})
