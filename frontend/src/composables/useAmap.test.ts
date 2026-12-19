// @vitest-environment happy-dom

import { createApp, defineComponent, nextTick, onBeforeUnmount, ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import AMapLoader from '@amap/amap-jsapi-loader'
import { useAmapInstance } from './useAmapInstance'
import { useAmapPoints } from './useAmapPoints'
import type { MapElder } from '@/utils/mapStatistics'

vi.mock('@amap/amap-jsapi-loader', () => ({ default: { load: vi.fn() } }))

const mockAmapLoad = vi.mocked(AMapLoader.load)

function createMapApi() {
  const maps: any[] = []
  class MapMock {
    center: [number, number]
    zoom: number
    added: any[] = []
    removed: any[] = []
    handlers = new Map<string, Set<() => void>>()
    destroy = vi.fn()
    clearMap = vi.fn()
    setLimitBounds = vi.fn()
    setMapStyle = vi.fn()
    setFitView = vi.fn()
    constructor(_element: HTMLElement, options: any) {
      this.center = options.center
      this.zoom = options.zoom
      maps.push(this)
    }
    getCenter() {
      return { lng: this.center[0], lat: this.center[1] }
    }
    getZoom() {
      return this.zoom
    }
    getBounds() {
      return {
        getSouthWest: () => ({ lng: 114, lat: 27 }),
        getNorthEast: () => ({ lng: 117, lat: 30 }),
      }
    }
    add(overlays: any[]) {
      this.added.push(...overlays)
    }
    remove(overlays: any[]) {
      this.removed.push(...overlays)
    }
    on(name: string, handler: () => void) {
      const handlers = this.handlers.get(name) ?? new Set()
      handlers.add(handler)
      this.handlers.set(name, handlers)
    }
    off(name: string, handler: () => void) {
      this.handlers.get(name)?.delete(handler)
    }
  }
  class OverlayMock {
    on = vi.fn()
    constructor(public options: any) {}
  }
  class GeocoderMock {
    getLocation = vi.fn((address: string, callback: (status: string, result: any) => void) => {
      callback('complete', { geocodes: [{ location: { lng: 115.8, lat: 28.7 } }] })
    })
  }
  class SatelliteMock {
    setMap = vi.fn()
  }
  class InfoWindowMock {
    setContent = vi.fn()
    open = vi.fn()
    close = vi.fn()
  }
  const api = {
    Map: MapMock,
    Marker: OverlayMock,
    Text: OverlayMock,
    Pixel: class {
      constructor(
        public x: number,
        public y: number,
      ) {}
    },
    LngLat: class {
      constructor(
        public lng: number,
        public lat: number,
      ) {}
    },
    Bounds: class {
      constructor(
        public sw: any,
        public ne: any,
      ) {}
    },
    TileLayer: { Satellite: SatelliteMock },
    Geocoder: GeocoderMock,
    InfoWindow: InfoWindowMock,
  }
  return { api, maps }
}

function elder(id: number, address = '南昌市东湖区甲小区'): MapElder {
  return {
    id,
    name: `老人${id}`,
    age: 80,
    gender: 'FEMALE',
    address,
    residenceType: '',
    remark: '',
    experts: [],
    caregivers: [],
  }
}

afterEach(() => {
  vi.clearAllMocks()
  mockAmapLoad.mockReset()
})

describe('高德地图 composables', () => {
  it('恢复下钻区域的中心和缩放，并在卸载时销毁地图', async () => {
    const { api, maps } = createMapApi()
    mockAmapLoad.mockResolvedValue(api as any)
    let instance!: ReturnType<typeof useAmapInstance>
    const app = createApp(
      defineComponent({
        setup() {
          instance = useAmapInstance(ref(document.createElement('div')), ref(false))
          onBeforeUnmount(instance.destroy)
          return () => null
        },
      }),
    )
    app.mount(document.createElement('div'))

    expect(await instance.ensure({ center: [120.1, 30.2], zoom: 9 })).toBe(true)
    maps[0].center = [116.4, 39.9]
    maps[0].zoom = 15
    const view = instance.getView()
    expect(view).toEqual({ center: [116.4, 39.9], zoom: 15 })
    instance.destroy()
    expect(await instance.ensure(view)).toBe(true)
    expect(maps[1].center).toEqual([116.4, 39.9])
    expect(maps[1].zoom).toBe(15)

    app.unmount()
    expect(maps[1].destroy).toHaveBeenCalledOnce()
    expect(instance.map).toBeNull()
  })

  it('替换点位时移除旧覆盖物，并聚焦到已下钻区域', async () => {
    const { api, maps } = createMapApi()
    mockAmapLoad.mockResolvedValue(api as any)
    const elders = ref([elder(1), elder(2, '南昌市西湖区乙小区')])
    const drilled = ref([elder(1)])
    let instance!: ReturnType<typeof useAmapInstance>
    let points!: ReturnType<typeof useAmapPoints>
    const app = createApp(
      defineComponent({
        setup() {
          instance = useAmapInstance(ref(document.createElement('div')), ref(false))
          points = useAmapPoints(instance, elders, drilled, vi.fn())
          return () => null
        },
      }),
    )
    app.mount(document.createElement('div'))
    await instance.ensure()

    await points.render()
    const firstMap = maps[0]
    const oldOverlays = [...firstMap.added]
    expect(points.visibleElders.value.map((item) => item.id)).toEqual([1, 2])

    elders.value = [elder(3, '南昌市东湖区新小区')]
    drilled.value = [elder(3, '南昌市东湖区新小区')]
    await points.render()

    expect(firstMap.removed).toEqual(oldOverlays)
    expect(firstMap.added).toHaveLength(oldOverlays.length + 2)
    expect(firstMap.setFitView).toHaveBeenLastCalledWith(
      firstMap.added.slice(-2),
      false,
      [64, 64, 80, 80],
      16,
    )
    expect(points.visibleElders.value.map((item) => item.id)).toEqual([3])
    expect(firstMap.handlers.get('moveend')?.size).toBe(1)

    app.unmount()
    expect(firstMap.handlers.get('moveend')?.size).toBe(0)
    expect(firstMap.handlers.get('zoomend')?.size).toBe(0)
    expect(firstMap.removed).toHaveLength(oldOverlays.length + 2)
  })

  it('地图销毁后丢弃尚未完成的地理编码结果', async () => {
    const { api, maps } = createMapApi()
    let finishGeocode!: (status: string, result: any) => void
    api.Geocoder = class {
      getLocation = vi.fn((_address: string, callback: typeof finishGeocode) => {
        finishGeocode = callback
      })
    } as any
    mockAmapLoad.mockResolvedValue(api as any)
    const elders = ref([elder(1)])
    let instance!: ReturnType<typeof useAmapInstance>
    let points!: ReturnType<typeof useAmapPoints>
    const app = createApp(
      defineComponent({
        setup() {
          instance = useAmapInstance(ref(document.createElement('div')), ref(false))
          points = useAmapPoints(instance, elders, ref([]), vi.fn())
          return () => null
        },
      }),
    )
    app.mount(document.createElement('div'))
    await instance.ensure()

    const rendering = points.render()
    await nextTick()
    instance.destroy()
    finishGeocode('complete', { geocodes: [{ location: { lng: 115.8, lat: 28.7 } }] })
    await rendering
    expect(maps[0].destroy).toHaveBeenCalledOnce()
    expect(maps[0].added).toHaveLength(0)
    expect(points.visibleElders.value).toEqual([])
    app.unmount()
  })
})
