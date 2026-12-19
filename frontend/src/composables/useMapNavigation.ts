import { computed, ref } from 'vue'
import type { MapLevel } from '@/components/screen3d/mapScene'

export interface RegionNode {
  name: string
  keyword: string
}

export function useMapNavigation() {
  const nodes = ref<RegionNode[]>([{ name: '中国', keyword: '' }])
  const activeCommunity = ref('')
  const isSatellite = ref(true)

  const viewLevel = computed(() => nodes.value.length - 1)
  const currentRegionName = computed(() => activeCommunity.value || nodes.value[viewLevel.value].name)
  const isAmapLevel = computed(() => viewLevel.value >= 3)
  const sceneLevel = computed<MapLevel>(() =>
    viewLevel.value === 0 ? 'country' : viewLevel.value === 1 ? 'province' : 'city',
  )

  function jumpTo(index: number): boolean {
    if (index >= nodes.value.length - 1) return false
    nodes.value = nodes.value.slice(0, index + 1)
    return true
  }

  function goUp(): boolean {
    if (nodes.value.length <= 1) return false
    nodes.value = nodes.value.slice(0, -1)
    return true
  }

  return {
    nodes,
    activeCommunity,
    isSatellite,
    viewLevel,
    currentRegionName,
    isAmapLevel,
    sceneLevel,
    jumpTo,
    goUp,
  }
}
