import { onBeforeUnmount, ref } from 'vue'
import type { Coordinate } from '@/assets/geo'
import { communityKey, type MapElder } from '@/utils/mapStatistics'
import { validPosition, type LocalRegion } from '@/utils/regionIndex'
import type { useAmapInstance } from './useAmapInstance'

export function useAmapPoints(
  amap: ReturnType<typeof useAmapInstance>,
  onSelectElder: (elder: MapElder, community: string, position: Coordinate) => void,
) {
  const locating = ref(false)
  const unlocated = ref(0)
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
        amap.geocoder.getLocation(region.prefix + detail, (status: string, result: any) => {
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

  async function render(region: LocalRegion, elders: MapElder[], details: Map<number, string>) {
    destroy()
    const { map, AMap } = amap
    if (!map || !AMap || !elders.length) return
    active = new AbortController()
    const { signal } = active
    const current = () => !signal.aborted && amap.map === map
    const groups = new Map<string, MapElder[]>()
    for (const elder of elders) {
      const detail = details.get(elder.id) ?? ''
      const key = communityKey(detail) || detail
      if (!key || /^(未知|不详|暂无|未填写|地址未填写|无|[-—]+)$/.test(key)) {
        unlocated.value++
        continue
      }
      const group = groups.get(key) ?? []
      group.push(elder)
      groups.set(key, group)
    }
    const pending = groups.entries()
    async function worker() {
      while (current()) {
        const next = pending.next()
        if (next.done) return
        const [key, group] = next.value
        const center = await geocode(region, key, signal)
        if (!current()) return
        if (!center) {
          unlocated.value += group.length
          continue
        }
        const markers = group.map((elder, index) => {
          const color = elder.gender?.toUpperCase() === 'FEMALE' ? '#ff5c7c' : '#4f8cff'
          const content = document.createElement('span')
          content.className = 'map-elder-dot'
          content.style.cssText =
            'display:block;width:11px;height:11px;border-radius:50%;border:1.5px solid #eaf9ff;background:' +
            color +
            ';box-shadow:0 0 10px ' +
            color
          const angle = (2 * Math.PI * index) / group.length - Math.PI / 2
          const radius = group.length === 1 ? 0 : Math.min(32, 12 + group.length)
          const marker = new AMap.Marker({
            position: center,
            anchor: 'center',
            content,
            offset: new AMap.Pixel(Math.cos(angle) * radius, Math.sin(angle) * radius),
            zIndex: 140,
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
      }
    }
    locating.value = true
    try {
      await Promise.all(Array.from({ length: Math.min(3, groups.size) }, worker))
    } finally {
      if (current()) locating.value = false
    }
  }

  onBeforeUnmount(destroy)
  return { locating, unlocated, render, destroy }
}
