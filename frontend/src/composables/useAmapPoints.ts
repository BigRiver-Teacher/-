import { onBeforeUnmount, ref, type Ref } from 'vue'
import { communityKey, communityShort, type MapElder } from '@/utils/mapStatistics'

interface AmapHandle {
  readonly map: any
  readonly AMap: any
  readonly geocoder: any
}

export function useAmapPoints(
  amap: AmapHandle,
  elders: Ref<MapElder[]>,
  currentElders: Ref<MapElder[]>,
  onSelectElder: (elder: MapElder, community: string, position: [number, number]) => void,
) {
  const geoHint = ref('')
  const emptyHint = ref(false)
  const visibleElders = ref<MapElder[]>([])
  const geocodeCache = new Map<string, [number, number]>()
  const elderPositions = new Map<number, [number, number]>()
  let overlays: any[] = []
  let viewportHandler: (() => void) | null = null
  let generation = 0
  let ownerUnmounted = false

  async function render(fitView = true) {
    const map = amap.map
    const AMap = amap.AMap
    if (!map || !AMap) return
    const currentGeneration = ++generation
    if (!elders.value.length) {
      emptyHint.value = true
      geoHint.value = ''
      visibleElders.value = []
      clearOverlays(map)
      return
    }
    emptyHint.value = false
    const drilledIds = new Set(currentElders.value.map((elder) => elder.id))
    const groups = new Map<string, MapElder[]>()
    elders.value.forEach((elder) => {
      const key = communityKey(elder.address) || '地址未填写'
      const group = groups.get(key) || []
      group.push(elder)
      groups.set(key, group)
    })
    const nextOverlays: any[] = []
    const drilledOverlays: any[] = []
    const nextPositions = new Map<number, [number, number]>()
    const resolved = await Promise.all([...groups.entries()].map(async ([key, group]) => {
      const center = await geocode(key)
      return center ? { key, group, center } : null
    }))
    if (ownerUnmounted || currentGeneration !== generation || amap.map !== map) return
    resolved.forEach((item) => {
      if (!item) return
      const { key, group, center } = item
      const offsets = ringOffsets(group.length)
      const drilled = group.some((elder) => drilledIds.has(elder.id))
      group.forEach((elder, index) => {
        nextPositions.set(elder.id, center)
        const color = (elder.gender || '').toUpperCase() === 'FEMALE' ? '#ff5c7c' : '#4f8cff'
        const content = document.createElement('span')
        content.style.cssText = `display:block;width:11px;height:11px;border-radius:50%;border:1.5px solid #eaf9ff;background:${color};box-shadow:0 0 10px ${color}`
        const marker = new AMap.Marker({
          position: center,
          anchor: 'center',
          offset: new AMap.Pixel(offsets[index][0], offsets[index][1]),
          zIndex: 140,
          cursor: 'pointer',
          bubble: true,
          content,
        })
        marker.on('click', () => onSelectElder(elder, key, center))
        nextOverlays.push(marker)
        if (drilled) drilledOverlays.push(marker)
      })
      const label = new AMap.Text({
        text: communityShort(key) || key,
        position: center,
        anchor: 'bottom-center',
        zIndex: 130,
        style: {
          padding: '1px 6px',
          borderRadius: '4px',
          border: '1px solid rgba(56,225,255,0.3)',
          backgroundColor: 'rgba(4,12,26,0.66)',
          color: '#bcd9f5',
          fontSize: '11px',
          whiteSpace: 'nowrap',
        },
      })
      nextOverlays.push(label)
      if (drilled) drilledOverlays.push(label)
    })
    if (ownerUnmounted || currentGeneration !== generation || amap.map !== map) return
    if (!nextOverlays.length) {
      geoHint.value = '地址解析失败，暂无法在地图上定位'
      visibleElders.value = []
      clearOverlays(map)
      return
    }
    geoHint.value = ''
    clearOverlays(map)
    overlays = nextOverlays
    nextPositions.forEach((position, id) => elderPositions.set(id, position))
    map.add(overlays)
    const fitTargets = drilledOverlays.length ? drilledOverlays : overlays
    if (fitView && fitTargets.length) map.setFitView(fitTargets, false, [64, 64, 80, 80], 16)
    bindViewportListener(map)
    updateVisibleElders()
  }

  function clearOverlays(map: any) {
    if (overlays.length) {
      try {
        map.remove(overlays)
      } catch {
        // An overlay may already have been released with its map.
      }
    }
    overlays = []
    elderPositions.clear()
  }

  function geocode(address: string): Promise<[number, number] | null> {
    if (!address) return Promise.resolve(null)
    const cached = geocodeCache.get(address)
    if (cached) return Promise.resolve(cached)
    const geocoder = amap.geocoder
    if (!geocoder) return Promise.resolve(null)
    return new Promise((resolve) => {
      geocoder.getLocation(address, (status: string, result: any) => {
        const location = result?.geocodes?.[0]?.location
        if (status === 'complete' && location) {
          const position: [number, number] = [location.lng, location.lat]
          geocodeCache.set(address, position)
          resolve(position)
        } else {
          resolve(null)
        }
      })
    })
  }

  function bindViewportListener(map: any) {
    if (viewportHandler) return
    viewportHandler = updateVisibleElders
    map.on('moveend', viewportHandler)
    map.on('zoomend', viewportHandler)
  }

  function updateVisibleElders() {
    const bounds = amap.map?.getBounds?.()
    if (!bounds) return
    const sw = bounds.getSouthWest()
    const ne = bounds.getNorthEast()
    const minLng = Math.min(sw.lng, ne.lng)
    const maxLng = Math.max(sw.lng, ne.lng)
    const minLat = Math.min(sw.lat, ne.lat)
    const maxLat = Math.max(sw.lat, ne.lat)
    visibleElders.value = elders.value.filter((elder) => {
      const position = elderPositions.get(elder.id)
      return Boolean(position && position[0] >= minLng && position[0] <= maxLng &&
        position[1] >= minLat && position[1] <= maxLat)
    })
  }

  function destroy() {
    generation += 1
    const map = amap.map
    if (map && viewportHandler) {
      map.off('moveend', viewportHandler)
      map.off('zoomend', viewportHandler)
    }
    viewportHandler = null
    if (map) clearOverlays(map)
    visibleElders.value = []
    geoHint.value = ''
    emptyHint.value = false
  }

  function dispose() {
    ownerUnmounted = true
    destroy()
  }

  function ringOffsets(count: number): Array<[number, number]> {
    if (count <= 1) return [[0, 0]]
    const radius = count <= 4 ? 16 : count <= 8 ? 24 : 32
    return Array.from({ length: count }, (_, index) => {
      const angle = (Math.PI * 2 * index) / count - Math.PI / 2
      return [Math.cos(angle) * radius, Math.sin(angle) * radius] as [number, number]
    })
  }

  onBeforeUnmount(dispose)
  return { geoHint, emptyHint, visibleElders, render, destroy, dispose }
}
