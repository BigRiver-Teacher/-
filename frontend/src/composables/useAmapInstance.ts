import { ref, type Ref } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'

import { polygons, type LocalRegion } from '@/utils/regionIndex'
import type { Coordinate } from '@/assets/geo'

export interface MapView {
  center: Coordinate
  zoom: number
}

const PLUGINS = ['AMap.Geocoder', 'AMap.InfoWindow', 'AMap.Text']

export function useAmapInstance(element: Ref<HTMLDivElement | null>, isSatellite: Ref<boolean>) {
  const error = ref('')
  let AMap: any = null
  let map: any = null
  let satelliteLayer: any = null
  let geocoder: any = null
  let infoWindow: any = null
  let lifecycleGeneration = 0

  async function ensure(region: LocalRegion, view?: MapView): Promise<boolean> {
    if (map) return true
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
    const { node, feature } = region
    const [west, south, east, north] = node.bounds
    map = new AMap.Map(element.value, {
      zoom: view?.zoom ?? 12,
      center: view?.center ?? [(west + east) / 2, (south + north) / 2],
      viewMode: '2D',
      mapStyle: isSatellite.value ? 'amap://styles/darkblue' : 'amap://styles/normal',
    })
    const outlines = polygons(feature).map(
      (path) =>
        new AMap.Polygon({
          path,
          strokeColor: '#00dcff',
          strokeWeight: 3,
          strokeOpacity: 0.96,
          fillColor: '#009dce',
          fillOpacity: 0.09,
          bubble: true,
          zIndex: 50,
        }),
    )
    map.add(outlines)
    if (!view) map.setFitView(outlines, true, [54, 40, 64, 40], 18)
    satelliteLayer = new AMap.TileLayer.Satellite()
    satelliteLayer.setMap(isSatellite.value ? map : null)
    geocoder = new AMap.Geocoder({ city: node.adcode, citylimit: true })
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

  function destroy() {
    lifecycleGeneration += 1
    try {
      infoWindow?.close?.()
      map?.clearMap?.()
      map?.destroy?.()
    } catch {
      // The map may already have been released during view teardown.
    }
    map = null
    satelliteLayer = null
    geocoder = null
    infoWindow = null
  }

  return {
    error,
    ensure,
    setSatellite,
    getView,
    openInfo,
    closeInfo,
    destroy,
    get map() {
      return map
    },
    get AMap() {
      return AMap
    },
    get geocoder() {
      return geocoder
    },
  }
}
