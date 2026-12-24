import { ref, shallowRef, type Ref } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'

import { containsPosition, polygons, type LocalRegion } from '@/utils/regionIndex'
import type { Bounds, Coordinate } from '@/assets/geo'

export interface MapView {
  center: Coordinate
  zoom: number
}

const PLUGINS = ['AMap.Geocoder', 'AMap.InfoWindow', 'AMap.Text']
const VIEW_EVENTS = ['complete', 'mapmove', 'moveend', 'zoomchange', 'zoomend', 'resize']

export function useAmapInstance(
  element: Ref<HTMLDivElement | null>,
  isSatellite: Ref<boolean>,
  onSelectRegion?: (region: LocalRegion) => void,
) {
  const error = ref('')
  const viewport = shallowRef<Bounds | null>(null)
  let AMap: any = null
  let map: any = null
  let satelliteLayer: any = null
  const geocoders = new Map<string, any>()
  let infoWindow: any = null
  let lifecycleGeneration = 0
  let outlines: any[] = []
  let selected: LocalRegion | null = null
  let nearby: LocalRegion[] = []
  let viewportFrame: number | null = null

  function updateViewport() {
    viewportFrame = null
    const bounds = map?.getBounds()
    const sw = bounds?.getSouthWest()
    const ne = bounds?.getNorthEast()
    if (!sw || !ne) return
    const next: Bounds = [sw.lng, sw.lat, ne.lng, ne.lat]
    if (next.every(Number.isFinite) && next.some((value, i) => value !== viewport.value?.[i])) {
      viewport.value = next
    }
  }

  function scheduleViewportUpdate() {
    if (viewportFrame === null) viewportFrame = requestAnimationFrame(updateViewport)
  }

  function selectAtContextMenu(event: MouseEvent) {
    if (event.button !== 2 || !map || !element.value || !nearby.length || !onSelectRegion) return
    const rect = element.value.getBoundingClientRect()
    const position = map.containerToLngLat(
      new AMap.Pixel(event.clientX - rect.left, event.clientY - rect.top),
    )
    if (!position) return
    const point: Coordinate = [position.lng, position.lat]
    if (selected && containsPosition(selected, point)) return
    const target = nearby.find((region) => containsPosition(region, point))
    if (target) {
      event.preventDefault()
      onSelectRegion(target)
    }
  }

  function showRegion(region: LocalRegion, neighbors: LocalRegion[], fit: boolean, animate: boolean) {
    selected = region
    nearby = neighbors
    if (outlines.length) map.remove(outlines)
    const makeOutlines = (area: LocalRegion, active: boolean) =>
      polygons(area.feature).map(
        (path) =>
          new AMap.Polygon({
            path,
            strokeColor: active ? '#00dcff' : '#8bc0d9',
            strokeWeight: active ? 3 : 1,
            strokeOpacity: active ? 0.96 : 0.5,
            fillColor: '#009dce',
            fillOpacity: active ? 0.09 : 0,
            bubble: true,
            zIndex: active ? 50 : 45,
          }),
      )
    const activeOutlines = makeOutlines(region, true)
    outlines = [...activeOutlines, ...neighbors.flatMap((neighbor) => makeOutlines(neighbor, false))]
    map.add(outlines)
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    if (fit) {
      const margin =
        neighbors.length && element.value
          ? Math.round(Math.min(element.value.clientWidth, element.value.clientHeight) * 0.1)
          : 0
      map.setFitView(
        activeOutlines,
        !animate || reducedMotion,
        [54, 40, 64, 40].map((padding) => padding + margin),
        18,
      )
    }
    scheduleViewportUpdate()
  }

  async function ensure(
    region: LocalRegion,
    view?: MapView,
    neighbors: LocalRegion[] = [],
  ): Promise<boolean> {
    if (map) {
      closeInfo()
      showRegion(region, neighbors, true, true)
      return true
    }
    if (!element.value) return false
    const generation = ++lifecycleGeneration
    error.value = ''
    const env = import.meta.env as unknown as Record<string, string | undefined>
    const key = env.VITE_AMAP_KEY || ''
    if (!key) {
      error.value = '未配置高德地图 Key（frontend/.env.local 的 VITE_AMAP_KEY）'
      return false
    }
    ;(window as any)._AMapSecurityConfig = { securityJsCode: env.VITE_AMAP_SECURITY_CODE || '' }
    try {
      AMap ??= await AMapLoader.load({ key, version: '2.0', plugins: PLUGINS })
    } catch {
      if (generation !== lifecycleGeneration) return false
      error.value = '高德地图脚本加载失败，请检查网络或 Key 配置'
      return false
    }
    if (generation !== lifecycleGeneration || !element.value) return false
    const { node } = region
    const [west, south, east, north] = node.bounds
    map = new AMap.Map(element.value, {
      zoom: view?.zoom ?? 12,
      center: view?.center ?? [(west + east) / 2, (south + north) / 2],
      viewMode: '2D',
      resizeEnable: true,
      mapStyle: isSatellite.value ? 'amap://styles/darkblue' : 'amap://styles/normal',
    })
    for (const event of VIEW_EVENTS) map.on(event, scheduleViewportUpdate)
    showRegion(region, neighbors, !view, false)
    satelliteLayer = new AMap.TileLayer.Satellite()
    satelliteLayer.setMap(isSatellite.value ? map : null)
    infoWindow = new AMap.InfoWindow({ autoMove: false, offset: new AMap.Pixel(0, -16) })
    return true
  }

  function setSatellite(enabled: boolean) {
    if (!map || !satelliteLayer) return
    satelliteLayer.setMap(enabled ? map : null)
    map.setMapStyle?.(enabled ? 'amap://styles/darkblue' : 'amap://styles/normal')
  }

  function getView(): { center: [number, number]; zoom: number } | undefined {
    if (!map) return undefined
    const center = map.getCenter?.()
    const zoom = map.getZoom?.()
    return center && typeof zoom === 'number'
      ? { center: [center.lng, center.lat], zoom }
      : undefined
  }

  function openInfo(content: HTMLElement, position: [number, number]) {
    infoWindow?.setContent(content)
    infoWindow?.open(map, position)
  }

  function closeInfo() {
    infoWindow?.close?.()
  }

  function geocoderFor(adcode: string) {
    if (!geocoders.has(adcode)) {
      geocoders.set(adcode, new AMap.Geocoder({ city: adcode, citylimit: true }))
    }
    return geocoders.get(adcode)
  }

  function destroy() {
    lifecycleGeneration += 1
    if (viewportFrame !== null) cancelAnimationFrame(viewportFrame)
    viewportFrame = null
    viewport.value = null
    try {
      for (const event of VIEW_EVENTS) map?.off(event, scheduleViewportUpdate)
      infoWindow?.close?.()
      map?.clearMap?.()
      map?.destroy?.()
    } catch {
      // The map may already have been released during view teardown.
    }
    map = null
    satelliteLayer = null
    geocoders.clear()
    outlines = []
    selected = null
    nearby = []
    infoWindow = null
  }

  return {
    error,
    viewport,
    ensure,
    setSatellite,
    getView,
    openInfo,
    closeInfo,
    geocoderFor,
    selectAtContextMenu,
    destroy,
    get map() {
      return map
    },
    get AMap() {
      return AMap
    },
  }
}
