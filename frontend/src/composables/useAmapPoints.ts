import { computed, onBeforeUnmount, ref, shallowRef, triggerRef } from 'vue'
import type { Coordinate } from '@/assets/geo'
import { communityKey, type MapElder } from '@/utils/mapStatistics'
import { validPosition, type LocalRegion } from '@/utils/regionIndex'
import type { useAmapInstance } from './useAmapInstance'

interface RegionalElders {
  region: LocalRegion
  elders: MapElder[]
}

export function useAmapPoints(
  amap: ReturnType<typeof useAmapInstance>,
  onSelectElder: (elder: MapElder, community: string, position: Coordinate) => void,
) {
  const locating = ref(false)
  const unlocated = ref(0)
  const located = shallowRef<{ position: Coordinate; elders: MapElder[] }[]>([])
  const visibleElders = computed<MapElder[]>((previous) => {
    const bounds = amap.viewport.value
    if (!bounds) return []
    const [west, south, east, north] = bounds
    const next = located.value.flatMap(({ position: [lng, lat], elders }) => {
      const insideLongitude = west <= east ? lng >= west && lng <= east : lng >= west || lng <= east
      return insideLongitude && lat >= south && lat <= north ? elders : []
    })
    // 相机在同一批点位上移动时，侧栏无需重复计算图表。
    return previous?.length === next.length && next.every((elder, i) => elder === previous[i])
      ? previous
      : next
  })
  const cache = new Map<string, Coordinate>()
  let overlays: any[] = []
  let active: AbortController | null = null

  function destroy() {
    active?.abort()
    active = null
    if (overlays.length) {
      amap.closeInfo()
      amap.map?.remove(overlays)
    }
    overlays = []
    located.value = []
    unlocated.value = 0
    locating.value = false
  }

  function geocode(
    region: LocalRegion,
    detail: string,
    signal: AbortSignal,
  ): Promise<Coordinate | null> {
    const key = region.node.adcode + '/' + detail
    const cached = cache.get(key)
    if (cached) return Promise.resolve(cached)
    return new Promise((resolve) => {
      function finish(position: Coordinate | null) {
        if (done) return
        done = true
        clearTimeout(timeout)
        signal.removeEventListener('abort', cancel)
        if (position) cache.set(key, position)
        resolve(position)
      }
      let done = false
      const cancel = () => finish(null)
      const timeout = setTimeout(cancel, 8000)
      signal.addEventListener('abort', cancel, { once: true })
      try {
        amap.geocoderFor(region.node.adcode).getLocation(region.prefix + detail, (status: string, result: any) => {
          if (done) return
          const hit = result?.geocodes?.[0]
          const point: Coordinate = [hit?.location?.lng, hit?.location?.lat]
          // AMap can resolve an unknown street to the administrative centre.
          if (
            status !== 'complete' ||
            ['国家', '省', '市', '区县', '区', '县'].includes(hit?.level) ||
            !validPosition(region, hit?.adcode, point)
          )
            return cancel()
          finish(point)
        })
      } catch {
        cancel()
      }
    })
  }

  async function render(
    region: LocalRegion,
    elders: MapElder[],
    details: Map<number, string>,
    nearby: RegionalElders[] = [],
  ) {
    destroy()
    const { map, AMap } = amap
    if (!map || !AMap) return
    active = new AbortController()
    const { signal } = active
    const current = () => !signal.aborted && amap.map === map
    const communities: { area: LocalRegion; key: string; elders: MapElder[] }[] = []
    for (const { region: area, elders: residents } of [{ region, elders }, ...nearby]) {
      const groups = new Map<string, MapElder[]>()
      for (const elder of residents) {
        const detail = details.get(elder.id) ?? ''
        const key = communityKey(detail) || detail
        if (!key || /^(未知|不详|暂无|未填写|地址未填写|无|[-—]+)$/.test(key)) {
          if (area === region) unlocated.value++
          continue
        }
        const group = groups.get(key) ?? []
        group.push(elder)
        groups.set(key, group)
      }
      for (const [key, elders] of groups) communities.push({ area, key, elders })
    }
    const pending = communities.values()
    async function worker() {
      while (current()) {
        const next = pending.next()
        if (next.done) return
        const { area, key, elders: group } = next.value
        const activeRegion = area === region
        const center = await geocode(area, key, signal)
        if (!current()) return
        if (!center) {
          if (activeRegion) unlocated.value += group.length
          continue
        }
        const markers = group.map((elder, index) => {
          const color = elder.gender?.toUpperCase() === 'FEMALE' ? '#ff5c7c' : '#4f8cff'
          const content = document.createElement('span')
          content.className = 'map-elder-dot'
          content.dataset.region = area.node.adcode
          content.style.cssText =
            'display:block;width:11px;height:11px;border-radius:50%;border:1.5px solid #eaf9ff;background:' +
            color +
            ';box-shadow:0 0 10px ' +
            color
          if (!activeRegion) content.style.opacity = '0.72'
          const angle = (2 * Math.PI * index) / group.length - Math.PI / 2
          const radius = group.length === 1 ? 0 : Math.min(32, 12 + group.length)
          const marker = new AMap.Marker({
            position: center,
            anchor: 'center',
            content,
            offset: new AMap.Pixel(Math.cos(angle) * radius, Math.sin(angle) * radius),
            zIndex: activeRegion ? 140 : 120,
            cursor: 'pointer',
            bubble: true,
          })
          marker.on('click', () => {
            if (current()) onSelectElder(elder, key, center)
          })
          return marker
        })
        markers.push(
          new AMap.Text({
            text: key,
            position: center,
            anchor: 'bottom-center',
            zIndex: 130,
            bubble: true,
            style: {
              padding: '1px 6px',
              borderRadius: '4px',
              border: '1px solid rgba(56,225,255,0.3)',
              backgroundColor: 'rgba(4,12,26,0.66)',
              color: '#bcd9f5',
              fontSize: '11px',
              whiteSpace: 'nowrap',
            },
          }),
        )
        overlays.push(...markers)
        map.add(markers)
        located.value.push({ position: center, elders: group })
        triggerRef(located)
      }
    }
    locating.value = true
    try {
      await Promise.all(Array.from({ length: Math.min(3, communities.length) }, worker))
    } finally {
      if (current()) locating.value = false
    }
  }

  onBeforeUnmount(destroy)
  return { locating, unlocated, visibleElders, render, destroy }
}
