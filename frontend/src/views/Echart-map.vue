<template>
  <BigScreenShell active="map">
    <main class="bs-main bs-map">
      <!-- ===== 顶部：面包屑 + 返回上级 + 底图切换 ===== -->
      <div class="map-toolbar">
        <div class="map-crumb">
          <template v-for="(node, i) in nodes" :key="node.keyword + '-' + i">
            <button
              type="button"
              class="map-crumb__item"
              :class="{ 'is-current': i === viewLevel }"
              @click="jumpTo(i)"
            >
              {{ node.name }}
            </button>
            <span class="map-crumb__sep">/</span>
          </template>
          <span v-if="activeCommunity" class="map-crumb__item is-current">{{ activeCommunity }}</span>
        </div>

        <div class="map-toolbar__right">
          <button type="button" class="bs-btn" :disabled="viewLevel === 0" @click="goUp">
            <el-icon><Back /></el-icon>返回上级
          </button>
          <div v-if="isAmapLevel" class="map-switch">
            <button
              type="button"
              :class="{ 'is-active': !isSatellite }"
              @click="setSatellite(false)"
            >
              标准
            </button>
            <button type="button" :class="{ 'is-active': isSatellite }" @click="setSatellite(true)">
              卫星
            </button>
          </div>
        </div>
      </div>

      <!-- ===== 左 70%：地图 ===== -->
      <section class="bs-panel map-stage">
        <div class="map-box">
          <!-- 全国 / 省 / 市：Three.js 自绘三维地图，不加载任何瓦片 -->
          <ScreenMap
            v-if="sceneGeo"
            class="map-layer"
            :geo="sceneGeo"
            :map-name="sceneMapName"
            :level="sceneLevel"
            :stats="regionStats"
            @select="onRegionSelect"
          />
          <!-- 区县：切回高德卫星图 + 小区光点 -->
          <div
            v-if="isAmapLevel"
            id="elderMap"
            ref="mapEl"
            class="map-layer map-layer--amap"
            :class="{ 'is-ready': amapReady }"
          ></div>
        </div>

        <div v-if="mapError" class="map-mask">{{ mapError }}</div>
        <div v-else-if="loading" class="map-tip">地图数据加载中…</div>
        <div v-else-if="geoHint" class="map-tip">{{ geoHint }}</div>
        <div v-else-if="emptyHint" class="map-empty">该区域暂未接入演示数据</div>

        <div v-if="syntheticRegions.length && !isAmapLevel" class="map-synthetic">
          <span class="map-synthetic__title">非标准行政区</span>
          <button
            v-for="item in syntheticRegions"
            :key="item.name"
            type="button"
            class="map-synthetic__btn"
            @click="drillTo(item.name)"
          >
            {{ item.name }}
          </button>
        </div>

        <div class="map-legend">
          <template v-if="isAmapLevel">
            <span><i style="--c: #4f8cff"></i>男</span>
            <span><i style="--c: #ff5c7c"></i>女</span>
            <span class="map-legend__hint">点击光点查看档案</span>
          </template>
          <template v-else>
            <span><i style="--c: #3f7f80"></i>三维地形</span>
            <span><i style="--c: #c98518"></i>非标准行政区</span>
            <span class="map-legend__hint">点击区域下钻</span>
          </template>
        </div>
      </section>

      <!-- ===== 右 30%：当前区域统计 ===== -->
      <aside class="bs-panel map-side" style="--d: 0.08s">
        <header class="bs-panel__head">
          <span class="bs-panel__title">当前区域统计</span>
          <span class="bs-panel__tag">{{ currentRegionName }}</span>
        </header>
        <div class="bs-panel__body map-side__body">
          <div class="map-stat">
            <div class="map-stat__item" style="--c: #38e1ff">
              <span class="map-stat__label"><el-icon><User /></el-icon>老人数</span>
              <b>{{ elderCount }}</b>
            </div>
            <div class="map-stat__item" style="--c: #22d3a7">
              <span class="map-stat__label"><el-icon><FirstAidKit /></el-icon>专家数</span>
              <b>{{ expertCount }}</b>
            </div>
            <div class="map-stat__item" style="--c: #8b5cf6">
              <span class="map-stat__label"><el-icon><Avatar /></el-icon>陪护数</span>
              <b>{{ caregiverCount }}</b>
            </div>
          </div>

          <div class="map-ratio">
            <div class="map-ratio__head">
              <span>小区老人占比</span>
              <span>合计 <b>{{ elderCount }}</b> 人</span>
            </div>
            <ul v-if="ratioList.length" class="map-ratio__list">
              <li v-for="item in ratioList" :key="item.name">
                <div class="map-ratio__row">
                  <span class="map-ratio__name" :title="item.name">{{ item.name }}</span>
                  <b>{{ item.value }}</b>
                  <em>{{ item.percent }}%</em>
                </div>
                <div class="map-ratio__bar"><i :style="{ '--w': item.percent + '%' }"></i></div>
              </li>
            </ul>
            <p v-else class="map-ratio__empty">当前区域暂无老人点位</p>
          </div>

          <section class="map-donut">
            <div class="map-donut__head">
              <span>专家职称占比</span>
              <span>共 <b>{{ expertCount }}</b> 人</span>
            </div>
            <div class="map-donut__main">
              <div class="map-donut__ring" :style="expertDonut">
                <div class="map-donut__hole">
                  <b>{{ expertCount }}</b>
                  <em>专家</em>
                </div>
              </div>
              <ul v-if="expertShares.length" class="map-donut__legend">
                <li v-for="item in expertShares" :key="item.name">
                  <i :style="{ background: item.color }"></i>
                  <span>{{ item.name }}</span>
                  <b>{{ item.value }}</b>
                  <em>{{ item.percent }}%</em>
                </li>
              </ul>
              <p v-else class="map-donut__empty">当前区域暂无专家</p>
            </div>
            <div class="map-donut__avg">
              <span>平均 1 位专家负责</span>
              <b>{{ avgEldersPerExpert }}</b>
              <span>位老人</span>
            </div>
          </section>

          <section class="map-donut">
            <div class="map-donut__head">
              <span>陪护人员职称占比</span>
              <span>共 <b>{{ caregiverCount }}</b> 人</span>
            </div>
            <div class="map-donut__main">
              <div class="map-donut__ring" :style="caregiverDonut">
                <div class="map-donut__hole">
                  <b>{{ caregiverCount }}</b>
                  <em>陪护</em>
                </div>
              </div>
              <ul v-if="caregiverShares.length" class="map-donut__legend">
                <li v-for="item in caregiverShares" :key="item.name">
                  <i :style="{ background: item.color }"></i>
                  <span>{{ item.name }}</span>
                  <b>{{ item.value }}</b>
                  <em>{{ item.percent }}%</em>
                </li>
              </ul>
              <p v-else class="map-donut__empty">当前区域暂无陪护</p>
            </div>
            <div class="map-donut__avg">
              <span>平均 1 位老人配有</span>
              <b>{{ avgCaregiversPerElder }}</b>
              <span>位陪护</span>
            </div>
          </section>
        </div>
      </aside>
    </main>
  </BigScreenShell>
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AMapLoader from '@amap/amap-jsapi-loader'
import BigScreenShell from '@/components/BigScreenShell.vue'
import request from '@/utils/request'
import { statusText } from '@/utils/statusText'
import { chinaGeo, jiangxiGeo, loadCityGeo, type GeoCollection } from '@/assets/geo'
import type { RegionStat } from '@/utils/screenRegions'
import type { MapLevel } from '@/components/screen3d/mapScene'

/**
 * 三维地图组件按需加载：three 只在进入本页时下载，且单独成 chunk，不进主包。
 */
const ScreenMap = defineAsyncComponent(() => import('@/components/screen3d/ScreenMap.vue'))

/* ================================================================
   类型
   ================================================================ */
interface Person {
  id: number
  name: string
  title?: string
}

interface MapElder {
  id: number
  name: string
  age: number
  gender: string
  address: string
  residenceType: string
  remark: string
  experts: Person[]
  caregivers: Person[]
}

interface RegionNode {
  name: string
  keyword: string
}

/** 老人档案列表页（现无详情页，直接跳列表） */
const ELDER_LIST_PATH = '/home/elder/base'
const AMAP_PLUGINS = ['AMap.Geocoder', 'AMap.InfoWindow', 'AMap.Text']
/** 三维地图数据覆盖范围：全国 → 江西省 → 南昌市 → 区县（高德） */
const JIANGXI = '江西省'
const NANCHANG = '南昌市'
const NANCHANG_CODE = '360100'
/** 标准底图用高德浅色默认样式（接近手机端地图观感）；卫星图保留深色底图压住瓦片上的注记 */
const MAP_STYLE_LIGHT = 'amap://styles/normal'
const MAP_STYLE_DARK = 'amap://styles/darkblue'

const route = useRoute()
const router = useRouter()
const mapEl = ref<HTMLDivElement | null>(null)

/** 跳转去后台页面时保存的地图浏览状态（面包屑层级、高德视野、底图模式） */
const MAP_STATE_KEY = 'map-preview-view-state'

interface SavedMapState {
  nodes: RegionNode[]
  activeCommunity: string
  isSatellite: boolean
  center?: [number, number]
  zoom?: number
}

let pendingRestoreView: { center: [number, number]; zoom: number } | null = null

function readMapState(): SavedMapState | null {
  try {
    const raw = sessionStorage.getItem(MAP_STATE_KEY)
    return raw ? (JSON.parse(raw) as SavedMapState) : null
  } catch {
    return null
  }
}

function saveMapState() {
  try {
    const state: SavedMapState = {
      nodes: nodes.value.map((n) => ({ ...n })),
      activeCommunity: activeCommunity.value,
      isSatellite: isSatellite.value,
    }
    if (map) {
      const center = map.getCenter?.()
      const zoom = map.getZoom?.()
      if (center && typeof zoom === 'number') {
        state.center = [center.lng, center.lat]
        state.zoom = zoom
      }
    }
    sessionStorage.setItem(MAP_STATE_KEY, JSON.stringify(state))
  } catch {
    /* 存储不可用时忽略，返回后最多回到默认层级 */
  }
}

/* ================================================================
   状态
   ================================================================ */
const elders = ref<MapElder[]>([])
const nodes = ref<RegionNode[]>([{ name: '中国', keyword: '' }])
const activeCommunity = ref('')
const isSatellite = ref(true)
const loading = ref(false)
const mapError = ref('')
const geoHint = ref('')
const emptyHint = ref(false)
const eldersLoaded = ref(false)
/** 高德图层淡入：几何与光点都排布好之后再把容器透明度推到 1 */
const amapReady = ref(false)

/** 当前三维图层要画的 GeoJSON（区县层为 null，改用高德） */
const sceneGeo = shallowRef<GeoCollection | null>(null)
const sceneMapName = ref('')

/** views: 0=全国(省) 1=省(市) 2=市(区县) 3=区县(小区光点) */
const viewLevel = computed(() => nodes.value.length - 1)
const currentRegionName = computed(() => activeCommunity.value || nodes.value[viewLevel.value].name)
const isAmapLevel = computed(() => viewLevel.value >= 3)
const sceneLevel = computed<MapLevel>(() =>
  viewLevel.value === 0 ? 'country' : viewLevel.value === 1 ? 'province' : 'city',
)

let AMap: any = null
let map: any = null
let satelliteLayer: any = null
let geocoder: any = null
let infoWindow: any = null
let overlays: any[] = []
let viewportHandler: (() => void) | null = null
const geocodeCache = new Map<string, [number, number]>()
/** 全部老人的落点坐标（按 id 缓存），用于高德层按视野范围筛选 */
const elderPositions = new Map<number, [number, number]>()
/** 高德层：当前视野内可见的老人，随缩放/拖动实时更新 */
const visibleElders = ref<MapElder[]>([])

/* ================================================================
   数据统计
   - 三维层：按 address.includes(省/市/区县名) 过滤
   - 高德层：按当前地图视野范围筛选，缩放/拖动后实时刷新右侧统计
   ================================================================ */
const currentElders = computed(() => {
  const keys = nodes.value.map((n) => n.keyword).filter(Boolean)
  return elders.value.filter((e) => keys.every((k) => (e.address || '').includes(k)))
})

/** 右侧统计与占比使用的老人列表：高德层跟随视野，三维层按区域 */
const statElders = computed(() => (isAmapLevel.value ? visibleElders.value : currentElders.value))

const elderCount = computed(() => statElders.value.length)
const expertCount = computed(
  () => new Set(statElders.value.flatMap((e) => (e.experts || []).map((p) => p.id))).size,
)
const caregiverCount = computed(
  () => new Set(statElders.value.flatMap((e) => (e.caregivers || []).map((p) => p.id))).size,
)

const ratioList = computed(() => {
  const groups = new Map<string, number>()
  statElders.value.forEach((e) => {
    const key = communityShort(communityKey(e.address)) || '地址未填写'
    groups.set(key, (groups.get(key) || 0) + 1)
  })
  const total = statElders.value.length || 1
  return [...groups.entries()]
    .map(([name, value]) => ({ name, value, percent: Math.round((value / total) * 100) }))
    .sort((a, b) => b.value - a.value)
})

/* ================================================================
   专家职称 / 陪护职位占比 + 人力配比
   - 人员按 id 去重（与 expertCount / caregiverCount 同口径）
   - 每人取字典映射后的中文职称，按人数降序分组
   ================================================================ */
interface TitleShare {
  name: string
  value: number
  percent: number
  color: string
}

const EXPERT_TITLE_COLORS: Record<string, string> = {
  主任医师: '#38e1ff',
  副主任医师: '#22d3a7',
  主治医师: '#8b5cf6',
  康复师: '#f5a524',
  教授: '#4f8cff',
  其他: '#a8c2de',
}

const CAREGIVER_POSITION_COLORS: Record<string, string> = {
  陪护主管: '#38e1ff',
  护理主管: '#4f8cff',
  高级陪护员: '#22d3a7',
  陪护员: '#8b5cf6',
  康复护理师: '#f5a524',
  心理辅导师: '#ff5c7c',
  其他: '#a8c2de',
}

const FALLBACK_COLORS = ['#38e1ff', '#22d3a7', '#8b5cf6', '#f5a524', '#ff5c7c', '#4f8cff']
/** 后端未维护职称/职位时的兜底模拟值（按人员 id 稳定分配，保证图例不出现空项） */
const EXPERT_TITLES = ['主任医师', '副主任医师', '主治医师', '康复师']
const CAREGIVER_POSITIONS = ['陪护主管', '护理主管', '高级陪护员', '陪护员', '康复护理师', '心理辅导师']

function simulatedTitle(id: number, kind: 'expertTitle' | 'caregiverPosition'): string {
  const list = kind === 'expertTitle' ? EXPERT_TITLES : CAREGIVER_POSITIONS
  const index = Math.abs(Number(id) || 0) % list.length
  return list[index]
}

/** 职称/职位展示文案：优先取后端真实值，缺失或无法识别时用模拟值补齐 */
function resolveTitle(id: number, raw: string | undefined, kind: 'expertTitle' | 'caregiverPosition') {
  const text = (raw || '').trim()
  if (!text) return simulatedTitle(id, kind)
  const mapped = statusText(text, kind)
  if (mapped !== '-' && mapped !== '其他') return mapped
  return /[\u4e00-\u9fa5]/.test(text) ? text : simulatedTitle(id, kind)
}

function buildTitleShares(
  list: Person[],
  kind: 'expertTitle' | 'caregiverPosition',
  colors: Record<string, string>,
): TitleShare[] {
  const titleById = new Map<number, string>()
  list.forEach((p) => {
    if (!titleById.has(p.id)) titleById.set(p.id, p.title || '')
  })
  const groups = new Map<string, number>()
  titleById.forEach((title, id) => {
    const name = resolveTitle(id, title, kind)
    groups.set(name, (groups.get(name) || 0) + 1)
  })
  const total = titleById.size || 1
  return [...groups.entries()]
    .map(([name, value]) => ({ name, value, percent: Math.round((value / total) * 100) }))
    .sort((a, b) => b.value - a.value)
    .map((item, i) => ({
      ...item,
      color: colors[item.name] || FALLBACK_COLORS[i % FALLBACK_COLORS.length],
    }))
}

function donutStyle(shares: TitleShare[]) {
  const total = shares.reduce((sum, s) => sum + s.value, 0)
  if (!total) return { background: 'rgba(86, 148, 220, 0.16)' }
  let acc = 0
  const stops = shares.map((s) => {
    const start = (acc / total) * 100
    acc += s.value
    return `${s.color} ${start.toFixed(2)}% ${((acc / total) * 100).toFixed(2)}%`
  })
  return { background: `conic-gradient(${stops.join(', ')})` }
}

const allExperts = computed(() => statElders.value.flatMap((e) => e.experts || []))
const allCaregivers = computed(() => statElders.value.flatMap((e) => e.caregivers || []))

const expertShares = computed(() => buildTitleShares(allExperts.value, 'expertTitle', EXPERT_TITLE_COLORS))
const caregiverShares = computed(() =>
  buildTitleShares(allCaregivers.value, 'caregiverPosition', CAREGIVER_POSITION_COLORS),
)
const expertDonut = computed(() => donutStyle(expertShares.value))
const caregiverDonut = computed(() => donutStyle(caregiverShares.value))

/** 平均 1 位专家负责的老人数；无专家或老人时显示 — */
const avgEldersPerExpert = computed(() => {
  if (!expertCount.value || !elderCount.value) return '—'
  return (elderCount.value / expertCount.value).toFixed(1)
})

/** 平均 1 位老人配有的陪护数；无老人时显示 — */
const avgCaregiversPerElder = computed(() => {
  if (!caregiverCount.value || !elderCount.value) return '—'
  return (caregiverCount.value / elderCount.value).toFixed(1)
})

/** 三维地图各区域的人数口径（只用于标签排序，数字在右侧面板） */
const regionStats = computed<RegionStat[]>(() => {
  const geo = sceneGeo.value
  if (!geo) return []
  const list = currentElders.value
  return geo.features.map((feature) => ({
    adcode: String(feature.properties.adcode),
    name: feature.properties.name,
    approved: list.filter((e) => (e.address || '').includes(feature.properties.name)).length,
    pending: 0,
    warnings: 0,
    pendingCreate: 0,
    pendingDispose: 0,
  }))
})

/**
 * 非标准行政区（如"高新区"）：既不在 GeoJSON 里，也没有标准边界，
 * 只要它的地址关键词落不到任何区县，就以按钮形式补一个可下钻的节点。
 */
const syntheticRegions = computed(() => {
  if (viewLevel.value !== 2) return []
  const names = (sceneGeo.value?.features || []).map((f) => f.properties.name)
  const parentKeywords = nodes.value.map((n) => n.keyword).filter(Boolean)
  const extras = new Map<string, number>()
  currentElders.value.forEach((e) => {
    const address = e.address || ''
    if (names.some((n) => address.includes(n))) return
    const token = extractDistrictToken(address, parentKeywords)
    if (token) extras.set(token, (extras.get(token) || 0) + 1)
  })
  return [...extras.entries()].map(([name, count]) => ({ name, count }))
})

/** 地址去掉楼栋号后的"小区名"（同时作为地理编码与分组键） */
function communityKey(address: string): string {
  const raw = (address || '').trim()
  if (!raw) return ''
  return raw.replace(/\d+\s*[栋幢号].*$/, '').trim()
}

/** 小区名去掉省/市/区/县前缀，便于展示 */
function communityShort(key: string): string {
  const i = Math.max(
    key.lastIndexOf('省'),
    key.lastIndexOf('市'),
    key.lastIndexOf('区'),
    key.lastIndexOf('县'),
  )
  return i >= 0 ? key.slice(i + 1) : key
}

/** 从地址里截取"区/县"级关键词（先去掉上一级省/市关键词） */
function extractDistrictToken(address: string, parentKeywords: string[]): string {
  let tail = address || ''
  parentKeywords.forEach((k) => {
    const i = tail.indexOf(k)
    if (i >= 0) tail = tail.slice(i + k.length)
  })
  tail = tail.replace(/^(市辖区|市本级)/, '')
  const matched = tail.match(/^[\u4e00-\u9fa5]{2,8}?(?:新区|开发区|区|县)/)
  return matched ? matched[0] : ''
}

function genderColor(gender: string) {
  return (gender || '').toUpperCase() === 'FEMALE' ? '#ff5c7c' : '#4f8cff'
}

/** 等两帧：用于让某个 DOM 状态先被真实绘制一次，再触发 CSS 过渡 */
function nextFrame() {
  return new Promise<void>((resolve) => {
    requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
  })
}

/* ================================================================
   接口
   ================================================================ */
async function loadElders() {
  try {
    const res = await request.get('/map/elders')
    elders.value = res.data?.data || []
  } catch {
    // 网络异常时保留已有数据，避免地图统计被瞬间清空
  } finally {
    eldersLoaded.value = true
  }
}

/* ----------------------------------------------------------------
   与后端实时同步：前端在其他页面新增/编辑老人、专家、陪护后，
   回到本页（窗口重新聚焦 / 标签页重新可见）即重新拉取数据库最新数据
   ---------------------------------------------------------------- */
let syncTimer: ReturnType<typeof setTimeout> | null = null
let syncing = false

async function syncElders() {
  if (syncing || loading.value) return
  syncing = true
  try {
    const res = await request.get('/map/elders')
    const next: MapElder[] = res.data?.data || []
    if (JSON.stringify(next) === JSON.stringify(elders.value)) return
    elders.value = next
    eldersLoaded.value = true
    // 高德层需要重绘光点；保持当前视野不跳动
    if (isAmapLevel.value && map) await renderElderPoints(false)
  } catch {
    // 后端暂不可用时保留当前展示
  } finally {
    syncing = false
  }
}

function scheduleSync() {
  if (syncTimer) clearTimeout(syncTimer)
  syncTimer = setTimeout(() => {
    syncTimer = null
    void syncElders()
  }, 300)
}

function onWindowFocus() {
  scheduleSync()
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible') scheduleSync()
}

/* ================================================================
   三维地图数据源（全国省界 / 江西各市 / 南昌区县）
   ================================================================ */
async function resolveGeoFor(list: RegionNode[]): Promise<GeoCollection | null> {
  const level = list.length - 1
  if (level === 0) return chinaGeo
  if (list[1]?.name !== JIANGXI) return null
  if (level === 1) return jiangxiGeo
  if (level === 2) {
    if (list[2]?.name !== NANCHANG) return null
    return loadCityGeo(NANCHANG_CODE)
  }
  return null
}

/* ================================================================
   渲染：三级三维自绘地图 / 区县高德卫星图
   ================================================================ */
async function refresh(keepActive = false) {
  loading.value = true
  mapError.value = ''
  geoHint.value = ''
  emptyHint.value = false
  if (!keepActive) activeCommunity.value = ''

  try {
    // 每次切换区域都以后端数据库为准，确保前端刚添加/修改的数据立即可见
    await loadElders()

    if (isAmapLevel.value) {
      // 进入区县：销毁三维场景，按需创建高德；容器先从 0 淡入，避免牌片一帧内直接砸上去
      sceneGeo.value = null
      sceneMapName.value = ''
      amapReady.value = false
      await nextTick()
      const ready = await ensureMap()
      if (!ready) return
      // 从后台返回时已恢复原视野，不再自动 fitView 覆盖
      await renderElderPoints(pendingRestoreView === null)
      // 等两帧，让 opacity:0 的状态真实绘制过一次，后面的过渡才有起点
      await nextFrame()
      amapReady.value = true
      return
    }

    // 全国/省/市：完全不创建高德实例，只用 Three.js 场景
    destroyMap()
    const geo = await resolveGeoFor(nodes.value)
    if (!geo) {
      sceneGeo.value = null
      geoHint.value = '该区域暂未接入三维地图数据（当前覆盖 江西省 → 南昌市）'
      return
    }
    sceneMapName.value = nodes.value
      .map((n) => n.keyword)
      .filter(Boolean)
      .join('-')
      .concat(`@${sceneLevel.value}`)
    sceneGeo.value = geo
  } catch {
    geoHint.value = '区域数据加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

/* ================================================================
   高德地图：只在区县层创建，返回上级立即销毁
   ================================================================ */
async function ensureMap(): Promise<boolean> {
  if (map) return true
  if (!mapEl.value) return false

  const env = import.meta.env as unknown as Record<string, string | undefined>
  const key = env.VITE_AMAP_KEY || ''
  if (!key) {
    mapError.value = '未配置高德地图 Key（frontend/.env.local 的 VITE_AMAP_KEY）'
    return false
  }
  ;(window as any)._AMapSecurityConfig = {
    securityJsCode: env.VITE_AMAP_SECURITY_CODE || '',
  }

  if (!AMap) {
    try {
      AMap = await AMapLoader.load({ key, version: '2.0', plugins: AMAP_PLUGINS })
    } catch {
      mapError.value = '高德地图脚本加载失败，请检查网络或 Key 配置'
      return false
    }
  }

  map = new AMap.Map(mapEl.value, {
    zoom: pendingRestoreView?.zoom ?? 12,
    center: pendingRestoreView?.center ?? [115.9, 28.68],
    viewMode: '2D',
    mapStyle: isSatellite.value ? MAP_STYLE_DARK : MAP_STYLE_LIGHT,
  })
  // 只显示国内：限制可拖动范围，避免拖到境外
  map.setLimitBounds(new AMap.Bounds(new AMap.LngLat(73, 3), new AMap.LngLat(136, 54)))
  satelliteLayer = new AMap.TileLayer.Satellite()
  // 默认卫星图，标准图由工具栏手动切换
  satelliteLayer.setMap(isSatellite.value ? map : null)
  geocoder = new AMap.Geocoder({ city: NANCHANG })
  infoWindow = new AMap.InfoWindow({ offset: new AMap.Pixel(0, -16) })
  return true
}

function destroyMap() {
  amapReady.value = false
  visibleElders.value = []
  viewportHandler = null
  if (!map) return
  try {
    infoWindow?.close?.()
    map.clearMap?.()
    map.destroy()
  } catch {
    /* 高德实例可能已被页面卸载销毁，忽略 */
  }
  map = null
  overlays = []
  satelliteLayer = null
  geocoder = null
  infoWindow = null
}

/* ================================================================
   最后一级：小区光点（全部老人均落点，视野范围决定右侧统计）
   ================================================================ */
async function renderElderPoints(fitView = true) {
  if (!map) return
  const all = elders.value
  if (!all.length) {
    emptyHint.value = true
    return
  }

  const drilledIds = new Set(currentElders.value.map((e) => e.id))
  elderPositions.clear()
  // 重复进入高德层时先清掉旧覆盖物，避免残留上一轮光点
  if (overlays.length) {
    try {
      map.remove(overlays)
    } catch {
      /* 地图刚重建时的旧覆盖物可能已失效，忽略 */
    }
    overlays = []
  }

  const groups = new Map<string, MapElder[]>()
  all.forEach((e) => {
    const key = communityKey(e.address) || '地址未填写'
    const arr = groups.get(key) || []
    arr.push(e)
    groups.set(key, arr)
  })

  let resolved = 0
  /** 刚钻入区县对应的光点，用于把初始视野聚焦到该区县 */
  const drilledOverlays: any[] = []
  await Promise.all(
    [...groups.entries()].map(async ([key, group]) => {
      const center = await geocode(key)
      if (!center || !map) return
      resolved += group.length
      const offsets = ringOffsets(group.length)
      const inDrilled = group.some((e) => drilledIds.has(e.id))
      group.forEach((elder, i) => {
        elderPositions.set(elder.id, center)
        const color = genderColor(elder.gender)
        const dot = new AMap.Marker({
          position: center,
          anchor: 'center',
          offset: new AMap.Pixel(offsets[i][0], offsets[i][1]),
          zIndex: 140,
          cursor: 'pointer',
          bubble: true,
          content:
            '<span style="display:block;width:11px;height:11px;border-radius:50%;' +
            `border:1.5px solid #eaf9ff;background:${color};box-shadow:0 0 10px ${color}"></span>`,
        })
        dot.on('click', () => openElderInfo(elder, key, center))
        overlays.push(dot)
        if (inDrilled) drilledOverlays.push(dot)
      })

      const label = new AMap.Text({
        text: communityShort(key) || key,
        position: center,
        anchor: 'bottom-center',
        zIndex: 130,
        style: {
          padding: '1px 6px',
          borderRadius: '4px',
          border: '1px solid rgba(56,225,255,0.3)',
          backgroundColor: 'rgba(4,12,26,0.66)',
          color: '#bcd9f5',
          fontSize: '11px',
          whiteSpace: 'nowrap',
        },
      })
      overlays.push(label)
      if (inDrilled) drilledOverlays.push(label)
    }),
  )

  if (!resolved) {
    emptyHint.value = false
    geoHint.value = '地址解析失败，暂无法在地图上定位'
    return
  }
  if (!map) return
  if (overlays.length) map.add(overlays)
  // 初始视野仍聚焦在刚钻入的区县；之后缩放/拖动，右侧统计跟随视野实时变化
  const fitTargets = drilledOverlays.length ? drilledOverlays : overlays
  if (fitView && fitTargets.length) map.setFitView(fitTargets, false, [64, 64, 80, 80], 16)
  bindViewportListener()
  updateVisibleElders()
}

/** 监听地图视野变化，实时刷新右侧统计（缩放/拖动都会触发） */
function bindViewportListener() {
  if (!map || viewportHandler) return
  viewportHandler = () => updateVisibleElders()
  map.on('moveend', viewportHandler)
  map.on('zoomend', viewportHandler)
}

/** 当前地图可视范围（经纬度矩形）内的老人 */
function updateVisibleElders() {
  if (!map) return
  const bounds = map.getBounds?.()
  if (!bounds) return
  const sw = bounds.getSouthWest()
  const ne = bounds.getNorthEast()
  const minLng = Math.min(sw.lng, ne.lng)
  const maxLng = Math.max(sw.lng, ne.lng)
  const minLat = Math.min(sw.lat, ne.lat)
  const maxLat = Math.max(sw.lat, ne.lat)
  const list: MapElder[] = []
  elders.value.forEach((e) => {
    const pos = elderPositions.get(e.id)
    if (!pos) return
    if (pos[0] >= minLng && pos[0] <= maxLng && pos[1] >= minLat && pos[1] <= maxLat) list.push(e)
  })
  visibleElders.value = list
}

/** 同一小区多人：按像素环形排布，避免光点重叠 */
function ringOffsets(count: number): Array<[number, number]> {
  if (count <= 1) return [[0, 0]]
  const radius = count <= 4 ? 16 : count <= 8 ? 24 : 32
  return Array.from({ length: count }, (_, i) => {
    const angle = (Math.PI * 2 * i) / count - Math.PI / 2
    return [Math.cos(angle) * radius, Math.sin(angle) * radius] as [number, number]
  })
}

/* ================================================================
   地理编码
   ================================================================ */
function geocode(address: string): Promise<[number, number] | null> {
  if (!address) return Promise.resolve(null)
  const cached = geocodeCache.get(address)
  if (cached) return Promise.resolve(cached)
  return new Promise((resolve) => {
    geocoder.getLocation(address, (status: string, result: any) => {
      const location = result?.geocodes?.[0]?.location
      if (status === 'complete' && location) {
        const pos: [number, number] = [location.lng, location.lat]
        geocodeCache.set(address, pos)
        resolve(pos)
      } else {
        resolve(null)
      }
    })
  })
}

/* ================================================================
   InfoWindow
   ================================================================ */
function openElderInfo(elder: MapElder, community: string, position: [number, number]) {
  activeCommunity.value = communityShort(community) || community
  infoWindow.setContent(buildInfoContent(elder, community))
  infoWindow.open(map, position)
}

function buildInfoContent(elder: MapElder, community: string) {
  const box = document.createElement('div')
  box.className = 'map-iw'

  const title = document.createElement('div')
  title.className = 'map-iw__title'
  title.textContent = `${elder.name}（${elder.age ?? '—'} 岁 · ${
    (elder.gender || '').toUpperCase() === 'FEMALE' ? '女' : '男'
  }）`
  box.appendChild(title)

  const rows: Array<[string, string]> = [
    ['小区', communityShort(community) || community],
    ['地址', elder.address || '—'],
    [
      '服务专家',
      elder.experts?.length ? elder.experts.map((p) => p.name).join('、') : '暂未分配',
    ],
    [
      '服务陪护',
      elder.caregivers?.length ? elder.caregivers.map((p) => p.name).join('、') : '暂未分配',
    ],
  ]
  rows.forEach(([label, value]) => {
    const row = document.createElement('div')
    row.className = 'map-iw__row'
    const l = document.createElement('span')
    l.className = 'map-iw__label'
    l.textContent = label
    const v = document.createElement('span')
    v.className = 'map-iw__value'
    v.textContent = value
    row.appendChild(l)
    row.appendChild(v)
    box.appendChild(row)
  })

  const link = document.createElement('a')
  link.className = 'map-iw__link'
  link.href = '#'
  link.textContent = '查看档案'
  link.addEventListener('click', (ev) => {
    ev.preventDefault()
    infoWindow.close()
    // 带上老人 id，基础档案页打开后自动弹出该老人的详情
    router.push({ path: ELDER_LIST_PATH, query: { elderId: String(elder.id) } })
  })
  box.appendChild(link)

  return box
}

/* ================================================================
   交互
   ================================================================ */
function onRegionSelect(stat: RegionStat) {
  void drillTo(stat.name)
}

async function drillTo(name: string) {
  const next = [...nodes.value, { name, keyword: name }]
  // 三级三维地图下钻前先确认下一层有数据，避免进到空白层
  if (next.length - 1 < 3) {
    const geo = await resolveGeoFor(next)
    if (!geo) {
      geoHint.value = `「${name}」暂未接入三维地图数据（当前覆盖 江西省 → 南昌市）`
      return
    }
  }
  nodes.value = next
  await refresh()
}

function jumpTo(index: number) {
  if (index >= nodes.value.length - 1) return
  nodes.value = nodes.value.slice(0, index + 1)
  void refresh()
}

function goUp() {
  if (nodes.value.length <= 1) return
  nodes.value = nodes.value.slice(0, -1)
  void refresh()
}

function setSatellite(on: boolean) {
  isSatellite.value = on
  if (!satelliteLayer || !map) return
  if (on) satelliteLayer.setMap(map)
  else satelliteLayer.setMap(null)
  map.setMapStyle?.(on ? MAP_STYLE_DARK : MAP_STYLE_LIGHT)
}

function onWindowResize() {
  map?.resize?.()
}

onMounted(async () => {
  window.addEventListener('resize', onWindowResize)
  window.addEventListener('focus', onWindowFocus)
  document.addEventListener('visibilitychange', onVisibilityChange)

  // 从后台点击“返回地图预览大屏”：恢复跳转前所在的层级与视野
  const restoreRequested = route.query.restore === '1'
  if (restoreRequested) {
    const saved = readMapState()
    if (saved?.nodes?.length) {
      nodes.value = saved.nodes
      activeCommunity.value = saved.activeCommunity || ''
      isSatellite.value = saved.isSatellite !== false
      if (saved.center && typeof saved.zoom === 'number') {
        pendingRestoreView = { center: saved.center, zoom: saved.zoom }
      }
    }
    void router.replace({ path: route.path })
  }

  await refresh(restoreRequested)
  pendingRestoreView = null
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onWindowResize)
  window.removeEventListener('focus', onWindowFocus)
  document.removeEventListener('visibilitychange', onVisibilityChange)
  if (syncTimer) clearTimeout(syncTimer)
  saveMapState()
  destroyMap()
  sceneGeo.value = null
})
</script>

<style scoped>
.bs-map {
  grid-template-columns: minmax(0, 7fr) minmax(0, 3fr);
  grid-template-rows: auto minmax(0, 1fr);
}

/* ===== 顶部工具条 ===== */
.map-toolbar {
  grid-column: 1 / -1;
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-height: 40px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid var(--bs-border);
  background: linear-gradient(180deg, rgba(22, 44, 76, 0.6) 0%, rgba(8, 18, 34, 0.45) 100%);
  backdrop-filter: blur(10px);
  animation: bs-rise 0.5s cubic-bezier(0.2, 0.9, 0.3, 1) both;
}

.map-toolbar__right {
  position: absolute;
  right: 12px;
  top: 50%;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  gap: 10px;
}

.map-crumb {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--bs-dim);
  min-width: 0;
  overflow: hidden;
}

.map-crumb__item {
  border: none;
  background: transparent;
  padding: 2px 2px;
  font-size: 12.5px;
  color: var(--bs-sub);
  cursor: pointer;
  border-radius: 4px;
  white-space: nowrap;
  transition: color 0.2s ease, background 0.2s ease;
}

.map-crumb__item:hover {
  color: #9df3ff;
  background: rgba(56, 225, 255, 0.08);
}

.map-crumb__item.is-current {
  color: var(--bs-cyan);
  font-weight: 700;
  cursor: default;
}

.map-crumb__sep {
  color: var(--bs-faint);
}

.map-switch {
  display: inline-flex;
  padding: 2px;
  border-radius: 8px;
  border: 1px solid rgba(86, 148, 220, 0.26);
  background: rgba(6, 14, 28, 0.6);
}

.map-switch button {
  border: none;
  background: transparent;
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 12px;
  color: var(--bs-dim);
  cursor: pointer;
  transition: all 0.2s ease;
}

.map-switch button.is-active {
  color: #eaf9ff;
  background: linear-gradient(180deg, rgba(56, 225, 255, 0.24) 0%, rgba(56, 225, 255, 0.08) 100%);
  box-shadow: inset 0 0 0 1px rgba(56, 225, 255, 0.32);
}

/* ===== 地图区 ===== */
.map-stage {
  position: relative;
  padding: 8px;
  overflow: hidden;
}

.map-box {
  position: relative;
  flex: 1;
  width: 100%;
  min-height: 0;
  border-radius: 8px;
  overflow: hidden;
  /* 不铺白色/浅色底：背景完全透明，直接透出大屏的深色底与面板渐变，
     地图主体靠提亮后的地形与柔蓝轮廓突出；只留一圈极淡的描边收边 */
  background: transparent;
  box-shadow: inset 0 0 0 1px rgba(86, 148, 220, 0.12);
}

.map-layer {
  position: absolute;
  inset: 0;
}

/* 区县高德层：与三维层交接时同样淡入，不要一帧内直接换图 */
.map-layer--amap {
  opacity: 0;
  transition: opacity 0.32s cubic-bezier(0.33, 1, 0.68, 1);
}

.map-layer--amap.is-ready {
  opacity: 1;
}

.map-mask,
.map-tip,
.map-empty {
  position: absolute;
  z-index: 6;
  left: 50%;
  transform: translateX(-50%);
  padding: 8px 16px;
  border-radius: 8px;
  border: 1px solid rgba(86, 148, 220, 0.22);
  background: rgba(6, 18, 34, 0.84);
  box-shadow: 0 10px 24px -18px rgba(0, 0, 0, 0.85);
  font-size: 12.5px;
  color: var(--bs-sub);
  white-space: nowrap;
}

.map-mask {
  top: 45%;
  border-color: rgba(255, 92, 124, 0.4);
  color: #ff9bb0;
}

.map-tip {
  top: 14px;
}

.map-empty {
  top: 45%;
  color: #f5b954;
  border-color: rgba(245, 165, 36, 0.4);
}

/* ===== 非标准行政区兜底入口 ===== */
.map-synthetic {
  position: absolute;
  z-index: 6;
  right: 20px;
  top: 16px;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 8px;
  border-radius: 8px;
  border: 1px solid rgba(245, 165, 36, 0.32);
  background: rgba(8, 22, 40, 0.84);
  box-shadow: 0 10px 24px -18px rgba(0, 0, 0, 0.85);
  font-size: 11.5px;
  color: var(--bs-sub);
}

.map-synthetic__title {
  color: #f5b954;
}

.map-synthetic__btn {
  border: 1px solid rgba(245, 165, 36, 0.45);
  background: rgba(245, 165, 36, 0.16);
  color: #f7c56a;
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11.5px;
  cursor: pointer;
  transition: background 0.2s ease, color 0.2s ease;
}

.map-synthetic__btn:hover {
  background: rgba(245, 165, 36, 0.28);
  color: #ffe1a3;
}

.map-legend {
  position: absolute;
  z-index: 6;
  left: 20px;
  bottom: 18px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 5px 10px;
  border-radius: 8px;
  border: 1px solid rgba(86, 148, 220, 0.2);
  background: rgba(6, 18, 34, 0.78);
  box-shadow: 0 10px 24px -18px rgba(0, 0, 0, 0.85);
  font-size: 11.5px;
  color: var(--bs-sub);
}

.map-legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.map-legend i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 0 1px rgba(6, 18, 34, 0.9);
}

.map-legend__hint {
  color: var(--bs-dim);
}

/* ===== 右侧统计 ===== */
.map-side__body {
  flex-direction: column;
  gap: 12px;
  overflow-x: hidden;
  overflow-y: auto;
  scrollbar-width: thin;
  scrollbar-color: rgba(86, 148, 220, 0.35) transparent;
}

.map-side__body::-webkit-scrollbar {
  width: 4px;
}

.map-side__body::-webkit-scrollbar-thumb {
  background: rgba(86, 148, 220, 0.35);
  border-radius: 2px;
}

.map-stat {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.map-stat__item {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 9px 10px 9px 12px;
  border-radius: 9px;
  border: 1px solid var(--bs-border);
  background: linear-gradient(180deg, rgba(20, 40, 70, 0.6) 0%, rgba(8, 18, 34, 0.55) 100%);
  overflow: hidden;
}

.map-stat__item::before {
  content: '';
  position: absolute;
  left: 0;
  top: 18%;
  bottom: 18%;
  width: 3px;
  border-radius: 3px;
  background: var(--c);
  box-shadow: 0 0 12px var(--c);
}

.map-stat__label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  letter-spacing: 0.6px;
  color: #a8c2de;
  white-space: nowrap;
}

.map-stat__item b {
  font-family: 'DIN Alternate', 'Bahnschrift', 'Arial Narrow', Arial, sans-serif;
  font-size: 22px;
  font-weight: 700;
  color: #f2faff;
  font-variant-numeric: tabular-nums;
  transition: color 0.25s ease;
}

.map-ratio {
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex: 1 1 132px;
  min-height: 120px;
  overflow: hidden;
}

.map-ratio__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
  color: var(--bs-dim);
}

.map-ratio__head b {
  color: var(--bs-cyan);
  font-weight: 700;
}

.map-ratio__list {
  display: flex;
  flex-direction: column;
  gap: 9px;
  flex: 1;
  min-height: 0;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow: auto;
}

.map-ratio__row {
  display: flex;
  align-items: baseline;
  gap: 6px;
  font-size: 11.5px;
  color: var(--bs-sub);
  min-width: 0;
}

.map-ratio__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.map-ratio__row b {
  font-size: 12.5px;
  color: #eaf7ff;
  font-variant-numeric: tabular-nums;
}

.map-ratio__row em {
  flex: 0 0 38px;
  font-style: normal;
  text-align: right;
  color: #7d97b4;
  font-variant-numeric: tabular-nums;
}

.map-ratio__bar {
  margin-top: 4px;
  height: 4px;
  border-radius: 3px;
  background: rgba(86, 148, 220, 0.14);
  overflow: hidden;
}

.map-ratio__bar i {
  display: block;
  height: 100%;
  width: var(--w, 0%);
  border-radius: 3px;
  background: linear-gradient(90deg, rgba(56, 225, 255, 0.5), var(--bs-cyan));
  box-shadow: 0 0 10px rgba(56, 225, 255, 0.6);
  transition: width 0.5s cubic-bezier(0.2, 0.9, 0.3, 1);
}

.map-ratio__empty {
  margin: 0;
  font-size: 11.5px;
  color: var(--bs-faint);
}

/* ===== 专家职称 / 陪护职称环形图 ===== */
.map-donut {
  flex: 0 0 auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--bs-border);
  background: linear-gradient(180deg, rgba(20, 40, 70, 0.5) 0%, rgba(8, 18, 34, 0.45) 100%);
}

.map-donut__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
  color: var(--bs-dim);
}

.map-donut__head b {
  color: var(--bs-cyan);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.map-donut__main {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 90px;
}

.map-donut__ring {
  flex: 0 0 88px;
  width: 88px;
  height: 88px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  box-shadow: 0 0 18px -6px rgba(56, 225, 255, 0.4);
}

.map-donut__hole {
  width: 60px;
  height: 60px;
  border-radius: 50%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  background: radial-gradient(circle at 50% 35%, rgba(20, 44, 78, 0.98), rgba(7, 16, 31, 0.98));
  box-shadow: inset 0 0 0 1px rgba(86, 148, 220, 0.18);
}

.map-donut__hole b {
  font-family: 'DIN Alternate', 'Bahnschrift', 'Arial Narrow', Arial, sans-serif;
  font-size: 20px;
  line-height: 1;
  color: #f2faff;
  font-variant-numeric: tabular-nums;
}

.map-donut__hole em {
  font-style: normal;
  font-size: 10px;
  color: var(--bs-dim);
}

.map-donut__legend {
  flex: 1;
  min-width: 0;
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.map-donut__legend li {
  display: grid;
  grid-template-columns: 7px minmax(0, 1fr) auto 34px;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  line-height: 1.35;
  color: var(--bs-sub);
}

.map-donut__legend i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

.map-donut__legend span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.map-donut__legend b {
  color: #eaf7ff;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.map-donut__legend em {
  font-style: normal;
  text-align: right;
  color: #7d97b4;
  font-variant-numeric: tabular-nums;
}

.map-donut__empty {
  flex: 1;
  margin: 0;
  font-size: 11.5px;
  color: var(--bs-faint);
}

.map-donut__avg {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding-top: 7px;
  border-top: 1px dashed rgba(86, 148, 220, 0.18);
  font-size: 11.5px;
  color: var(--bs-dim);
}

.map-donut__avg b {
  font-family: 'DIN Alternate', 'Bahnschrift', 'Arial Narrow', Arial, sans-serif;
  font-size: 18px;
  line-height: 1;
  color: var(--bs-cyan);
  font-variant-numeric: tabular-nums;
}

.map-donut + .map-donut .map-donut__avg b {
  color: var(--bs-mint);
}

@media (max-width: 1360px) {
  .map-stat__item b {
    font-size: 19px;
  }
  .map-legend__hint {
    display: none;
  }
  .map-donut__ring {
    flex-basis: 78px;
    width: 78px;
    height: 78px;
  }
  .map-donut__hole {
    width: 54px;
    height: 54px;
  }
  .map-donut__hole b {
    font-size: 17px;
  }
}
</style>

<!-- 高德覆盖物是动态插入的 DOM，scoped 样式命中不到，这里单独给 InfoWindow 用 -->
<style>
#elderMap .amap-info-content {
  background: transparent;
  padding: 0;
  box-shadow: none;
}

.map-iw {
  min-width: 248px;
  max-width: 320px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 11px 13px;
  border-radius: 10px;
  border: 1px solid rgba(56, 225, 255, 0.42);
  background: linear-gradient(180deg, rgba(12, 28, 50, 0.97) 0%, rgba(6, 14, 28, 0.97) 100%);
  box-shadow: 0 18px 40px -18px rgba(0, 0, 0, 0.9), 0 0 22px -8px rgba(56, 225, 255, 0.6);
  color: #e9f3ff;
  font-family: 'PingFang SC', 'Microsoft YaHei', 'Helvetica Neue', Arial, sans-serif;
}

.map-iw__title {
  font-size: 13px;
  font-weight: 700;
  color: #eaf9ff;
  padding-bottom: 5px;
  border-bottom: 1px solid rgba(86, 148, 220, 0.22);
}

.map-iw__row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 11.5px;
  line-height: 1.5;
}

.map-iw__label {
  flex: 0 0 52px;
  color: #6d8aac;
}

.map-iw__value {
  flex: 1;
  min-width: 0;
  color: #d5e9ff;
  word-break: break-all;
}

.map-iw__link {
  align-self: flex-start;
  margin-top: 2px;
  font-size: 12px;
  color: #38e1ff;
  text-decoration: none;
  border-bottom: 1px dashed rgba(56, 225, 255, 0.55);
  cursor: pointer;
}

.map-iw__link:hover {
  color: #9df3ff;
}
</style>
