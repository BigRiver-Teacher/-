<template>
  <BigScreenShell active="map">
    <main class="bs-main bs-map">
      <!-- ===== 顶部：面包屑 + 返回上级 + 底图切换 ===== -->
      <div class="map-toolbar">
        <div class="map-crumb">
          <template v-for="(node, i) in nodes" :key="node.adcode">
            <button
              type="button"
              class="map-crumb__item"
              :class="{ 'is-current': i === viewLevel }"
              @click="jumpTo(i)"
            >
              {{ node.name }}
            </button>
            <span v-if="i < viewLevel" class="map-crumb__sep">/</span>
          </template>
        </div>

        <div class="map-toolbar__right">
          <select
            v-if="choices.length && scene"
            class="map-choices"
            aria-label="选择下级行政区"
            @change="selectChoice"
          >
            <option value="">区域列表（{{ choices.length }}）</option>
            <option v-for="node in choices" :key="node.adcode" :value="node.adcode">
              {{ node.name }}
            </option>
          </select>
          <button type="button" class="bs-btn" :disabled="viewLevel <= 0" @click="goUp">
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
            v-if="scene"
            class="map-layer"
            :geo="scene.geo"
            :dem="scene.dem"
            :regions="regions"
            :level="scene.level"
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
            @contextmenu.capture="amapInstance.selectAtContextMenu"
          ></div>
        </div>

        <div v-if="mapError" class="map-mask" role="alert">
          {{ mapError }} <button class="bs-btn" @click="retry()">重试</button>
        </div>
        <div v-else-if="loading" class="map-tip">地图数据加载中…</div>
        <div v-else-if="scene && !scene.dem" class="map-tip" role="alert">
          高程加载失败，已显示立体轮廓
          <button class="bs-btn" @click="openRegion(current.adcode)">重试</button>
        </div>
        <div v-else-if="scene && localOnly" class="map-tip">
          {{ current.name }}暂无下级边界，当前显示{{
            current.level === 'province' ? '省级' : '市级'
          }}地形
          <button class="bs-btn" @click="openRegion(current.adcode, true)">进入高德地图</button>
        </div>
        <div v-else-if="isAmapLevel && !amapReady" class="map-tip">正在打开高德地图…</div>
        <div v-else-if="isAmapLevel && locating" class="map-tip">正在定位老人地址…</div>
        <div v-else-if="isAmapLevel && loaded && !loadFailed && !elderCount" class="map-tip">
          当前视野暂无老人点位
        </div>

        <div class="map-legend" :class="{ 'map-legend--local': isAmapLevel }">
          <template v-if="isAmapLevel">
            <span><i style="--c: #4f8cff"></i>男</span>
            <span><i style="--c: #ff5c7c"></i>女</span>
          <span class="map-legend__hint">点击光点查看档案</span>
          <span v-if="nearby.length" class="map-legend__hint">右键周边区县切换</span>
          </template>
          <template v-else>
            <span><i style="--c: #3f7f80"></i>三维地形</span>
            <details class="map-legend__source">
              <summary>数据来源 · DataV / Mapzen</summary>
              <div>
                行政边界由阿里云 DataV 提供<br />高程来自 AWS Open Data 上的 Mapzen Terrain Tiles<br />SRTM、GMTED2010
                由美国地质调查局（USGS）提供<br />ETOPO1 由美国国家海洋和大气管理局（NOAA）提供
              </div>
            </details>
            <span class="map-legend__hint">点击区域下钻</span>
          </template>
        </div>
      </section>

      <!-- ===== 右 30%：当前区域统计 ===== -->
      <aside class="bs-panel map-side" style="--d: 0.08s">
        <header class="bs-panel__head">
          <span class="bs-panel__title">{{ isAmapLevel ? '当前视野统计' : '当前区域统计' }}</span>
          <span v-if="!isAmapLevel" class="bs-panel__tag">{{ currentRegionName }}</span>
        </header>
        <div class="bs-panel__body map-side__body">
          <div class="map-stat">
            <div class="map-stat__item" style="--c: #38e1ff">
              <span class="map-stat__label"
                ><el-icon><User /></el-icon>老人数</span
              >
              <b>{{ elderCount }}</b>
            </div>
            <div class="map-stat__item" style="--c: #22d3a7">
              <span class="map-stat__label"
                ><el-icon><FirstAidKit /></el-icon>专家数</span
              >
              <b>{{ expertCount }}</b>
            </div>
            <div class="map-stat__item" style="--c: #8b5cf6">
              <span class="map-stat__label"
                ><el-icon><Avatar /></el-icon>陪护数</span
              >
              <b>{{ caregiverCount }}</b>
            </div>
          </div>

          <div v-if="loadFailed" class="map-data-hint">
            老人数据更新失败 <button type="button" @click="loadElders()">重试</button>
          </div>
          <div v-else-if="!isAmapLevel && pending" class="map-data-hint">
            下级区域归属待确认 {{ pending }} 人
          </div>
          <div v-if="isAmapLevel && unlocated" class="map-data-hint">
            {{ currentRegionName }}有 {{ unlocated }} 位老人未定位
          </div>
          <div class="map-ratio">
            <div class="map-ratio__head">
              <span>小区老人占比</span>
              <span
                >合计 <b>{{ elderCount }}</b> 人</span
              >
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
            <p v-else class="map-ratio__empty">
              {{
                loadFailed
                  ? '暂无可用数据'
                  : isAmapLevel
                    ? '当前视野暂无老人点位'
                    : '该区域暂无老人数据'
              }}
            </p>
          </div>

          <section class="map-donut">
            <div class="map-donut__head">
              <span>专家职称占比</span>
              <span
                >共 <b>{{ expertCount }}</b> 人</span
              >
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
              <span
                >共 <b>{{ caregiverCount }}</b> 人</span
              >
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
import {
  computed,
  defineAsyncComponent,
  nextTick,
  onBeforeUnmount,
  onMounted,
  ref,
  shallowRef,
  watch,
} from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BigScreenShell from '@/components/BigScreenShell.vue'
import type { RegionNode } from '@/assets/geo'
import { useMapElders } from '@/composables/useMapElders'
import { useAmapInstance, type MapView } from '@/composables/useAmapInstance'
import { useAmapPoints } from '@/composables/useAmapPoints'
import type { RegionStat } from '@/utils/screenRegions'
import { COUNTRY, createAddressIndex, groupByRegion } from '@/utils/regionIndex'
import { useMapNavigation } from '@/composables/useMapNavigation'
import {
  CAREGIVER_POSITION_COLORS,
  EXPERT_TITLE_COLORS,
  buildTitleShares,
  communityKey,
  donutStyle,
  type MapElder,
} from '@/utils/mapStatistics'

/**
 * 三维地图组件按需加载：three 只在进入本页时下载，且单独成 chunk，不进主包。
 */
const ScreenMap = defineAsyncComponent(() => import('@/components/screen3d/ScreenMap.vue'))

/* ================================================================
   类型
   ================================================================ */
/** 老人档案列表页（现无详情页，直接跳列表） */
const ELDER_LIST_PATH = '/home/elder/base'
const route = useRoute()
const router = useRouter()
const mapEl = ref<HTMLDivElement | null>(null)
const MAP_STATE_KEY = 'map-preview-view-state'
const {
  regions,
  nodes,
  current,
  scene,
  choices,
  local,
  nearby,
  isSatellite,
  isAmapLevel,
  loading,
  failure,
  navigate,
  cancel,
} = useMapNavigation()
const viewLevel = computed(() => nodes.value.length - 1)
const currentRegionName = computed(() => current.value?.name || '中国')
const localOnly = computed(
  () => !!current.value && !current.value.hasChildren && current.value.level !== 'district',
)
const elders = shallowRef<MapElder[]>([])
const resolveAddress = computed(() => createAddressIndex(regions.value))
const indexed = computed(() => groupByRegion(elders.value, resolveAddress.value))
const regionalData = computed(() => current.value && indexed.value.groups.get(current.value.adcode))
const pending = computed(() => regionalData.value?.pending ?? 0)
const amapInstance = useAmapInstance(mapEl, isSatellite, ({ node }) => {
  void openRegion(node.adcode)
})
const amapReady = ref(false)
const amapPoints = useAmapPoints(amapInstance, (elder, community, position) => {
  amapInstance.openInfo(buildInfoContent(elder, community), position)
})
const { unlocated, locating, visibleElders } = amapPoints
const statElders = computed(() =>
  isAmapLevel.value ? visibleElders.value : (regionalData.value?.elders ?? []),
)
const { load: loadElders, loaded, loadFailed } = useMapElders({ elders, loading })
const mapError = computed(() => failure.value || amapInstance.error.value)
const regionStats = computed<RegionStat[]>(() =>
  choices.value.map((node) => ({
    adcode: node.adcode,
    name: node.name,
    approved: indexed.value.groups.get(node.adcode)?.elders.length ?? 0,
    pending: 0,
    warnings: 0,
    pendingCreate: 0,
    pendingDispose: 0,
  })),
)

// Geocoding is independent of framing and the sidebar. Ignore out-of-date batches on navigation.
watch([amapReady, local, indexed], () => {
  if (amapReady.value && local.value) {
    const { groups, details } = indexed.value
    const nearbyElders = nearby.value.map((region) => ({
      region,
      elders: groups.get(region.node.adcode)?.elders ?? [],
    }))
    void amapPoints.render(local.value, regionalData.value?.elders ?? [], details, nearbyElders)
  }
})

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
    const { details, prefixes } = indexed.value
    const name = communityKey(details.get(e.id) || '') || '小区未填写'
    const prefix = prefixes.get(e.id) || ''
    const showPrefix = current.value?.hasChildren || (local.value && prefix !== local.value.prefix)
    const key = showPrefix ? prefix + name : name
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

const allExperts = computed(() => statElders.value.flatMap((e) => e.experts || []))
const allCaregivers = computed(() => statElders.value.flatMap((e) => e.caregivers || []))

const expertShares = computed(() =>
  buildTitleShares(allExperts.value, 'expertTitle', EXPERT_TITLE_COLORS),
)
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
    ['小区', community],
    ['地址', elder.address || '—'],
    ['服务专家', elder.experts?.length ? elder.experts.map((p) => p.name).join('、') : '暂未分配'],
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
    amapInstance.closeInfo()
    // 带上老人 id，基础档案页打开后自动弹出该老人的详情
    router.push({ path: ELDER_LIST_PATH, query: { elderId: String(elder.id) } })
  })
  box.appendChild(link)

  return box
}

/* ================================================================
   交互
   ================================================================ */
function selectChoice(event: Event) {
  const select = event.target as HTMLSelectElement
  const node = regions.value[select.value]
  select.value = ''
  if (node) onRegionSelect(node)
}

interface SavedMapState {
  adcode: string
  local: boolean
  isSatellite: boolean
  view?: MapView
}

function readMapState(): SavedMapState | null {
  try {
    const saved = JSON.parse(sessionStorage.getItem(MAP_STATE_KEY) ?? 'null')
    return /^\d{6}$/.test(saved?.adcode) ? saved : null
  } catch {
    return null
  }
}

function saveMapState() {
  if (!current.value) return
  try {
    const state: SavedMapState = {
      adcode: current.value.adcode,
      local: isAmapLevel.value,
      isSatellite: isSatellite.value,
      view: amapInstance.getView(),
    }
    sessionStorage.setItem(MAP_STATE_KEY, JSON.stringify(state))
  } catch {
    // Storage can be disabled by browser settings.
  }
}

let retry = () => openRegion(COUNTRY)
let generation = 0
async function openRegion(code: string, openLocal = false, view?: MapView) {
  const token = ++generation
  retry = () => openRegion(code, openLocal, view)
  if (!(await navigate(code, openLocal)) || token !== generation) return
  if (!local.value || !amapInstance.map) {
    amapReady.value = false
    amapPoints.destroy()
    amapInstance.destroy()
  }
  amapInstance.error.value = ''
  void loadElders()
  if (!local.value) return
  await nextTick()
  if (token !== generation) return
  try {
    const ready = await amapInstance.ensure(local.value, view, nearby.value)
    if (ready && token === generation && local.value?.node.adcode === code) amapReady.value = true
  } catch {
    if (token === generation) amapInstance.error.value = '高德地图初始化失败'
  }
}

function onRegionSelect(node: RegionNode) {
  if (node.parent === current.value?.adcode) void openRegion(node.adcode)
  else if (node === current.value && localOnly.value) void openRegion(node.adcode, true)
}

function jumpTo(index: number) {
  const target = nodes.value[index]
  if (
    target &&
    (target !== current.value || loading.value || (localOnly.value && isAmapLevel.value))
  ) {
    void openRegion(target.adcode)
  }
}

function goUp() {
  jumpTo(viewLevel.value - (localOnly.value && isAmapLevel.value ? 0 : 1))
}

function setSatellite(on: boolean) {
  isSatellite.value = on
  amapInstance.setSatellite(on)
}

function onWindowResize() {
  amapInstance.map?.resize?.()
}

onMounted(async () => {
  window.addEventListener('resize', onWindowResize)
  const restore =
    route.query.restore === '1' || window.history.state?.forward?.startsWith(ELDER_LIST_PATH)
  const saved = restore && readMapState()
  if (route.query.restore === '1') void router.replace({ path: route.path })
  if (saved) {
    isSatellite.value = saved.isSatellite === true
    await openRegion(saved.adcode, saved.local, saved.view)
    if (!current.value && failure.value && regions.value[COUNTRY]) {
      const parent = regions.value[saved.adcode]?.parent
      await openRegion(parent || COUNTRY)
    }
  } else {
    await openRegion(COUNTRY)
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onWindowResize)
  saveMapState()
  generation++
  cancel()
  amapPoints.destroy()
  amapInstance.destroy()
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
  transition:
    color 0.2s ease,
    background 0.2s ease;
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
.map-tip {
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

.map-choices {
  padding: 5px 8px;
  width: 136px;
  border-radius: 6px;
  border: 1px solid rgba(56, 225, 255, 0.32);
  background: #0d213a;
  color: var(--bs-cyan);
  font-size: 12px;
  cursor: pointer;
}
.map-data-hint {
  color: #f7c56a;
  font-size: 12px;
}
.map-data-hint button {
  color: var(--bs-cyan);
  background: transparent;
  border: 0;
  cursor: pointer;
}
.map-legend__source {
  color: var(--bs-dim);
  font-size: 10px;
}
@media (max-width: 1250px) {
  .map-toolbar {
    justify-content: flex-start;
  }
  .map-crumb {
    max-width: calc(100% - 260px);
    overflow: auto;
  }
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

.map-legend--local {
  bottom: 38px;
}
.map-legend__source summary {
  cursor: pointer;
  color: var(--bs-sub);
}
.map-legend__source div {
  position: absolute;
  bottom: calc(100% + 6px);
  left: 0;
  padding: 10px 12px;
  line-height: 1.8;
  background: #081628;
  border: 1px solid var(--bs-border);
  border-radius: 8px;
  font-size: 12px;
  color: var(--bs-sub);
  white-space: nowrap;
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
  box-shadow:
    0 18px 40px -18px rgba(0, 0, 0, 0.9),
    0 0 22px -8px rgba(56, 225, 255, 0.6);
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
