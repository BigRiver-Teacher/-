<script setup lang="ts">
/**
 * 南海诸岛插图（天气预报式角标）：普通 Canvas 2D 绘制，不参与 Three.js 场景。
 * 数据取自全国 GeoJSON 原始文件，只画主图被剔除的两类要素：
 *   1) adcode 为 100000_JD 的"南海九段线"（10 段短划线多边形）；
 *   2) 海南省内纬度低于 17.5° 的西沙/南沙碎岛环。
 * 坐标用独立的线性投影（等距圆柱 + 经度按中纬度余弦压缩），只负责好看，不做地理量算。
 * 样式刻意压低：浅色细线 + 低饱和填充，不用发光圆点。
 */
import { onMounted, ref } from 'vue'
import type { GeoCollection } from '@/assets/geo'
import chinaSource from '@/assets/geo/china.json'

const WIDTH = 110
const HEIGHT = 150
/** 与 mapScene.ts 的 SOUTH_SEA_LAT 保持一致 */
const SOUTH_SEA_LAT = 17.5
/** 图框内边距：底部多留一条给"南海诸岛"标注 */
const PADDING = { left: 7, right: 7, top: 9, bottom: 22 }

const DASH_COLOR = 'rgba(152, 198, 216, 0.55)'
const ISLAND_COLOR = 'rgba(142, 188, 206, 0.62)'

type Ring = number[][]

interface SouthSeaGeometry {
  /** 九段线短划 */
  dashes: Ring[]
  /** 西沙/南沙碎岛 */
  islands: Ring[]
}

const canvasEl = ref<HTMLCanvasElement | null>(null)

function ringMaxLat(ring: Ring): number {
  let max = -90
  for (const point of ring) if (point[1] > max) max = point[1]
  return max
}

function collectSouthSea(): SouthSeaGeometry {
  const geo = chinaSource as unknown as GeoCollection
  const dashes: Ring[] = []
  const islands: Ring[] = []

  for (const feature of geo.features) {
    const isJointLine = String(feature.properties.adcode).includes('_JD')
    if (!isJointLine && !feature.properties.name) continue
    const geometry = feature.geometry as { type?: string; coordinates?: unknown } | null
    if (geometry?.type !== 'MultiPolygon') continue
    for (const polygon of geometry.coordinates as Ring[][]) {
      const ring = polygon[0]
      if (!ring?.length) continue
      if (isJointLine) dashes.push(ring)
      else if (ringMaxLat(ring) < SOUTH_SEA_LAT) islands.push(ring)
    }
  }

  return { dashes, islands }
}

function draw() {
  const canvas = canvasEl.value
  if (!canvas) return
  const ratio = Math.min(window.devicePixelRatio || 1, 2)
  canvas.width = Math.round(WIDTH * ratio)
  canvas.height = Math.round(HEIGHT * ratio)
  const context = canvas.getContext('2d')
  if (!context) return
  context.setTransform(ratio, 0, 0, ratio, 0, 0)
  context.clearRect(0, 0, WIDTH, HEIGHT)

  const { dashes, islands } = collectSouthSea()

  let minLon = Infinity
  let maxLon = -Infinity
  let minLat = Infinity
  let maxLat = -Infinity
  const visit = (ring: Ring) => {
    for (const [lon, lat] of ring) {
      if (lon < minLon) minLon = lon
      if (lon > maxLon) maxLon = lon
      if (lat < minLat) minLat = lat
      if (lat > maxLat) maxLat = lat
    }
  }
  dashes.forEach(visit)
  islands.forEach(visit)
  if (!Number.isFinite(minLon) || !Number.isFinite(minLat)) return

  // 独立线性投影：经度按图幅中纬度做余弦压缩，避免南北向被拉得过长
  const lonScale = Math.cos((((minLat + maxLat) / 2) * Math.PI) / 180)
  const spanX = Math.max(0.001, (maxLon - minLon) * lonScale)
  const spanY = Math.max(0.001, maxLat - minLat)
  const innerWidth = WIDTH - PADDING.left - PADDING.right
  const innerHeight = HEIGHT - PADDING.top - PADDING.bottom
  const scale = Math.min(innerWidth / spanX, innerHeight / spanY)
  const offsetX = PADDING.left + (innerWidth - spanX * scale) / 2
  const offsetY = PADDING.top + (innerHeight - spanY * scale) / 2
  const project = (point: number[]): [number, number] => [
    offsetX + (point[0] - minLon) * lonScale * scale,
    offsetY + (maxLat - point[1]) * scale,
  ]

  // 九段线：细线描边 + 极淡填充，保持"断线"的观感
  context.lineWidth = 0.8
  context.strokeStyle = DASH_COLOR
  context.fillStyle = DASH_COLOR
  for (const ring of dashes) {
    context.beginPath()
    ring.forEach((point, index) => {
      const [x, y] = project(point)
      if (index === 0) context.moveTo(x, y)
      else context.lineTo(x, y)
    })
    context.closePath()
    context.fill()
    context.stroke()
  }

  // 碎岛：小面填充；小于约 1.5px 的环补一个 1.2px 的小方块，保证能看见但不是发光圆点
  context.fillStyle = ISLAND_COLOR
  for (const ring of islands) {
    let x0 = Infinity
    let x1 = -Infinity
    let y0 = Infinity
    let y1 = -Infinity
    for (const point of ring) {
      const [x, y] = project(point)
      if (x < x0) x0 = x
      if (x > x1) x1 = x
      if (y < y0) y0 = y
      if (y > y1) y1 = y
    }
    if (x1 - x0 < 1.5 && y1 - y0 < 1.5) {
      context.fillRect((x0 + x1) / 2 - 0.6, (y0 + y1) / 2 - 0.6, 1.2, 1.2)
      continue
    }
    context.beginPath()
    ring.forEach((point, index) => {
      const [x, y] = project(point)
      if (index === 0) context.moveTo(x, y)
      else context.lineTo(x, y)
    })
    context.closePath()
    context.fill()
  }

  context.fillStyle = 'rgba(172, 206, 222, 0.8)'
  context.font = '11px "PingFang SC", "Microsoft YaHei", "Helvetica Neue", Arial, sans-serif'
  context.textAlign = 'center'
  context.textBaseline = 'alphabetic'
  context.fillText('南海诸岛', WIDTH / 2, HEIGHT - 7)
}

onMounted(draw)
</script>

<template>
  <div class="south-sea">
    <canvas ref="canvasEl" class="south-sea__canvas" />
  </div>
</template>

<style scoped>
.south-sea {
  position: absolute;
  right: 14px;
  bottom: 14px;
  width: 110px;
  height: 150px;
  border-radius: 8px;
  border: 1px solid rgba(95, 159, 191, 0.28);
  /* 舞台改为透明、透出大屏深色底后，角标同步改回深色半透明卡片 + 浅色线条 */
  background: linear-gradient(180deg, rgba(8, 22, 40, 0.74) 0%, rgba(4, 12, 24, 0.8) 100%);
  box-shadow: 0 10px 24px -20px rgba(0, 0, 0, 0.85);
  overflow: hidden;
  pointer-events: none;
  z-index: 5;
}

.south-sea__canvas {
  display: block;
  width: 100%;
  height: 100%;
}
</style>
