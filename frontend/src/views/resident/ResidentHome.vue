<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { epoch, get, post, requestId, stamp } from '../care/api'
import { states } from '../care/visit'
import DispatchPosition from '../care/DispatchPosition.vue'
import type { DispatchPosition as LocationSnapshot } from '../care/alarm'
import type { ResidentHelpRequest } from '../care/requests'
import XiaoxiVoice from './XiaoxiVoice.vue'

interface Home {
  person: { name: string; address?: string }
  caregiver: { name?: string; phone?: string }
  visits: { starts: string; ends: string; status: string; caregiver?: string }[]
  alert: {
    id?: string; node?: string; created?: string; accepted_by?: string; eta?: string
    responded_at?: string; departed_at?: string; arrived_at?: string; escalated_at?: string
    eta_updated_at?: string; dispatchLocation?: LocationSnapshot
  }
  serverTime: string
  demo: boolean
}
const home = ref<Home>()
const tab = ref<'home' | 'care' | 'profile'>('home')
const showVoice = ref(false)
const confirming = ref(false)
const sending = ref(false)
const failed = ref(false)
const sentId = ref('')
const loading = ref(false)
const clock = ref(Date.now())
let serverOffset = 0
let refreshTimer: ReturnType<typeof setInterval>
let clockTimer: ReturnType<typeof setInterval>
const user = useUserStore()
const router = useRouter()
const keyName = 'resident-sos:' + (user.userInfo?.id ?? '')
const current = computed(() => home.value?.alert)
const progress = computed(() => {
  const a = current.value
  if (!a?.id) return '暂无求助事件'
  if (a.node === 'CLOSED') return '本次求助已完成'
  if (a.node === 'REVIEW') return '处置结果待复核'
  if (a.node === 'FOLLOW') return '已处置，待回访'
  if (a.arrived_at) return '陪护已到达'
  if (a.departed_at) return '陪护已出发'
  if (a.responded_at) return '陪护已接单'
  return a.escalated_at ? '待接单，已通知主管介入' : '待接单'
})
const arrival = computed(() => {
  const a = current.value
  if (!a?.responded_at || a.arrived_at || !['VERIFY', 'HANDLE'].includes(a.node || '')) return ''
  if (!a.eta) return '预计到达时间待更新'
  const minutes = Math.ceil((epoch(a.eta) - clock.value - serverOffset) / 60000)
  return minutes > 0 ? `预计 ${minutes} 分钟后到达` : '已到预计时间，尚未确认到达'
})
async function refresh() {
  if (loading.value) return
  loading.value = true
  try {
    const value = await get<Home>('/resident/home')
    home.value = value
    serverOffset = epoch(value.serverTime) - Date.now()
    clock.value = Date.now()
    failed.value = false
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}
async function send() {
  if (sending.value) return
  const id = sessionStorage.getItem(keyName) || requestId()
  sessionStorage.setItem(keyName, id)
  sending.value = true
  try {
    sentId.value = await post<string>('/resident/sos', { requestId: id } satisfies ResidentHelpRequest)
    sessionStorage.removeItem(keyName)
    confirming.value = false
    await refresh()
  } catch {
    ElMessage.error('尚未收到求助回执，请重试。情况紧急请直接联系急救。')
  } finally {
    sending.value = false
  }
}
function contact() {
  const phone = home.value?.caregiver.phone
  if (phone && !home.value?.demo) window.location.href = 'tel:' + phone
  else ElMessage.info(phone ? '当前为演示环境' : '暂无可用的陪护联系方式')
}
function logout() {
  user.clearToken()
  void router.replace('/login')
}
onMounted(() => {
  void refresh()
  refreshTimer = setInterval(() => { if (!document.hidden) void refresh() }, 2000)
  clockTimer = setInterval(() => { clock.value = Date.now() }, 1000)
})
onUnmounted(() => { clearInterval(refreshTimer); clearInterval(clockTimer) })
</script>

<template>
  <div class="resident-portal">
    <header><strong>朝夕护行</strong><span>{{ home?.person.name || '老人本人端' }}</span></header>
    <main>
      <p v-if="failed" role="status">暂时无法同步，请检查网络或联系管理员核对本人档案绑定。</p>
      <template v-if="tab === 'home'">
        <h1>您好{{ home?.person.name ? '，' + home.person.name : '' }}</h1>
        <div class="resident-actions">
          <button class="resident-sos" @click="confirming = true">
            <el-icon aria-hidden="true"><Bell /></el-icon> 紧急求助
          </button>
          <button class="resident-voice" :aria-expanded="showVoice" @click="showVoice = !showVoice">小夕</button>
          <button @click="tab = 'care'">今日照护</button>
          <button @click="contact">联系陪护</button>
        </div>
        <XiaoxiVoice v-if="showVoice" :dispatch="current" :eta-text="arrival" @saved="refresh" />
        <section class="resident-card">
          <h2>求助进度</h2>
          <p v-if="sentId" role="status">平台已收到求助，编号 {{ sentId }}</p>
          <p>{{ progress }}</p>
          <p v-if="current?.responded_at && current.accepted_by">接单人 {{ current.accepted_by }}</p>
          <p v-if="arrival">{{ arrival }}</p>
          <p v-if="current?.eta && !current.arrived_at && arrival">
            到达时间由陪护填写<span v-if="current.eta_updated_at"> · 更新于 {{ stamp(current.eta_updated_at) }}</span>
          </p>
          <DispatchPosition v-if="current?.dispatchLocation && !failed" :position="current.dispatchLocation" />
          <small v-if="current?.created">{{ stamp(current.created) }}</small>
        </section>
      </template>
      <section v-if="tab !== 'profile'" class="resident-card">
        <h2>今日照护</h2>
        <p>主责陪护 {{ home?.caregiver.name || '待安排' }}</p>
        <p v-if="home && !home.visits.length">今天暂无预约</p>
        <ul v-else-if="home">
          <li v-for="visit in home.visits" :key="visit.starts + visit.ends">
            {{ stamp(visit.starts).slice(11, 16) }}–{{ stamp(visit.ends).slice(11, 16) }}
            {{ visit.caregiver }} · {{ states[visit.status] || visit.status }}
          </li>
        </ul>
      </section>
      <section v-else class="resident-card">
        <h1>我的档案</h1>
        <p>{{ home?.person.name }}</p>
        <p>服务地址 {{ home?.person.address || '尚未登记' }}</p>
        <el-button @click="logout">退出登录</el-button>
      </section>
    </main>
    <nav aria-label="老人本人端导航">
      <button v-for="item in (['home', 'care', 'profile'] as const)" :key="item"
        :aria-current="tab === item ? 'page' : undefined" @click="tab = item">{{ { home:'首页', care:'照护', profile:'我的' }[item] }}</button>
    </nav>
    <el-dialog v-model="confirming" title="确认紧急求助" width="min(92vw, 440px)" :show-close="!sending" :close-on-click-modal="false" :close-on-press-escape="!sending">
      <p>平台将通知陪护或主管。情况紧急，请立即联系当地急救，不要等待平台派单。</p>
      <template #footer>
        <el-button class="sos-dialog-action" :disabled="sending" @click="confirming = false">取消</el-button>
        <el-button class="sos-dialog-action sos-dialog-send" type="danger" :loading="sending" @click="send">立即发送求助</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.resident-portal { min-height:100dvh; background:#f4f7fb; color:#20304a; font-size:18px; padding-bottom:calc(78px + env(safe-area-inset-bottom)); }
header { display:flex; justify-content:space-between; gap:12px; background:#fff; border-bottom:1px solid #dbe4f0; padding:calc(12px + env(safe-area-inset-top)) 16px 12px; }
main { max-width:660px; margin:0 auto; padding:16px; }
h1 { font-size:27px; margin:0 0 16px; }
h2 { font-size:22px; margin:0 0 10px; }
p { margin:8px 0; line-height:1.6; }
.resident-actions { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px; }
.resident-actions button { min-height:56px; border:1px solid #b8cbe2; border-radius:10px; background:#fff; color:#174982; font:inherit; font-size:21px; font-weight:650; }
.resident-actions .resident-sos { grid-column:1 / -1; min-height:88px; background:#a71d2b; color:#fff; border-color:#a71d2b; font-size:29px; display:flex; align-items:center; justify-content:center; gap:10px; }
.resident-actions .resident-voice { grid-column:1 / -1; background:#e7effc; }
.resident-actions button:focus-visible, nav button:focus-visible { outline:3px solid #24528a; outline-offset:2px; }
.sos-dialog-action { min-height:48px; font-size:17px; }
.sos-dialog-send { background:#a71d2b; border-color:#a71d2b; }
.resident-card { margin-top:14px; background:#fff; border:1px solid #dbe4f0; border-radius:14px; padding:15px; overflow-wrap:anywhere; }
.resident-card li { margin:7px 0; }
nav { position:fixed; z-index:10; inset:auto 0 0; display:flex; gap:6px; padding:7px 10px calc(7px + env(safe-area-inset-bottom)); background:#fff; border-top:1px solid #dbe4f0; }
nav button { flex:1; min-height:49px; border:0; border-radius:10px; background:#fff; color:#334c6e; font:inherit; }
nav button[aria-current] { background:#e5efff; color:#194d88; font-weight:700; }

@media (max-width: 768px) {
  .resident-portal { background: #eff6fb; }
  header { background: #fafdff; border-bottom-color: #dce9f3; }
  .resident-actions button { border-radius: 15px; border-color: #c5daed; box-shadow: 0 3px 12px rgba(27, 78, 119, 0.05); }
  .resident-actions .resident-sos { border-color: #a71d2b; }
  .resident-actions .resident-voice { background: #e4effc; }
  .resident-card { border-color: #dce9f3; border-radius: 18px; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045); }
  nav { background: #fbfdff; border-top-color: #dce9f3; box-shadow: 0 -4px 14px rgba(27, 78, 119, 0.045); }
  nav button { border-radius: 12px; }
}
</style>
