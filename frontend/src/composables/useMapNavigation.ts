import { computed, ref, shallowRef } from 'vue'
import {
  loadBoundaries,
  loadDem,
  loadRegions,
  type DemGrid,
  type GeoCollection,
  type RegionNode,
  type Regions,
} from '@/assets/geo'
import { COUNTRY, regionPath, type LocalRegion } from '@/utils/regionIndex'

interface Scene {
  geo: GeoCollection
  dem: DemGrid | null
  level: Exclude<RegionNode['level'], 'district'>
}

export function useMapNavigation() {
  const regions = shallowRef<Regions>({})
  const nodes = shallowRef<RegionNode[]>([])
  const scene = shallowRef<Scene | null>(null)
  const local = shallowRef<LocalRegion | null>(null)
  const nearby = shallowRef<LocalRegion[]>([])
  const current = computed(() => nodes.value.at(-1))
  const choices = computed(() => current.value?.children.map((code) => regions.value[code]) ?? [])
  const isAmapLevel = computed(() => !!local.value)
  const isSatellite = ref(false)
  const loading = ref(false)
  const failure = ref('')
  let request: AbortController | null = null

  function cancel() {
    request?.abort()
    loading.value = false
  }

  // Commit path, data and map mode together, only after boundaries have passed validation.
  async function navigate(adcode: string, openLocal = false) {
    cancel()
    request = new AbortController()
    const { signal } = request
    loading.value = true
    failure.value = ''
    try {
      if (!regions.value[COUNTRY]) {
        const index = await loadRegions(signal)
        signal.throwIfAborted()
        regions.value = index
      }
      const path = regionPath(regions.value, adcode)
      const node = path.at(-1)!
      const district = node.level === 'district'
      const owner = district ? path.at(-2)! : node
      const showLocal = district || (openLocal && !node.hasChildren)
      const [geo, dem] = await Promise.all([
        loadBoundaries(owner, signal),
        showLocal ? null : loadDem(node, signal).catch(() => null),
      ])
      signal.throwIfAborted()
      if (showLocal) {
        const feature = geo.features.find((f) => String(f.properties.adcode) === adcode)
        if (!feature) throw new Error('缺少所选区域轮廓')
        local.value = {
          node,
          feature,
          prefix: path
            .slice(1)
            .map((n) => n.name)
            .join(''),
        }
        const parentPrefix = path
          .slice(1, -1)
          .map((n) => n.name)
          .join('')
        nearby.value = district
          ? geo.features
              .filter((item) => item !== feature)
              .map((item) => {
                const sibling = regions.value[String(item.properties.adcode)]
                return { node: sibling, feature: item, prefix: parentPrefix + sibling.name }
              })
          : []
        scene.value = null
      } else if (node.level !== 'district') {
        scene.value = { geo, dem, level: node.level }
        local.value = null
        nearby.value = []
      }
      nodes.value = path
      return true
    } catch {
      if (!signal.aborted) {
        failure.value = regions.value[COUNTRY] ? '区域边界加载失败' : '行政区索引加载失败'
        request?.abort()
        loading.value = false
      }
      return false
    } finally {
      if (!signal.aborted) loading.value = false
    }
  }

  return {
    regions,
    nodes,
    current,
    choices,
    scene,
    local,
    nearby,
    isAmapLevel,
    isSatellite,
    loading,
    failure,
    navigate,
    cancel,
  }
}
