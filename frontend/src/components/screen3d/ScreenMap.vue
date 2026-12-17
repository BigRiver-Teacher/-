<script setup lang="ts">
/**
 * 数据大屏三维地图：真实 GeoJSON 轮廓 + 真实高程山体 + 省/市/区县多级下钻。
 * Three.js 只负责画布，城市标签用 HTML 叠加，保证文字清晰且可点击。
 * 全国层没有覆盖全国的 DEM，按平板挤出（只做视觉明暗补偿）；
 * 省级/市级用江西省 DEM 起伏。南海诸岛不进主图，由右下角的 Canvas 角标示意。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { loadJiangxiDem, type DemGrid, type GeoCollection } from '@/assets/geo'
import type { RegionStat } from '@/utils/screenRegions'
import { ScreenMapScene, type MapLabelAnchor, type MapLevel } from './mapScene'
import SouthSeaInset from './SouthSeaInset.vue'

interface Props {
  geo: GeoCollection
  mapName: string
  stats: RegionStat[]
  selectedCode?: string | null
  level?: MapLevel
}

const props = withDefaults(defineProps<Props>(), {
  selectedCode: null,
  level: 'province',
})

const emit = defineEmits<{
  (event: 'select', stat: RegionStat): void
  (event: 'hover', payload: { stat: RegionStat; x: number; y: number } | null): void
  (event: 'blank'): void
  (event: 'scale', kmPerPixel: number): void
}>()

interface PlacedLabel extends MapLabelAnchor {
  left: number
  top: number
}

interface Rect {
  left: number
  top: number
  right: number
  bottom: number
}

const stageEl = ref<HTMLElement | null>(null)
const labels = ref<PlacedLabel[]>([])
const labelsReady = ref(false)
const errorMessage = ref('')

let scene: ScreenMapScene | null = null
let observer: ResizeObserver | null = null
let dem: DemGrid | null = null
/** 重建令牌：快速连点下只有最后一轮能写标签 / 放行标签淡入 */
let rebuildToken = 0
let labelTimer: number | null = null
/** 新图淡入完成后再等一小段，标签才出现，避免文字抢在图形前面蹦出来 */
const LABEL_FADE_DELAY = 120

function overlaps(a: Rect, b: Rect) {
  return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}

function layoutLabels(raw: MapLabelAnchor[], compact: boolean, width: number, height: number) {
  const charWidth = compact ? 12.5 : 15.5
  const labelHeight = compact ? 26 : 32
  const offsets: Array<[number, number]> = compact
    ? [[0, 0], [0, -17], [0, 17], [25, 0], [-25, 0], [0, -32], [0, 32], [27, 17], [-27, 17]]
    : [[0, 0], [0, -22], [0, 22], [34, 0], [-34, 0], [0, -42], [0, 42]]

  const occupied: Rect[] = [
    { left: 0, top: 0, right: Math.min(width * 0.4, 270), bottom: 52 },
    { left: 0, top: height - 42, right: width, bottom: height },
  ]

  const placed: PlacedLabel[] = []
  const ordered = [...raw].sort((a, b) => b.stat.approved - a.stat.approved)

  for (const item of ordered) {
    // 标签改成白底胶囊后左右各多出 6px 内边距，这里一并算进占位宽度，避免胶囊相互压盖
    const labelWidth = Math.max(item.name.length * charWidth, 34) + 10
    for (const [offsetX, offsetY] of offsets) {
      const left = item.x + offsetX
      const top = item.y + offsetY
      const rect: Rect = {
        left: left - labelWidth / 2,
        top: top - labelHeight / 2,
        right: left + labelWidth / 2,
        bottom: top + labelHeight / 2,
      }
      if (rect.left < 2 || rect.right > width - 2 || rect.top < 2 || rect.bottom > height - 2) continue
      if (occupied.some((area) => overlaps(area, rect))) continue
      occupied.push(rect)
      placed.push({ ...item, left, top })
      break
    }
  }

  return placed
}

function refreshLabels() {
  const element = stageEl.value
  if (!scene || !element) return
  const width = element.clientWidth
  const height = element.clientHeight
  if (!width || !height) return
  labels.value = layoutLabels(scene.getLabels(), props.level !== 'province', width, height)
}

function emitScale() {
  const kmPerPixel = scene?.kmPerPixel()
  if (kmPerPixel) emit('scale', kmPerPixel)
}

function hideLabels() {
  if (labelTimer !== null) {
    window.clearTimeout(labelTimer)
    labelTimer = null
  }
  labelsReady.value = false
}

async function rebuild() {
  const token = ++rebuildToken
  hideLabels()
  if (!scene) return

  // 全国层不套 DEM：高程图只覆盖江西，硬套会让其他省份穿模
  let grid: DemGrid | null = null
  if (props.level !== 'country') {
    if (!dem) {
      try {
        dem = await loadJiangxiDem()
      } catch (error) {
        console.error('地形高程数据加载失败，回退为平板地图', error)
      }
    }
    grid = dem
  }

  if (!scene || token !== rebuildToken) return
  scene.setStats(props.stats)
  // setData 内部完成：旧图淡出 160ms → 重建几何 → 新图淡入 240ms（含相机轻推）
  await scene.setData(props.geo, props.mapName, props.level, grid)
  if (!scene || token !== rebuildToken) return

  scene.setSelected(props.selectedCode)
  refreshLabels()
  emitScale()

  labelTimer = window.setTimeout(() => {
    labelTimer = null
    if (token !== rebuildToken) return
    labelsReady.value = true
  }, LABEL_FADE_DELAY)
}

function onPointerMove(event: MouseEvent) {
  if (!scene) return
  const stat = scene.pick(event.clientX, event.clientY)
  scene.setHover(stat?.adcode ?? null)
  emit('hover', stat ? { stat, x: event.clientX, y: event.clientY } : null)
}

function onPointerLeave() {
  scene?.setHover(null)
  emit('hover', null)
}

function onClick(event: MouseEvent) {
  if (!scene) return
  const stat = scene.pick(event.clientX, event.clientY)
  if (stat) emit('select', stat)
  else emit('blank')
}

function onLabelEnter(event: MouseEvent, label: PlacedLabel) {
  scene?.setHover(label.adcode)
  emit('hover', { stat: label.stat, x: event.clientX, y: event.clientY })
}

function onLabelLeave() {
  scene?.setHover(null)
  emit('hover', null)
}

onMounted(() => {
  const element = stageEl.value
  if (!element) return

  try {
    scene = new ScreenMapScene(element)
  } catch (error) {
    console.error('三维地图初始化失败', error)
    errorMessage.value = '当前浏览器无法启用 WebGL，三维地图暂不可用'
    return
  }

  void rebuild()
  observer = new ResizeObserver(() => {
    if (!scene) return
    scene.resize(element.clientWidth, element.clientHeight)
    refreshLabels()
    emitScale()
  })
  observer.observe(element)
})

watch(
  () => [props.geo, props.mapName] as const,
  () => void rebuild(),
)

watch(
  () => props.stats,
  (stats) => {
    scene?.setStats(stats)
    refreshLabels()
  },
)

watch(
  () => props.selectedCode,
  (code) => scene?.setSelected(code ?? null),
)

onBeforeUnmount(() => {
  observer?.disconnect()
  rebuildToken += 1
  if (labelTimer !== null) {
    window.clearTimeout(labelTimer)
    labelTimer = null
  }
  scene?.dispose()
  scene = null
})
</script>

<template>
  <div class="screen-map" @mousemove="onPointerMove" @mouseleave="onPointerLeave" @click="onClick">
    <div ref="stageEl" class="map-canvas" />

    <div class="map-labels" :class="{ 'is-ready': labelsReady }">
      <button
        v-for="label in labels"
        :key="label.adcode"
        type="button"
        class="map-label"
        :class="{ 'is-compact': level !== 'province', 'is-selected': selectedCode === label.adcode }"
        :style="{ left: `${label.left}px`, top: `${label.top}px` }"
        @mouseenter="onLabelEnter($event, label)"
        @mousemove.stop
        @mouseleave="onLabelLeave"
        @click.stop="emit('select', label.stat)"
      >
        <span class="label-name">{{ label.name }}</span>
      </button>
    </div>

    <!-- 南海诸岛不画在主图上，这里用 Canvas 2D 角标单独示意，仅全国层出现 -->
    <SouthSeaInset v-if="level === 'country'" />

    <div v-if="errorMessage" class="map-error">{{ errorMessage }}</div>
  </div>
</template>

<style scoped>
.screen-map {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  /* 舞台透明：直接透出大屏的深色底与光晕，只用一层极淡的青蓝径向微光衬托地图轮廓，
     让地图融入背景但不显得突兀（不要再用白色/浅色底） */
  background: radial-gradient(circle at 50% 46%, rgba(56, 225, 255, 0.065) 0%, rgba(56, 225, 255, 0) 62%);
}

.map-canvas {
  position: absolute;
  inset: 0;
}

.map-canvas :deep(canvas) {
  display: block;
  width: 100%;
  height: 100%;
}

.map-labels {
  position: absolute;
  inset: 0;
  pointer-events: none;
  /* 淡入完成后再延迟出现，这里只做透明度过渡 */
  opacity: 0;
  transition: opacity 0.24s ease;
}

.map-labels.is-ready {
  opacity: 1;
}

/* 未就绪时不吃鼠标，避免看不见的标签被点中 */
.map-labels:not(.is-ready) .map-label {
  pointer-events: none;
}

/* 深色底上的标签：浅青白文字 + 半透明深色胶囊，与大屏面板风格一致 */
.map-label {
  position: absolute;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  padding: 1px 6px;
  border: 0;
  border-radius: 6px;
  background: rgba(6, 22, 40, 0.55);
  color: #dff1ff;
  font-family: inherit;
  line-height: 1.15;
  white-space: nowrap;
  cursor: pointer;
  pointer-events: auto;
  transform: translate(-50%, -50%);
  box-shadow: 0 0 0 1px rgba(120, 190, 230, 0.2), 0 6px 14px -10px rgba(0, 0, 0, 0.85);
  transition: background-color 0.2s ease, box-shadow 0.2s ease, color 0.2s ease;
}

.label-name {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 0.06em;
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.55);
}

.map-label:hover {
  background: rgba(10, 36, 62, 0.8);
  box-shadow: 0 0 0 1px rgba(120, 200, 240, 0.4), 0 8px 18px -10px rgba(0, 0, 0, 0.9);
}

.map-label.is-selected {
  background: rgba(14, 46, 78, 0.92);
  color: #f2fbff;
  box-shadow: 0 0 0 1px rgba(120, 210, 250, 0.55), 0 8px 20px -10px rgba(0, 0, 0, 0.9);
}

.map-label.is-selected .label-name {
  color: #f2fbff;
}

.map-label.is-compact .label-name {
  font-size: 12px;
}

.map-error {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: #4a6472;
  font-size: 13px;
}
</style>
