// @vitest-environment happy-dom

import { createApp, defineComponent, nextTick, onBeforeUnmount, ref } from 'vue'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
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
    constructor(public options: any) {}
    getLocation = vi.fn((address: string, callback: (status: string, result: any) => void) => {
      callback('complete', {
        geocodes: [{ adcode: '360102', location: { lng: 115.9, lat: 28.7 } }],
      })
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
    Polygon: OverlayMock,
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

const region = {
  node: {
    adcode: '360102',
    name: '东湖区',
    level: 'district',
    center: [115.9, 28.7],
    bounds: [115.85, 28.6, 115.96, 28.8],
    parent: '360100',
    children: [],
    hasChildren: false,
  },
  feature: {
    type: 'Feature',
    properties: { adcode: 360102, name: '东湖区' },
    geometry: {
      type: 'Polygon',
      coordinates: [
        [
          [115.85, 28.6],
          [115.96, 28.6],
          [115.96, 28.8],
          [115.85, 28.8],
          [115.85, 28.6],
        ],
      ],
    },
  },
  prefix: '江西省南昌市东湖区',
} satisfies import('@/utils/regionIndex').LocalRegion

beforeEach(() => vi.stubEnv('VITE_AMAP_KEY', 'test-key'))
afterEach(() => {
  vi.unstubAllEnvs()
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

    expect(await instance.ensure(region, { center: [120.1, 30.2], zoom: 9 })).toBe(true)
    maps[0].center = [116.4, 39.9]
    maps[0].zoom = 15
    const view = instance.getView()
    expect(view).toEqual({ center: [116.4, 39.9], zoom: 15 })
    instance.destroy()
    expect(await instance.ensure(region, view)).toBe(true)
    expect(maps[1].center).toEqual([116.4, 39.9])
    expect(maps[1].zoom).toBe(15)
    expect(maps[1].setFitView).not.toHaveBeenCalled()
    expect(maps[1].added[0].options.path).toEqual(region.feature.geometry.coordinates)

    app.unmount()
    expect(maps[1].destroy).toHaveBeenCalledOnce()
    expect(instance.map).toBeNull()
  })

  async function mount(api: ReturnType<typeof createMapApi>['api']) {
    mockAmapLoad.mockResolvedValue(api as any)
    let instance!: ReturnType<typeof useAmapInstance>
    let points!: ReturnType<typeof useAmapPoints>
    const app = createApp({
      setup() {
        instance = useAmapInstance(ref(document.createElement('div')), ref(false))
        points = useAmapPoints(instance, vi.fn())
        onBeforeUnmount(instance.destroy)
        return () => null
      },
    })
    app.mount(document.createElement('div'))
    await instance.ensure(region)
    return { app, instance, points }
  }

  it('空区域始终按边界定位，替换和清空点位不改变视野或移除边界', async () => {
    const { api, maps } = createMapApi()
    const { app, instance, points } = await mount(api)
    const map = maps[0]
    const outline = map.added[0]
    await points.render(region, [], new Map())
    expect(map.setFitView).toHaveBeenCalledWith([outline], true, expect.any(Array), 18)
    expect(instance.geocoder.options.city).toBe('360102')
    expect(instance.geocoder.getLocation).not.toHaveBeenCalled()
    await points.render(region, [elder(1)], new Map([[1, '甲小区']]))
    expect(instance.geocoder.getLocation).toHaveBeenCalledWith(
      '江西省南昌市东湖区甲小区',
      expect.any(Function),
    )
    expect(map.added).toHaveLength(3)
    expect(map.setFitView).toHaveBeenCalledOnce()
    expect(map.handlers.size).toBe(0)
    await points.render(region, [elder(2)], new Map([[2, '乙小区']]))
    expect(map.removed).toEqual(map.added.slice(1, 3))
    await points.render(region, [], new Map())
    expect(map.removed).toEqual(map.added.slice(1))
    app.unmount()
    expect(map.destroy).toHaveBeenCalledOnce()
  })

  it('丢弃错误行政区、越界坐标、区县级模糊匹配和失败记录，逐人计数', async () => {
    const { api, maps } = createMapApi()
    const { app, instance, points } = await mount(api)
    const location = { lng: 115.9, lat: 28.7 }
    const responses = [
      { adcode: '360103', location },
      { adcode: 360102, location: { lng: 115, lat: 28 } },
      { location },
      { adcode: 360102, location, level: '区县' },
      null,
      { adcode: 360102, location },
    ]
    instance.geocoder.getLocation.mockImplementation((_a, cb) =>
      cb('complete', { geocodes: [responses.shift()] }),
    )
    const list = Array.from({ length: 8 }, (_, i) => elder(i))
    await points.render(
      region,
      list,
      new Map(list.slice(0, 7).map((e) => [e.id, '小区' + Math.max(1, e.id)])),
    )
    expect(points.unlocated.value).toBe(7)
    expect(maps[0].added).toHaveLength(3)
    expect(maps[0].setFitView).toHaveBeenCalledOnce()
    app.unmount()
  })

  it('地图销毁后丢弃尚未完成的地理编码结果', async () => {
    const { api, maps } = createMapApi()
    const { app, instance, points } = await mount(api)
    let finish!: (status: string, result: any) => void
    instance.geocoder.getLocation.mockImplementation((_a, cb) => {
      finish = cb
    })
    const rendering = points.render(region, [elder(1)], new Map([[1, '甲小区']]))
    await nextTick()
    instance.destroy()
    finish('complete', { geocodes: [{ adcode: 360102, location: { lng: 115.9, lat: 28.7 } }] })
    await rendering
    expect(maps[0].destroy).toHaveBeenCalledOnce()
    expect(maps[0].added).toHaveLength(1)
    app.unmount()
  })
})
