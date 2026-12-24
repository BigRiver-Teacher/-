import { readFileSync } from 'node:fs'
import { afterEach, expect, it, vi } from 'vitest'
import { loadRegions, loadBoundaries } from './index'
import { buildRegionShapes, createProjection, rasterizeRegions } from '@/utils/screenGeo'
import { buildTerrainField } from '@/components/screen3d/terrain'

afterEach(() => vi.unstubAllGlobals())

it('通过运行时加载器遍历全部区域，检查所有边界、地形参数和图像尺寸', async () => {
  vi.stubGlobal('fetch', async (url: string) => new Response(readFileSync('public' + url)))
  const signal = new AbortController().signal
  const regions = await loadRegions(signal)
  const seen = new Set<string>()
  const queue = [regions['100000']]
  for (const node of queue) {
    expect(seen.has(node.adcode)).toBe(false)
    seen.add(node.adcode)
    if (node.level === 'district') continue
    const geo = await loadBoundaries(node, signal)
    expect(geo.features.length).toBeGreaterThan(0)
    const path = 'public/geo/terrain/' + node.adcode
    const meta = JSON.parse(readFileSync(path + '.json', 'utf8'))
    const image = readFileSync(path + '.png')
    expect(meta.adcode).toBe(node.adcode)
    expect(meta.bounds).toEqual(node.bounds)
    expect(meta.width).toBe(image.readUInt32BE(16))
    expect(meta.height).toBe(image.readUInt32BE(20))
    expect(Math.max(meta.width, meta.height)).toBeLessThanOrEqual(2048)
    expect(meta.maxElevation).toBeGreaterThan(meta.minElevation)
    for (const code of node.children) queue.push(regions[code])
  }
  expect(seen.size).toEqual(Object.keys(regions).length)
}, 30000)

it('保留地方南海岛屿和内环，投影采样的统计峰值超过 3000 米', () => {
  const feature = {
    type: 'Feature' as const,
    properties: { adcode: 1, name: '岛屿' },
    geometry: {
      type: 'Polygon' as const,
      coordinates: [
        [
          [110, 8],
          [111, 8],
          [111, 9],
          [110, 9],
          [110, 8],
        ],
        [
          [110.2, 8.2],
          [110.2, 8.8],
          [110.8, 8.8],
          [110.8, 8.2],
          [110.2, 8.2],
        ],
      ] as [number, number][][],
    },
  }
  const projection = createProjection({ type: 'FeatureCollection', features: [feature] })
  const shapes = buildRegionShapes([feature], projection)
  const ids = rasterizeRegions(shapes, projection.bounds, 10, 10)
  expect(ids[55]).toBe(0)
  expect(ids[0]).toBe(1)
  const grid = {
    bounds: [110, 8, 111, 9] as [number, number, number, number],
    width: 2,
    height: 2,
    elevation: new Float32Array([4000, 4500, 5300, 6800]),
  }
  const field = buildTerrainField(shapes, projection, grid)
  expect(field.peak).toBeGreaterThan(6000)
  expect(field.elevation[0]).toBeCloseTo(5300)
})
