<template>
  <div class="addr-input">
    <div class="addr-input__row">
      <el-input
        :model-value="modelValue"
        :placeholder="placeholder"
        :disabled="disabled"
        clearable
        @update:model-value="handleInput"
        @blur="validateAddress"
      />
      <el-button class="addr-input__map-btn" :disabled="disabled" @click="openPicker">
        <el-icon><Location /></el-icon>
        地图选址
      </el-button>
    </div>
    <div v-if="tip" class="addr-input__tip" :class="`is-${status}`">{{ tip }}</div>

    <!-- 地图选址弹框：打开时才加载高德，避免表单页卡顿 -->
    <el-dialog
      v-model="pickerVisible"
      title="地图选址"
      width="760px"
      append-to-body
      destroy-on-close
      @opened="initMap"
      @closed="destroyPicker"
    >
      <div class="addr-picker">
        <div class="addr-picker__bar">
          <el-input
            v-model="keyword"
            placeholder="输入小区 / 道路 / 地点搜索，例如：湖城大境"
            clearable
            @keyup.enter="searchPlace"
          />
          <el-button type="primary" :loading="searching" @click="searchPlace">搜索</el-button>
        </div>

        <ul v-if="searchResults.length" class="addr-picker__results">
          <li v-for="item in searchResults" :key="item.id || item.name">
            <button type="button" @click="chooseResult(item)">
              <b>{{ item.name }}</b>
              <span>{{ joinAddress(item) }}</span>
            </button>
          </li>
        </ul>

        <div class="addr-picker__map-wrap">
          <div ref="pickerMapEl" class="addr-picker__map"></div>
          <div v-if="mapLoading" class="addr-picker__mask">地图加载中…</div>
          <div v-else-if="mapError" class="addr-picker__mask is-error">{{ mapError }}</div>
        </div>

        <div class="addr-picker__picked">
          <span>已选位置</span>
          <b>{{ pickedAddress || '请在地图上点击选择位置，或拖动红色标记微调' }}</b>
        </div>
      </div>
      <template #footer>
        <el-button @click="pickerVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!pickedAddress || resolving" @click="confirmPick">
          使用该地址
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Location } from '@element-plus/icons-vue'
import { loadAMap } from '@/utils/amapLoader'

const props = withDefaults(
  defineProps<{
    modelValue?: string
    placeholder?: string
    disabled?: boolean
  }>(),
  {
    modelValue: '',
    placeholder: '请输入详细地址，或点击右侧地图选址',
    disabled: false,
  },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void
}>()

type CheckStatus = '' | 'checking' | 'valid' | 'invalid' | 'unknown'

const status = ref<CheckStatus>('')
const tip = ref('')
let checkSeq = 0

/** 本地基础规则：过短或纯数字/符号直接判为不合法，减少无效地理编码请求 */
function basicInvalid(addr: string): string {
  if (addr.length < 4) return '地址过短，请填写省/市/区及小区门牌'
  if (!/[\u4e00-\u9fa5a-zA-Z]/.test(addr)) return '地址格式不正确，请包含中文或英文地名'
  return ''
}

function handleInput(value: string) {
  emit('update:modelValue', value || '')
  checkSeq++
  status.value = ''
  tip.value = ''
}

async function validateAddress(): Promise<boolean> {
  const addr = (props.modelValue || '').trim()
  if (!addr) {
    status.value = ''
    tip.value = ''
    return true
  }
  const basic = basicInvalid(addr)
  if (basic) {
    status.value = 'invalid'
    tip.value = basic
    return false
  }

  const seq = ++checkSeq
  status.value = 'checking'
  tip.value = '地址校验中…'
  try {
    const AMap = await loadAMap()
    const result = await new Promise<{ ok: boolean; formatted?: string; error?: boolean }>((resolve) => {
      const geocoder = new AMap.Geocoder({ city: '南昌' })
      geocoder.getLocation(addr, (st: string, res: any) => {
        const geo = res?.geocodes?.[0]
        if (st === 'complete' && geo) resolve({ ok: true, formatted: geo.formattedAddress })
        else if (st === 'no_data' || st === 'incomplete') resolve({ ok: false })
        else resolve({ ok: false, error: true })
      })
    })
    if (seq !== checkSeq) return false
    if (result.ok) {
      status.value = 'valid'
      tip.value = `地址有效：${result.formatted || addr}`
      return true
    }
    if (result.error) {
      status.value = 'unknown'
      tip.value = '暂时无法完成校验，请检查网络或改用地图选址'
      return true
    }
    status.value = 'invalid'
    tip.value = '未识别到该地址，请检查是否填写完整，或点击“地图选址”'
    return false
  } catch {
    if (seq === checkSeq) {
      status.value = 'unknown'
      tip.value = '地图服务加载失败，暂时无法校验地址'
    }
    return true
  }
}

watch(
  () => props.modelValue,
  (value) => {
    // 表单被重置为空时清掉上一次的校验提示
    if (!value) {
      checkSeq++
      status.value = ''
      tip.value = ''
    }
  },
)

/* ================================================================
   地图选址弹框
   ================================================================ */
const pickerVisible = ref(false)
const pickerMapEl = ref<HTMLDivElement | null>(null)
const keyword = ref('')
const searching = ref(false)
const searchResults = ref<any[]>([])
const mapLoading = ref(false)
const mapError = ref('')
const pickedAddress = ref('')
const resolving = computed(() => pickedAddress.value === '正在解析地址…')

let pickerAMap: any = null
let pickerMap: any = null
let pickerMarker: any = null
let pickerGeocoder: any = null
let placeSearch: any = null
let pickSeq = 0

function joinAddress(item: any): string {
  return [item?.pname, item?.cityname, item?.adname, item?.address, item?.name]
    .filter(Boolean)
    .join('')
}

function geocodeAddress(AMap: any, address: string): Promise<[number, number] | null> {
  return new Promise((resolve) => {
    const geocoder = new AMap.Geocoder({ city: '南昌' })
    geocoder.getLocation(address, (st: string, res: any) => {
      const loc = res?.geocodes?.[0]?.location
      if (st === 'complete' && loc) resolve([loc.lng, loc.lat])
      else resolve(null)
    })
  })
}

function openPicker() {
  keyword.value = (props.modelValue || '').trim()
  pickedAddress.value = (props.modelValue || '').trim()
  searchResults.value = []
  mapError.value = ''
  pickerVisible.value = true
}

async function initMap() {
  if (pickerMap) return
  mapLoading.value = true
  mapError.value = ''
  try {
    const AMap = await loadAMap()
    await nextTick()
    if (!pickerMapEl.value) return
    const initial = pickedAddress.value ? await geocodeAddress(AMap, pickedAddress.value) : null
    const center = initial || [115.9, 28.68]
    pickerAMap = AMap
    pickerMap = new AMap.Map(pickerMapEl.value, {
      zoom: initial ? 15 : 12,
      center,
      viewMode: '2D',
      mapStyle: 'amap://styles/normal',
    })
    pickerGeocoder = new AMap.Geocoder({ city: '南昌', extensions: 'all' })
    pickerMap.on('click', (e: any) => {
      if (e?.lnglat) setPickedLocation([e.lnglat.lng, e.lnglat.lat])
    })
    if (initial) setPickedLocation(initial)
  } catch {
    mapError.value = '地图加载失败，请检查网络或高德地图 Key 配置'
  } finally {
    mapLoading.value = false
  }
}

/** 落点：更新标记并反查详细地址 */
function setPickedLocation(pos: [number, number], presetAddress = '') {
  if (!pickerAMap || !pickerMap) return
  const lnglat = new pickerAMap.LngLat(pos[0], pos[1])
  if (!pickerMarker) {
    pickerMarker = new pickerAMap.Marker({ position: lnglat, draggable: true })
    pickerMarker.on('dragend', (e: any) => {
      const p = e?.lnglat || pickerMarker?.getPosition?.()
      if (p) setPickedLocation([p.lng, p.lat])
    })
    pickerMap.add(pickerMarker)
  } else {
    pickerMarker.setPosition(lnglat)
  }
  pickerMap.setCenter(lnglat)

  if (presetAddress) {
    pickSeq++
    pickedAddress.value = presetAddress
    return
  }
  if (!pickerGeocoder) return
  const seq = ++pickSeq
  pickedAddress.value = '正在解析地址…'
  pickerGeocoder.getAddress(lnglat, (st: string, res: any) => {
    if (seq !== pickSeq) return
    const addr = res?.regeocode?.formattedAddress || ''
    pickedAddress.value =
      st === 'complete' && addr ? addr : `${pos[0].toFixed(5)}, ${pos[1].toFixed(5)}`
  })
}

async function searchPlace() {
  const kw = keyword.value.trim()
  if (!kw) {
    ElMessage.warning('请输入要搜索的地点')
    return
  }
  searching.value = true
  try {
    const AMap = await loadAMap()
    if (!placeSearch) {
      placeSearch = new AMap.PlaceSearch({ city: '南昌', citylimit: false, pageSize: 6 })
    }
    searchResults.value = await new Promise<any[]>((resolve) => {
      placeSearch.search(kw, (st: string, res: any) => {
        if (st === 'complete' && res?.poiList?.pois) resolve(res.poiList.pois.slice(0, 6))
        else resolve([])
      })
    })
    if (!searchResults.value.length) {
      ElMessage.info('未找到相关地点，可在地图上直接点击选择')
    }
  } catch {
    ElMessage.error('搜索失败，请稍后重试')
  } finally {
    searching.value = false
  }
}

function chooseResult(item: any) {
  if (!pickerMap) return
  const loc = item?.location
  const lng = loc?.lng ?? loc?.getLng?.()
  const lat = loc?.lat ?? loc?.getLat?.()
  if (typeof lng !== 'number' || typeof lat !== 'number') return
  searchResults.value = []
  setPickedLocation([lng, lat], joinAddress(item))
  pickerMap.setZoom(16)
}

function confirmPick() {
  const addr = pickedAddress.value.trim()
  if (!addr || addr === '正在解析地址…') return
  emit('update:modelValue', addr)
  checkSeq++
  status.value = 'valid'
  tip.value = `地址有效：${addr}`
  pickerVisible.value = false
}

function destroyPicker() {
  pickSeq++
  try {
    pickerMarker = null
    pickerMap?.destroy?.()
  } catch {
    /* 地图实例可能已销毁，忽略 */
  }
  pickerMap = null
  pickerMarker = null
  pickerGeocoder = null
  placeSearch = null
  pickerAMap = null
}

onBeforeUnmount(destroyPicker)

defineExpose({ validate: validateAddress })
</script>

<style scoped>
.addr-input {
  width: 100%;
}

.addr-input__row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.addr-input__row .el-input {
  flex: 1;
  min-width: 0;
}

.addr-input__map-btn {
  flex-shrink: 0;
}

.addr-input__tip {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  word-break: break-all;
}

.addr-input__tip.is-checking {
  color: #909399;
}

.addr-input__tip.is-valid {
  color: #67c23a;
}

.addr-input__tip.is-invalid {
  color: #f56c6c;
}

.addr-input__tip.is-unknown {
  color: #e6a23c;
}

.addr-picker {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.addr-picker__bar {
  display: flex;
  gap: 8px;
}

.addr-picker__bar .el-input {
  flex: 1;
}

.addr-picker__results {
  margin: 0;
  padding: 4px;
  list-style: none;
  max-height: 140px;
  overflow: auto;
  border: 1px solid #e4e7ed;
  border-radius: 6px;
  background: #fff;
}

.addr-picker__results li + li {
  border-top: 1px solid #f0f2f5;
}

.addr-picker__results button {
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  padding: 6px 8px;
  border: none;
  border-radius: 4px;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.addr-picker__results button:hover {
  background: #f5f7fa;
}

.addr-picker__results b {
  font-size: 13px;
  color: #303133;
}

.addr-picker__results span {
  font-size: 12px;
  color: #909399;
  word-break: break-all;
}

.addr-picker__map-wrap {
  position: relative;
  height: 360px;
  border-radius: 8px;
  overflow: hidden;
  background: #f5f7fa;
}

.addr-picker__map {
  width: 100%;
  height: 100%;
}

.addr-picker__mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: rgba(245, 247, 250, 0.92);
  color: #606266;
  font-size: 13px;
  text-align: center;
}

.addr-picker__mask.is-error {
  color: #f56c6c;
}

.addr-picker__picked {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 6px;
  background: #f5f7fa;
  font-size: 13px;
  line-height: 1.5;
}

.addr-picker__picked span {
  flex: 0 0 56px;
  color: #909399;
}

.addr-picker__picked b {
  flex: 1;
  min-width: 0;
  color: #303133;
  font-weight: 500;
  word-break: break-all;
}
</style>
