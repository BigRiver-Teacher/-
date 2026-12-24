export type Coordinate = [number, number]
export type Bounds = [west: number, south: number, east: number, north: number]
export interface RegionNode {
  adcode: string
  name: string
  level: 'country' | 'province' | 'city' | 'district'
  parent: string | null
  center: Coordinate
  bounds: Bounds
  children: string[]
  hasChildren: boolean
}
export type Regions = Record<string, RegionNode>

export interface GeoFeature {
  type: 'Feature'
  properties: {
    adcode: number | string
    name: string
    center?: Coordinate
    centroid?: Coordinate
  }
  geometry:
    | { type: 'Polygon'; coordinates: Coordinate[][] }
    | { type: 'MultiPolygon'; coordinates: Coordinate[][][] }
}

export interface GeoCollection {
  type: 'FeatureCollection'
  features: GeoFeature[]
}

export interface DemGrid {
  bounds: Bounds
  width: number
  height: number
  elevation: Float32Array
}

interface DemMetadata extends Omit<DemGrid, 'elevation'> {
  adcode: string
  minElevation: number
  maxElevation: number
  encoding: string
  crs: string
}

export class RegionCache<T> {
  private entries = new Map<string, T>()
  get(code: string) {
    const value = this.entries.get(code)
    if (value !== undefined) this.set(code, value)
    return value
  }
  set(code: string, value: T) {
    this.entries.delete(code)
    this.entries.set(code, value)
    if (this.entries.size > 4) this.entries.delete(this.entries.keys().next().value!)
  }
}

const grids = new RegionCache<DemGrid>()
const collections = new RegionCache<GeoCollection>()

async function resource(path: string, signal: AbortSignal) {
  const response = await fetch(import.meta.env.BASE_URL + 'geo/' + path, { signal })
  if (!response.ok) throw new Error('地图资源加载失败 ' + response.status)
  return response
}

export async function loadRegions(signal: AbortSignal): Promise<Regions> {
  const { regions, crs } = await (await resource('manifest.json', signal)).json()
  if (crs !== 'GCJ-02' || regions?.['100000']?.level !== 'country')
    throw new Error('行政区索引无效')
  for (const [code, node] of Object.entries(regions as Regions)) {
    if (
      !/^\d{6}$/.test(code) ||
      node.adcode !== code ||
      !node.name ||
      !node.bounds?.every(Number.isFinite) ||
      !node.center?.every(Number.isFinite) ||
      node.hasChildren !== Boolean(node.children.length) ||
      node.children.some((child) => regions[child]?.parent !== code)
    )
      throw new Error('行政区索引不完整')
  }
  return regions
}

export async function loadBoundaries(
  node: RegionNode,
  signal: AbortSignal,
): Promise<GeoCollection> {
  const cached = collections.get(node.adcode)
  if (cached) return cached
  const response = await resource('boundaries/' + node.adcode + '.json', signal)
  const geo: GeoCollection = await response.json()
  const codes = new Set(node.hasChildren ? node.children : [node.adcode])
  for (const feature of geo.features) {
    const code = String(feature.properties.adcode)
    if (node.level === 'country' && code === '100000_JD') continue
    const { type, coordinates } = feature.geometry
    if (!codes.delete(code) || !['Polygon', 'MultiPolygon'].includes(type) || !coordinates.length) {
      throw new Error('行政区边界与索引不一致')
    }
    const polygons = type === 'Polygon' ? [coordinates] : coordinates
    for (const polygon of polygons) {
      if (
        !polygon.length ||
        polygon.some(
          (ring) =>
            ring.length < 3 ||
            ring.some(
              ([lng, lat]) =>
                !Number.isFinite(lng) ||
                !Number.isFinite(lat) ||
                lng < 70 ||
                lng > 140 ||
                lat < 0 ||
                lat > 55,
            ),
        )
      ) {
        throw new Error('无效边界坐标')
      }
    }
  }
  if (codes.size || geo.type !== 'FeatureCollection') throw new Error('缺少行政区边界')
  signal.throwIfAborted()
  collections.set(node.adcode, geo)
  return geo
}

export async function loadDem(node: RegionNode, signal: AbortSignal): Promise<DemGrid> {
  const cached = grids.get(node.adcode)
  if (cached) return cached
  const base = 'terrain/' + node.adcode
  const [meta, blob]: [DemMetadata, Blob] = await Promise.all([
    resource(base + '.json', signal).then((r) => r.json()),
    resource(base + '.png', signal).then((r) => r.blob()),
  ])
  const { width, height, bounds, minElevation, maxElevation } = meta
  if (
    node.adcode !== meta.adcode ||
    meta.encoding !== 'sqrt8' ||
    meta.crs !== 'GCJ-02' ||
    !Number.isFinite(maxElevation - minElevation) ||
    minElevation >= maxElevation ||
    bounds.length !== 4 ||
    bounds.some((v, i) => v !== node.bounds[i]) ||
    Math.max(width, height) > 2048
  ) {
    throw new Error('区域高程参数无效')
  }
  const bitmap = await createImageBitmap(blob, {
    colorSpaceConversion: 'none',
    premultiplyAlpha: 'none',
  })
  try {
    signal.throwIfAborted()
    if (bitmap.width !== width || bitmap.height !== height) throw new Error('高程尺寸不匹配')
    const canvas = document.createElement('canvas')
    canvas.width = width
    canvas.height = height
    const context = canvas.getContext('2d', { willReadFrequently: true })
    if (!context) throw new Error('无法解码地形高程')
    context.drawImage(bitmap, 0, 0)
    const pixels = context.getImageData(0, 0, width, height).data
    const elevation = new Float32Array(width * height)
    for (let i = 0; i < elevation.length; i++) {
      elevation[i] = minElevation + (pixels[i * 4] / 255) ** 2 * (maxElevation - minElevation)
    }
    const dem = { bounds, width, height, elevation }
    grids.set(node.adcode, dem)
    return dem
  } finally {
    bitmap.close()
  }
}
