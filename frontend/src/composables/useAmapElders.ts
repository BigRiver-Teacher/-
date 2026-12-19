import { onBeforeUnmount, ref, type Ref } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import { communityKey, communityShort, type MapElder } from '@/utils/mapStatistics'

interface UseAmapEldersOptions {
  element: Ref<HTMLDivElement | null>
  elders: Ref<MapElder[]>
  currentElders: Ref<MapElder[]>
  isSatellite: Ref<boolean>
  onSelectElder: (elder: MapElder, community: string, position: [number, number]) => void
}

interface AMapInstance {
  Map: new (element: HTMLElement, options: Record<string, unknown>) => any
  Bounds: new (southWest: unknown, northEast: unknown) => unknown
  LngLat: new (lng: number, lat: number) => unknown
  TileLayer: { Satellite: new () => any }
  Geocoder: new (options: Record<string, unknown>) => any
  InfoWindow: new (options: Record<string, unknown>) => any
  Pixel: new (x: number, y: number) => unknown
  Marker: new (options: Record<string, unknown>) => any
  Text: new (options: Record<string, unknown>) => any
}

const AMAP_PLUGINS = ['AMap.Geocoder', 'AMap.InfoWindow', 'AMap.Text']
const MAP_STYLE_LIGHT = 'amap://styles/normal'
const MAP_STYLE_DARK = 'amap://styles/darkblue'

export function useAmapElders(options: UseAmapEldersOptions) {
  const error = ref('')
  const geoHint = ref('')
  const empty = ref(false)
  const ready = ref(false)
  const initialized = ref(false)
  const visibleElders = ref<MapElder[]>([])
  const geocodeCache = new Map<string, [number, number]>()
  const elderPositions = new Map<number, [number, number]>()
  let AMap: AMapInstance | null = null
  let map: any = null
  let satelliteLayer: any = null
  let geocoder: any = null
  let infoWindow: any = null
  let overlays: any[] = []
  let viewportHandler: (() => void) | null = null
  let generation = 0

  async function ensureMap(view?: { center: [number, number]; zoom: number }): Promise<boolean> {
    if (map) return true
    if (!options.element.value) return false
    const env = import.meta.env as unknown as Record<string, string | undefined>
    const key = env.VITE_AMAP_KEY || ''
    if (!key) {
      error.value = '未配置高德地图 Key（frontend/.env.local 的 VITE_AMAP_KEY）'
      return false
    }
    ;(window as any)._AMapSecurityConfig = { securityJsCode: env.VITE_AMAP_SECURITY_CODE || '' }
    try {
      AMap ??= (await AMapLoader.load({ key, version: '2.0', plugins: AMAP_PLUGINS })) as AMapInstance
    } catch {
      error.value = '高德地图脚本加载失败，请检查网络或 Key 配置'
      return false
    }
    map = new AMap.Map(options.element.value, {
      zoom: view?.zoom ?? 12,
      center: view?.center ?? [115.9, 28.68],
      viewMode: '2D',
      mapStyle: options.isSatellite.value ? MAP_STYLE_DARK : MAP_STYLE_LIGHT,
    })
    map.setLimitBounds(new AMap.Bounds(new AMap.LngLat(73, 3), new AMap.LngLat(136, 54)))
    satelliteLayer = new AMap.TileLayer.Satellite()
    satelliteLayer.setMap(options.isSatellite.value ? map : null)
    geocoder = new AMap.Geocoder({ city: '南昌市' })
    infoWindow = new AMap.InfoWindow({ offset: new AMap.Pixel(0, -16) })
    initialized.value = true
    return true
  }

  async function render(fitView = true): Promise<void> {
    const activeMap = map
    const activeAMap = AMap
    if (!activeMap || !activeAMap) return
    const renderGeneration = ++generation
    const elders = options.elders.value
    if (!elders.length) {
      empty.value = true
      visibleElders.value = []
      return
    }
    empty.value = false
    const drilledIds = new Set(options.currentElders.value.map((elder) => elder.id))
    const groups = new Map<string, MapElder[]>()
    elders.forEach((elder) => {
      const key = communityKey(elder.address) || '地址未填写'
      const group = groups.get(key) || []
      group.push(elder)
      groups.set(key, group)
    })
    const nextOverlays: any[] = []
    const drilledOverlays: any[] = []
    const nextPositions = new Map<number, [number, number]>()
    const resolvedGroups = await Promise.all([...groups.entries()].map(async ([key, group]) => {
      const center = await geocode(key)
      return center ? { key, group, center } : null
    }))
    if (renderGeneration !== generation || map !== activeMap) return
    resolvedGroups.forEach((resolved) => {
      if (!resolved) return
      const { key, group, center } = resolved
      const offsets = ringOffsets(group.length)
      const inDrilled = group.some((elder) => drilledIds.has(elder.id))
      group.forEach((elder, index) => {
        nextPositions.set(elder.id, center)
        const color = (elder.gender || '').toUpperCase() === 'FEMALE' ? '#ff5c7c' : '#4f8cff'
        const marker = new activeAMap.Marker({
          position: center, anchor: 'center',
          offset: new activeAMap.Pixel(offsets[index][0], offsets[index][1]),
          zIndex: 140, cursor: 'pointer', bubble: true,
          content: '<span style="display:block;width:11px;height:11px;border-radius:50%;' +
            'border:1.5px solid #eaf9ff;background:' + color + ';box-shadow:0 0 10px ' + color + '"></span>',
        })
        marker.on('click', () => options.onSelectElder(elder, key, center))
        nextOverlays.push(marker)
        if (inDrilled) drilledOverlays.push(marker)
      })
      const label = new activeAMap.Text({
        text: communityShort(key) || key, position: center, anchor: 'bottom-center', zIndex: 130,
        style: {
          padding: '1px 6px', borderRadius: '4px', border: '1px solid rgba(56,225,255,0.3)',
          backgroundColor: 'rgba(4,12,26,0.66)', color: '#bcd9f5', fontSize: '11px', whiteSpace: 'nowrap',
        },
      })
      nextOverlays.push(label)
      if (inDrilled) drilledOverlays.push(label)
    })
    if (renderGeneration !== generation || map !== activeMap) return
    if (!nextOverlays.length) {
      empty.value = false
      geoHint.value = '地址解析失败，暂无法在地图上定位'
      return
    }
    geoHint.value = ''
    if (overlays.length) activeMap.remove(overlays)
    overlays = nextOverlays
    elderPositions.clear()
    nextPositions.forEach((position, id) => elderPositions.set(id, position))
    activeMap.add(overlays)
    const fitTargets = drilledOverlays.length ? drilledOverlays : overlays
    if (fitView && fitTargets.length) activeMap.setFitView(fitTargets, false, [64, 64, 80, 80], 16)
    bindViewportListener()
    updateVisibleElders()
  }

  function geocode(address: string): Promise<[number, number] | null> {
    if (!address) return Promise.resolve(null)
    const cached = geocodeCache.get(address)
    if (cached) return Promise.resolve(cached)
    const activeGeocoder = geocoder
    if (!activeGeocoder) return Promise.resolve(null)
    return new Promise((resolve) => {
      activeGeocoder.getLocation(address, (status: string, result: any) => {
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

  function bindViewportListener() {
    if (!map || viewportHandler) return
    viewportHandler = updateVisibleElders
    map.on('moveend', viewportHandler)
    map.on('zoomend', viewportHandler)
  }

  function updateVisibleElders() {
    if (!map) return
    const bounds = map.getBounds?.()
    if (!bounds) return
    const southWest = bounds.getSouthWest()
    const northEast = bounds.getNorthEast()
    const minLng = Math.min(southWest.lng, northEast.lng)
    const maxLng = Math.max(southWest.lng, northEast.lng)
    const minLat = Math.min(southWest.lat, northEast.lat)
    const maxLat = Math.max(southWest.lat, northEast.lat)
    visibleElders.value = options.elders.value.filter((elder) => {
      const position = elderPositions.get(elder.id)
      return Boolean(position && position[0] >= minLng && position[0] <= maxLng &&
        position[1] >= minLat && position[1] <= maxLat)
    })
  }

  function setSatellite(enabled: boolean) {
    if (!map || !satelliteLayer || !AMap) return
    satelliteLayer.setMap(enabled ? map : null)
    map.setMapStyle?.(enabled ? MAP_STYLE_DARK : MAP_STYLE_LIGHT)
  }

  function resize() {
    map?.resize?.()
  }

  function getView(): { center: [number, number]; zoom: number } | undefined {
    if (!map) return undefined
    const center = map.getCenter?.()
    const zoom = map.getZoom?.()
    return center && typeof zoom === 'number' ? { center: [center.lng, center.lat], zoom } : undefined
  }

  function destroy() {
    generation += 1
    ready.value = false
    initialized.value = false
    visibleElders.value = []
    elderPositions.clear()
    const activeMap = map
    if (activeMap) {
      try {
        if (viewportHandler) {
          activeMap.off('moveend', viewportHandler)
          activeMap.off('zoomend', viewportHandler)
        }
        infoWindow?.close?.()
        activeMap.clearMap?.()
        activeMap.destroy()
      } catch {
        // AMap may have already released the instance while the view unmounts.
      }
    }
    map = null
    overlays = []
    satelliteLayer = null
    geocoder = null
    infoWindow = null
    viewportHandler = null
  }

  function ringOffsets(count: number): Array<[number, number]> {
    if (count <= 1) return [[0, 0]]
    const radius = count <= 4 ? 16 : count <= 8 ? 24 : 32
    return Array.from({ length: count }, (_, index) => {
      const angle = (Math.PI * 2 * index) / count - Math.PI / 2
      return [Math.cos(angle) * radius, Math.sin(angle) * radius] as [number, number]
    })
  }

  onBeforeUnmount(destroy)

  return { error, geoHint, empty, ready, initialized, visibleElders, ensureMap, render, setSatellite, resize, getView, destroy }
}
