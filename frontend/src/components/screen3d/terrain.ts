import type { DemGrid } from '@/assets/geo'
import {
  rasterizeRegions,
  sampleDem,
  type MapBounds,
  type MapProjection,
  type RegionShape,
} from '@/utils/screenGeo'

const MAX_TEXTURE_SIZE = 1280
const METERS_PER_DEGREE = 111_320
/** 地势高度按 (高程 / 峰值)^0.8 压缩，让丘陵和平原的起伏也能被看出来 */
const RELIEF_EXPONENT = 0.8
const MIN_PEAK = 500
const PEAK_PERCENTILE = 0.998
const HILLSHADE_Z = 3
const WATER_MAX_ELEVATION = 17
const WATER_MAX_SLOPE = 0.004
/**
 * 无 DEM 时的统一"高程"（米）。高程加载失败时，用常量把地形压成一块
 * 厚度均匀的平面板：既不会穿模，取色也固定落在色带中段；
 * 顶面的体积感由片元着色器的径向明暗补偿负责，不伪造任何地形起伏。
 */
const FLAT_ELEVATION = 200

/** 投影平面上的高程场：与地形贴图同分辨率，第 0 行在最南端 */
export interface TerrainField {
  bounds: MapBounds
  cols: number
  rows: number
  /** 区域序号 + 1，0 为区域外 */
  regions: Uint8Array
  /** 米 */
  elevation: Float32Array
  peak: number
  metersPerUnit: number
  /** false 表示该层没有高程数据，设色只取中间调，明暗由着色器补偿 */
  hasDem: boolean
}

interface ColorStop {
  at: number
  rgb: [number, number, number]
}

/**
 * 低饱和的青绿 → 浅青灰分层设色（替代早先的高饱和翠绿）。
 * 只改观感不改高程：各级由真实高程决定取色位置，高程加载失败时固定取中间调。
 * 地图舞台改回透明、融入大屏深色底后，色带整体提亮（约 ×1.4），
 * 让地形在大屏深色背景上足够突出；仍保持低饱和，不回到刺眼的霓虹感。
 */
const RAMP: ColorStop[] = [
  { at: 0, rgb: [34, 56, 64] },
  { at: 0.14, rgb: [40, 72, 74] },
  { at: 0.3, rgb: [50, 90, 90] },
  { at: 0.5, rgb: [68, 114, 110] },
  { at: 0.72, rgb: [94, 140, 132] },
  { at: 0.9, rgb: [126, 166, 154] },
  { at: 1, rgb: [162, 196, 180] },
]
const WATER_RGB: [number, number, number] = [22, 50, 66]
const RIDGE_RGB: [number, number, number] = [186, 212, 200]
const VALLEY_RGB: [number, number, number] = [16, 32, 38]
/** 外轮廓内辉：柔和的低饱和青蓝 #5f9fbf */
const RIM_RGB: [number, number, number] = [95, 159, 191]
const RIM_MIX = 0.3
/**
 * 无 DEM 时取色固定落在色带中段。
 * 高程加载失败时，仅做视觉明暗补偿：顶面明暗交给片元着色器的径向渐变，
 * 这里只保证不是被压到色带最亮端的一整块"塑料绿"。
 */
const FLAT_RAMP_POSITION = 0.5

function lerp(a: number, b: number, t: number) {
  return a + (b - a) * t
}

function rampColor(value: number): [number, number, number] {
  const t = Math.max(0, Math.min(1, value))
  for (let index = 1; index < RAMP.length; index += 1) {
    const prev = RAMP[index - 1]
    const next = RAMP[index]
    if (t > next.at) continue
    const k = (t - prev.at) / (next.at - prev.at)
    return [
      lerp(prev.rgb[0], next.rgb[0], k),
      lerp(prev.rgb[1], next.rgb[1], k),
      lerp(prev.rgb[2], next.rgb[2], k),
    ]
  }
  return RAMP[RAMP.length - 1].rgb
}

/** dem 为 null 时不套用真实高程，整层按 FLAT_ELEVATION 挤出成平板 */
export function buildTerrainField(
  shapes: RegionShape[],
  projection: MapProjection,
  dem: DemGrid | null,
): TerrainField {
  const { bounds } = projection
  const aspect = bounds.width / bounds.height
  const cols = aspect >= 1 ? MAX_TEXTURE_SIZE : Math.round(MAX_TEXTURE_SIZE * aspect)
  const rows = aspect >= 1 ? Math.round(MAX_TEXTURE_SIZE / aspect) : MAX_TEXTURE_SIZE
  const regions = rasterizeRegions(shapes, bounds, cols, rows)
  const elevation = new Float32Array(cols * rows)
  const histogram = new Uint32Array(1000)
  let inside = 0

  for (let row = 0; row < rows; row += 1) {
    const y = bounds.minY + ((row + 0.5) / rows) * bounds.height
    for (let col = 0; col < cols; col += 1) {
      const index = row * cols + col
      const [lon, lat] = dem
        ? projection.unproject(bounds.minX + ((col + 0.5) / cols) * bounds.width, y)
        : [0, 0]
      const value = dem ? sampleDem(dem, lon, lat) : FLAT_ELEVATION
      elevation[index] = value
      if (!regions[index]) continue
      histogram[Math.min(histogram.length - 1, Math.max(0, Math.floor(value / 10)))] += 1
      inside += 1
    }
  }

  let peak = MIN_PEAK
  let seen = 0
  for (let bin = 0; bin < histogram.length; bin += 1) {
    seen += histogram[bin]
    if (seen < inside * PEAK_PERCENTILE) continue
    peak = Math.max(MIN_PEAK, (bin + 1) * 10)
    break
  }

  return {
    bounds,
    cols,
    rows,
    regions,
    elevation,
    peak,
    metersPerUnit: projection.degreesPerUnit * METERS_PER_DEGREE,
    hasDem: dem !== null,
  }
}

/** 投影坐标处的归一化地势高度，约 0~1，极高峰略高于 1 */
export function terrainHeight(field: TerrainField, x: number, y: number): number {
  const { bounds, cols, rows, elevation } = field
  const fx = ((x - bounds.minX) / bounds.width) * cols - 0.5
  const fy = ((y - bounds.minY) / bounds.height) * rows - 0.5
  const x0 = Math.max(0, Math.min(cols - 1, Math.floor(fx)))
  const y0 = Math.max(0, Math.min(rows - 1, Math.floor(fy)))
  const x1 = Math.min(cols - 1, x0 + 1)
  const y1 = Math.min(rows - 1, y0 + 1)
  const u = Math.max(0, Math.min(1, fx - x0))
  const v = Math.max(0, Math.min(1, fy - y0))
  const bottom = elevation[y0 * cols + x0] * (1 - u) + elevation[y0 * cols + x1] * u
  const top = elevation[y1 * cols + x0] * (1 - u) + elevation[y1 * cols + x1] * u
  return (Math.max(0, bottom * (1 - v) + top * v) / field.peak) ** RELIEF_EXPONENT
}

/** 投影坐标落在哪个区域：返回序号 + 1，区域外为 0 */
export function regionIndexAt(field: TerrainField, x: number, y: number): number {
  const { bounds, cols, rows } = field
  const col = Math.floor(((x - bounds.minX) / bounds.width) * cols)
  const row = Math.floor(((y - bounds.minY) / bounds.height) * rows)
  if (col < 0 || col >= cols || row < 0 || row >= rows) return 0
  return field.regions[row * cols + col]
}

/** 可分离盒式模糊，半径内取平均，用来求局部起伏（山脊为正、谷地为负） */
function boxBlur(source: Float32Array, cols: number, rows: number, radius: number) {
  const temp = new Float32Array(source.length)
  const result = new Float32Array(source.length)
  const span = radius * 2 + 1

  for (let row = 0; row < rows; row += 1) {
    const offset = row * cols
    let sum = 0
    for (let k = -radius; k <= radius; k += 1) sum += source[offset + Math.max(0, Math.min(cols - 1, k))]
    for (let col = 0; col < cols; col += 1) {
      temp[offset + col] = sum / span
      sum += source[offset + Math.min(cols - 1, col + radius + 1)]
      sum -= source[offset + Math.max(0, col - radius)]
    }
  }

  for (let col = 0; col < cols; col += 1) {
    let sum = 0
    for (let k = -radius; k <= radius; k += 1) sum += temp[Math.max(0, Math.min(rows - 1, k)) * cols + col]
    for (let row = 0; row < rows; row += 1) {
      result[row * cols + col] = sum / span
      sum += temp[Math.min(rows - 1, row + radius + 1) * cols + col]
      sum -= temp[Math.max(0, row - radius) * cols + col]
    }
  }

  return result
}

/** 两遍倒角距离变换：每个区域内像素到全图外轮廓的像素距离 */
function distanceToOutline(regions: Uint8Array, cols: number, rows: number) {
  const dist = new Float32Array(regions.length)
  for (let index = 0; index < regions.length; index += 1) dist[index] = regions[index] ? 1e6 : 0

  const diagonal = Math.SQRT2
  for (let row = 1; row < rows; row += 1) {
    for (let col = 1; col < cols - 1; col += 1) {
      const index = row * cols + col
      if (!dist[index]) continue
      dist[index] = Math.min(
        dist[index],
        dist[index - 1] + 1,
        dist[index - cols] + 1,
        dist[index - cols - 1] + diagonal,
        dist[index - cols + 1] + diagonal,
      )
    }
  }
  for (let row = rows - 2; row >= 0; row -= 1) {
    for (let col = cols - 2; col >= 1; col -= 1) {
      const index = row * cols + col
      if (!dist[index]) continue
      dist[index] = Math.min(
        dist[index],
        dist[index + 1] + 1,
        dist[index + cols] + 1,
        dist[index + cols + 1] + diagonal,
        dist[index + cols - 1] + diagonal,
      )
    }
  }
  return dist
}

/**
 * 烘焙地形底色：高程分层设色 + 西北光源山体阴影 + 山脊提亮/谷地压暗 + 湖面 + 外轮廓柔和青色内辉。
 * 输出 RGBA，第 0 行在最南端，与 TerrainField 对齐。
 */
export function paintTerrain(field: TerrainField): Uint8Array {
  const { cols, rows, elevation, regions, peak } = field
  const colors = new Uint8Array(cols * rows * 4)
  const cellMeters = (field.bounds.width / cols) * field.metersPerUnit
  const blurred = boxBlur(elevation, cols, rows, Math.max(3, Math.round(cols / 160)))
  const outline = distanceToOutline(regions, cols, rows)
  const rimWidth = Math.max(3, cols / 320)

  const light = [-0.62, 0.62, 0.8]
  const lightLength = Math.hypot(light[0], light[1], light[2])
  const flatShade = light[2] / lightLength

  for (let row = 0; row < rows; row += 1) {
    const up = Math.min(rows - 1, row + 1)
    const down = Math.max(0, row - 1)
    for (let col = 0; col < cols; col += 1) {
      const index = row * cols + col
      const value = elevation[index]
      const east = elevation[row * cols + Math.min(cols - 1, col + 1)]
      const west = elevation[row * cols + Math.max(0, col - 1)]
      const dzdx = (east - west) / (2 * cellMeters)
      const dzdy = (elevation[up * cols + col] - elevation[down * cols + col]) / (2 * cellMeters)

      let r: number
      let g: number
      let b: number

      if (value <= WATER_MAX_ELEVATION && Math.abs(dzdx) + Math.abs(dzdy) < WATER_MAX_SLOPE) {
        ;[r, g, b] = WATER_RGB
      } else {
        const nx = -dzdx * HILLSHADE_Z
        const ny = -dzdy * HILLSHADE_Z
        const normalLength = Math.hypot(nx, ny, 1)
        const lit = (nx * light[0] + ny * light[1] + light[2]) / (normalLength * lightLength)
        const shade = Math.max(0.42, Math.min(1.5, Math.max(0, lit) / flatShade))

        ;[r, g, b] = rampColor(field.hasDem ? (Math.max(0, value) / peak) ** 0.6 : FLAT_RAMP_POSITION)
        const relief = Math.max(-1, Math.min(1, (value - blurred[index]) / (peak * 0.09)))
        if (relief > 0) {
          r = lerp(r, RIDGE_RGB[0], relief * 0.28)
          g = lerp(g, RIDGE_RGB[1], relief * 0.28)
          b = lerp(b, RIDGE_RGB[2], relief * 0.28)
        } else {
          r = lerp(r, VALLEY_RGB[0], -relief * 0.32)
          g = lerp(g, VALLEY_RGB[1], -relief * 0.32)
          b = lerp(b, VALLEY_RGB[2], -relief * 0.32)
        }
        r *= shade
        g *= shade
        b *= shade
      }

      const rim = regions[index] ? Math.max(0, 1 - outline[index] / rimWidth) : 0
      if (rim > 0) {
        r = lerp(r, RIM_RGB[0], rim * RIM_MIX)
        g = lerp(g, RIM_RGB[1], rim * RIM_MIX)
        b = lerp(b, RIM_RGB[2], rim * RIM_MIX)
      }

      const offset = index * 4
      colors[offset] = Math.min(255, r)
      colors[offset + 1] = Math.min(255, g)
      colors[offset + 2] = Math.min(255, b)
      colors[offset + 3] = 255
    }
  }

  return colors
}
