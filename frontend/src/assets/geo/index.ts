import chinaSource from './china.json'
import demMeta from './jiangxi-dem.json'
import demUrl from './jiangxi-dem.png'
import jiangxiSource from './jiangxi.json'

export interface GeoProperties {
  adcode: number
  name: string
  level?: string
  parent?: { adcode: number }
  center?: [number, number]
  centroid?: [number, number]
}

export interface GeoFeature {
  type: 'Feature'
  properties: GeoProperties
  geometry: unknown
}

export interface GeoCollection {
  type: 'FeatureCollection'
  features: GeoFeature[]
}

/** 江西省经纬度网格高程（米），第 0 行在最北端；由参考工程 scripts/build-jiangxi-dem.mjs 生成 */
export interface DemGrid {
  bounds: [lon0: number, lat0: number, lon1: number, lat1: number]
  width: number
  height: number
  elevation: Float32Array
}

let demRequest: Promise<DemGrid> | null = null

async function decodeDem(): Promise<DemGrid> {
  const response = await fetch(demUrl)
  if (!response.ok) throw new Error(`地形高程数据加载失败：HTTP ${response.status}`)
  const bitmap = await createImageBitmap(await response.blob(), {
    colorSpaceConversion: 'none',
    premultiplyAlpha: 'none',
  })

  const canvas = document.createElement('canvas')
  canvas.width = bitmap.width
  canvas.height = bitmap.height
  const context = canvas.getContext('2d', { willReadFrequently: true })
  if (!context) throw new Error('当前浏览器不支持 Canvas 2D，无法解码地形高程')
  context.drawImage(bitmap, 0, 0)
  bitmap.close()

  const pixels = context.getImageData(0, 0, canvas.width, canvas.height).data
  const elevation = new Float32Array(canvas.width * canvas.height)
  for (let index = 0; index < elevation.length; index += 1) {
    elevation[index] = (pixels[index * 4] / 255) ** 2 * demMeta.maxElevation
  }

  return {
    bounds: demMeta.bounds as DemGrid['bounds'],
    width: canvas.width,
    height: canvas.height,
    elevation,
  }
}

/** 高程图只解码一次；失败时清空缓存，下次进入大屏可重试 */
export function loadJiangxiDem() {
  demRequest ??= decodeDem().catch((error: unknown) => {
    demRequest = null
    throw error
  })
  return demRequest
}

/**
 * 全国省级轮廓（来源：https://geo.datav.aliyun.com/areas_v3/bound/100000_full.json）。
 * 原始文件 35 个 feature，其中最后一个是"南海九段线"（name 为空、adcode 为 100000_JD），
 * 只剩细长多边形、无名称，会拉长投影并把空标签塞进布局，这里直接过滤掉，仅保留 34 个省级行政区。
 */
export const chinaGeo: GeoCollection = {
  type: 'FeatureCollection',
  features: (chinaSource as unknown as GeoCollection).features.filter(
    (feature) => !!feature.properties.name,
  ),
}

/** 江西省 11 个设区市 */
export const jiangxiGeo = jiangxiSource as unknown as GeoCollection

const cityLoaders = import.meta.glob<{ default: GeoCollection }>('./city-*.json')

/** 市级（区县）轮廓；未收录的城市返回 null，由调用方给出提示 */
export async function loadCityGeo(code: string): Promise<GeoCollection | null> {
  const loader = cityLoaders[`./city-${code}.json`]
  if (!loader) return null
  return (await loader()).default as unknown as GeoCollection
}
