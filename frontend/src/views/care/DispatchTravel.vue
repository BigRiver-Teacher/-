<script setup lang="ts">
import { onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { post, put } from './api'
import type { NavigationDestination } from './alarm'
import type { TravelFix, TravelSession } from './requests'

const props = defineProps<{
  id: string
  version?: number
  destination?: NavigationDestination
  canShare?: boolean
  worker: boolean
  canConfigure: boolean
}>()
const emit = defineEmits<{ refresh: [] }>()
const sharing = ref(false)
const message = ref('')
const consent = ref(false)
const editing = ref(false)
const saving = ref(false)
const longitude = ref<number>()
const latitude = ref<number>()
let sensor: number | undefined
let timer: ReturnType<typeof setInterval> | undefined
type Travel = { id: string; session: TravelSession; pending?: Promise<void>; started: boolean; lastFix: number }
let travel: Travel | undefined

function openMap() {
  const dest = props.destination
  if (!dest?.address) return
  const hasPin = dest.longitude != null && dest.latitude != null
  const url = new URL(hasPin ? 'https://uri.amap.com/navigation' : 'https://uri.amap.com/search')
  if (hasPin) {
    url.searchParams.set('to', `${dest.longitude},${dest.latitude},服务地址`)
    url.searchParams.set('mode', 'walk')
  } else url.searchParams.set('keyword', dest.address)
  url.searchParams.set('src', 'zhaoxihuxing')
  url.searchParams.set('callnative', '1')
  window.open(url.href, '_blank', 'noopener,noreferrer')
}
async function copyAddress() {
  try {
    await navigator.clipboard.writeText(props.destination?.address || '')
    ElMessage.success('已复制服务地址')
  } catch {
    ElMessage.info('请长按或选中地址复制')
  }
}
function editDestination() {
  longitude.value = props.destination?.longitude ?? undefined
  latitude.value = props.destination?.latitude ?? undefined
  editing.value = true
}
async function saveDestination(clear = false) {
  if (!props.destination?.address || saving.value) return
  if (!clear && (longitude.value == null || latitude.value == null)) {
    ElMessage.warning('请输入高德经度和纬度')
    return
  }
  saving.value = true
  try {
    await put('/alert/' + props.id + '/destination', {
      address: props.destination.address,
      longitude: clear ? null : longitude.value,
      latitude: clear ? null : latitude.value,
    })
    editing.value = false
    emit('refresh')
  } finally {
    saving.value = false
  }
}

async function revoke(active: Travel) {
  // A keepalive request can finish when the page is hidden or navigates away.
  const send = () => fetch('/api/alert/' + active.id + '/dispatch-location/stop', {
    method: 'POST',
    keepalive: true,
    cache: 'no-store',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + localStorage.getItem('token') },
    body: JSON.stringify(active.session),
  })
  try {
    if (!active.started && active.pending) await active.pending
    if (active.started) await send()
  } catch {
    // The server expires the last fix independently if the network is unavailable.
  } finally {
    emit('refresh')
  }
}
function stop(reason = '已关闭位置共享') {
  const active = travel
  if (!active) return
  travel = undefined
  if (sensor !== undefined) navigator.geolocation.clearWatch(sensor)
  sensor = undefined
  clearInterval(timer)
  timer = undefined
  sharing.value = false
  consent.value = false
  message.value = reason
  void revoke(active)
}
async function publish(active: Travel, position: GeolocationPosition) {
  const coords = position.coords
  if (travel !== active || document.hidden || active.pending || Date.now() - active.lastFix < 8000) return
  if (coords.accuracy > 500 || Date.now() - position.timestamp > 12000) {
    message.value = '正在等待更准确的手机定位'
    return
  }
  active.lastFix = Date.now()
  const path = '/alert/' + active.id + '/dispatch-location'
  const sendFix = async () => {
    if (!active.started) {
      await post(path + '/start', active.session)
      active.started = true
    }
    if (travel !== active || document.hidden) return
    await post(path + '/fix', {
      ...active.session, longitude: coords.longitude, latitude: coords.latitude,
      accuracyM: coords.accuracy, measuredMs: Math.trunc(position.timestamp),
    } satisfies TravelFix)
  }
  active.pending = sendFix()
  try {
    await active.pending
    if (travel === active) {
      message.value = '正在共享当前告警的位置'
      emit('refresh')
    }
  } catch {
    if (travel === active) stop('位置共享已中断，请检查网络或刷新任务后重试')
  } finally {
    active.pending = undefined
  }
}
function start() {
  if (travel || document.hidden || !consent.value || !props.canShare || !props.version) return
  if (!window.isSecureContext || !navigator.geolocation || !crypto.randomUUID) {
    message.value = '此页面无法定位，请使用可信 HTTPS 地址打开'
    return
  }
  const active: Travel = {
    id: props.id,
    session: { sessionId: crypto.randomUUID(), dispatchVersion: props.version },
    started: false, lastFix: 0,
  }
  travel = active
  sharing.value = true
  message.value = '正在请求手机定位'
  const options = { enableHighAccuracy: true, timeout: 12000, maximumAge: 0 }
  const success: PositionCallback = (fix) => { void publish(active, fix) }
  const error: PositionErrorCallback = (response) => {
    if (travel !== active) return
    if (response.code === response.PERMISSION_DENIED) stop('定位权限被拒绝，仍可正常处置告警')
    else message.value = '暂时无法获取手机定位，正在等待更新'
  }
  sensor = navigator.geolocation.watchPosition(success, error, options)
  // Some browsers only call the watcher on movement. Ask for a new fix while stationary too.
  timer = setInterval(() => {
    if (!document.hidden && !active.pending && Date.now() - active.lastFix >= 8000)
      navigator.geolocation.getCurrentPosition(success, error, options)
  }, 12000)
}
function pauseWhenHidden() {
  if (document.hidden) stop('页面离开前台，位置共享已停止')
}
function leavePage() { stop() }
onMounted(() => {
  document.addEventListener('visibilitychange', pauseWhenHidden)
  window.addEventListener('pagehide', leavePage)
  window.addEventListener('offline', leavePage)
})
onDeactivated(leavePage)
onBeforeUnmount(() => {
  leavePage()
  document.removeEventListener('visibilitychange', pauseWhenHidden)
  window.removeEventListener('pagehide', leavePage)
  window.removeEventListener('offline', leavePage)
})
watch(() => [props.id, props.version, props.canShare], () => stop(), { flush: 'sync' })
</script>

<template>
  <section v-if="destination || canShare" class="care-panel travel-panel">
    <h3>{{ worker ? '前往服务地址' : '服务地址与导航落点' }}</h3>
    <template v-if="destination">
      <p>{{ destination.address || '档案尚未登记详细地址，请联系主管核实。' }}</p>
      <template v-if="worker && destination.address">
        <div class="care-tools">
          <el-button @click="copyAddress">复制地址</el-button>
          <el-button type="primary" @click="openMap">{{ destination.longitude != null ? '高德步行导航' : '在高德搜索地址' }}</el-button>
        </div>
        <small>点击后会将目的地交给高德地图。使用地址搜索时，请确认搜索结果。</small>
      </template>
      <template v-if="canConfigure && destination.address">
        <el-button v-if="!editing" @click="editDestination">{{ destination.longitude != null ? '修改高德落点' : '登记高德落点' }}</el-button>
        <template v-else>
          <p>填写已核对的高德 GCJ-02 坐标，先经度、后纬度。</p>
          <div class="care-tools pin-form">
            <el-input-number v-model="longitude" :min="-180" :max="180" :precision="6" :controls="false" aria-label="经度" placeholder="经度" />
            <el-input-number v-model="latitude" :min="-90" :max="90" :precision="6" :controls="false" aria-label="纬度" placeholder="纬度" />
            <el-button :loading="saving" type="primary" @click="saveDestination()">保存</el-button>
            <el-button v-if="destination.longitude != null" :disabled="saving" @click="saveDestination(true)">清除落点</el-button>
            <el-button @click="editing = false">取消</el-button>
          </div>
        </template>
      </template>
    </template>
    <div v-if="canShare" class="share-controls">
      <template v-if="!sharing">
        <label class="share-consent">
          <input v-model="consent" type="checkbox">
          同意在当前页面保持前台时，将手机位置共享给该老人、已授权家属和负责监管的主管。
        </label>
        <el-button :disabled="!consent" @click="start">开启位置共享</el-button>
      </template>
      <el-button v-else @click="stop()">关闭位置共享</el-button>
      <p v-if="message" role="status">{{ message }}</p>
    </div>
  </section>
</template>

<style scoped>
.travel-panel p { overflow-wrap: anywhere; }
.share-controls { display: grid; gap: 8px; justify-items: start; margin-top: 14px; }
.share-controls p { margin: 0; }
.share-consent { display: flex; gap: 8px; align-items: baseline; line-height: 1.6; }
.pin-form { flex-wrap: wrap; }
</style>
