<template>
  <div class="layout" :class="{ 'mobile-care-shell': ['caregiver', 'supervisor', 'elder'].includes(currentRole()) }" @keydown.esc="menuOpen = false">
    <!-- 侧边栏 -->
    <button v-if="menuOpen" class="menu-mask" aria-label="关闭导航" @click="menuOpen = false" />
    <aside id="main-menu" class="sidebar" :class="{ 'menu-open': menuOpen }">
      <div class="logo" @click="router.push('/echart')" style="cursor: pointer">
        <el-icon :size="26" color="#1890ff"><Management /></el-icon>
        <h2>朝夕护行</h2>
      </div>
      <nav class="menu">
        <el-menu
          ref="sidebarMenu"
          :default-active="route.path"
          @select="handleSelect"
          unique-opened
          background-color="#001529"
          text-color="rgba(255,255,255,0.65)"
          active-text-color="#fff"
        >
          <template v-for="item in sidebarMenuItems" :key="item.path">
            <el-sub-menu
              v-if="item.children?.length"
              :index="item.path"
              :class="{ 'parent-active': activeGroup?.path === item.path }"
            >
              <template #title>
                <el-icon><component :is="item.icon || 'Menu'" /></el-icon>
                <span>{{ item.name }}</span>
              </template>
              <el-menu-item v-for="child in item.children" :key="child.path" :index="child.path">
                <el-icon><component :is="child.icon || 'Menu'" /></el-icon>
                <span>{{ child.name }}</span>
              </el-menu-item>
            </el-sub-menu>
            <el-menu-item v-else :index="item.path">
              <el-icon><component :is="item.icon || 'Menu'" /></el-icon>
              <span>{{ item.name }}</span>
            </el-menu-item>
          </template>
        </el-menu>
      </nav>

      <!-- 老人端一键呼叫（侧边栏底部常驻，显眼且不被内容覆盖） -->
      <div v-if="isElder" class="sos-area">
        <button class="sos-btn" :disabled="sosLoading" @click="handleSos">
          <span class="sos-icon">🆘</span>
          <span class="sos-text">{{ sosLoading ? '呼叫中...' : '一键呼叫' }}</span>
        </button>
      </div>
    </aside>

    <!-- 主内容 -->
    <main class="main">
      <header class="header">
        <div class="header-left">
          <el-button
            class="mobile-toggle"
            text
            :icon="Menu"
            aria-label="打开导航"
            aria-controls="main-menu"
            :aria-expanded="menuOpen"
            @click="menuOpen = !menuOpen"
          />
          <div class="breadcrumb-wrapper">
            <el-breadcrumb separator="/">
              <el-breadcrumb-item :to="{ path: '/home' }">
                <el-icon><HomeFilled /></el-icon>
                <span>首页</span>
              </el-breadcrumb-item>
              <el-breadcrumb-item v-if="breadcrumbParent">{{ breadcrumbParent }}</el-breadcrumb-item>
              <el-breadcrumb-item>
                <span class="breadcrumb-current">{{ breadcrumbCurrent }}</span>
              </el-breadcrumb-item>
            </el-breadcrumb>
          </div>
        </div>
        <div class="header-right">
          <!-- 搜索 -->
          <div ref="searchContainer" class="search-wrapper">
            <el-icon :size="20" @click="toggleSearch" class="header-icon">
              <Search />
            </el-icon>
            <div v-if="searchVisible" class="search-dropdown">
              <div class="search-input-wrap">
                <el-icon><Search /></el-icon>
                <el-input
                  ref="searchInput"
                  v-model="searchKeyword"
                  placeholder="搜索菜单..."
                  size="small"
                  clearable
                />
                <el-icon class="close-search" @click="searchVisible = false">
                  <Close />
                </el-icon>
              </div>
              <div v-if="searchResults.length > 0" class="search-results">
                <div
                  v-for="item in searchResults"
                  :key="item.path"
                  class="search-result-item"
                  @click="selectSearchResult(item)"
                >
                  <span class="result-name">{{ item.name }}</span>
                  <span class="result-path">{{ item.path }}</span>
                </div>
              </div>
              <div v-else-if="searchKeyword && searchResults.length === 0" class="search-empty">
                未找到相关菜单
              </div>
            </div>
          </div>

          <!-- 邮件 -->
          <div class="mail-wrapper" ref="mailWrapperRef">
            <el-icon :size="20" @click.stop="toggleMail" class="header-icon">
              <Message />
            </el-icon>
            <el-badge v-if="mailCount > 0" :value="mailCount" class="mail-badge" />
            <Transition name="mail">
              <div v-show="mailVisible" class="mail-dropdown">
                <div class="mail-header">
                  <span class="mail-title">邮件通知</span>
                  <el-button type="primary" link size="small" @click="markAllRead">
                    全部已读
                  </el-button>
                </div>
                <div class="mail-list">
                  <div
                    v-for="mail in mailList"
                    :key="mail.id"
                    class="mail-item"
                    :class="{ unread: !mail.read }"
                    @click="handleMailClick(mail)"
                  >
                    <div class="mail-item-title">{{ mail.title }}</div>
                    <div class="mail-item-content">{{ mail.content }}</div>
                    <div class="mail-item-time">{{ fmtTime(mail.time) }}</div>
                    <div v-if="!mail.read" class="mail-dot"></div>
                  </div>
                </div>
                <div class="mail-footer">
                  <el-button type="primary" link size="small" @click="mailVisible = false">
                    关闭
                  </el-button>
                </div>
              </div>
            </Transition>
          </div>

          <!-- 铃铛 - 跳转个人主页并展开通知 -->
          <el-icon :size="20" @click="goToProfileWithNotice" class="header-icon">
            <Bell />
          </el-icon>

          <el-divider direction="vertical" />

          <!-- 用户下拉菜单 -->
          <el-dropdown trigger="click" @command="handleUserCommand" class="user-dropdown">
            <span class="user-info" :aria-label="displayName">
              <el-avatar :size="32" :src="userStore.avatarUrl" />
              <span class="admin-name">{{ displayName }}</span>
              <el-icon class="dropdown-arrow"><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">
                  <el-icon><Avatar /></el-icon>
                  <span>个人中心</span>
                </el-dropdown-item>
                <el-dropdown-item v-if="canEditSidebar" command="sidebar">侧边栏自定义</el-dropdown-item>
                <el-dropdown-item v-if="isAdmin" command="settings">
                  <el-icon><Setting /></el-icon>
                  <span>账号设置</span>
                </el-dropdown-item>
                <el-dropdown-item divided command="logout">
                  <el-icon><Close /></el-icon>
                  <span>退出登录</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- 标签页栏 -->
      <div v-if="tabs.length > 0" class="tabs-bar">
        <div ref="tabsContainerRef" class="tabs-container">
          <div
            v-for="tab in tabs"
            :key="tab.path"
            class="tab-item"
            :class="{ active: activeTab === tab.path }"
            @click="tab.path !== activeTab && router.push(tab.path)"
          >
            <span class="tab-name">{{ tab.name }}</span>
            <el-icon class="tab-close" @click.stop="removeTab(tab.path)">
              <Close />
            </el-icon>
          </div>
        </div>
        <div class="tabs-actions">
          <el-dropdown trigger="click" size="small">
            <el-button size="small" type="primary" plain>
              <el-icon style="width: 30px"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="closeOtherTabs">关闭其他</el-dropdown-item>
                <el-dropdown-item @click="closeAllTabs">关闭所有</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>

      <!-- 内容区域 -->
      <el-dialog :model-value="Boolean(caregiverPopup)" :title="caregiverPopup?.modelVersion === 'live-camera-suspected' ? '疑似跌倒 · 待人工核验' : caregiverPopup?.alertType === 'FALL' ? '跌倒预警 · 待人工核验' : '新的照护预警'" width="min(420px, 92vw)"
        append-to-body :close-on-click-modal="false" :close-on-press-escape="false" :show-close="false"
        class="caregiver-alert-dialog" data-testid="caregiver-alert-popup">
        <template v-if="caregiverPopup">
          <div class="caregiver-alert-pop-content" role="alert" aria-live="assertive">
            <div class="caregiver-alert-pop-icon">!</div>
            <div><strong>{{ caregiverPopup.name }}</strong><p>{{ caregiverPopup.modelVersion === 'live-camera-suspected' ? '摄像头发现疑似跌倒，尚未确认，请尽快人工核实老人状况。' : '收到新的待处理照护预警，请立即查看并核实情况。' }}</p></div>
          </div>
          <p v-if="caregiverPopupQueue.length > 1">另有 {{ caregiverPopupQueue.length - 1 }} 条新预警等待处理</p>
          <div class="caregiver-alert-pop-actions">
            <el-button @click="dismissCaregiverPopup">稍后查看</el-button>
            <el-button type="danger" @click="openCaregiverPopup">去处理预警</el-button>
          </div>
        </template>
      </el-dialog>
      <section ref="contentScroll" class="content">
        <el-alert v-if="careEnabled && offline" title="当前离线，最新状态待同步" type="warning" :closable="false" />
        <div v-if="careEnabled && activeAlerts.length" class="care-alert-strip" :class="{ 'care-alert-waiting': waitingAlerts.length > 0 && !paused }" role="status" aria-live="polite">
          <span class="care-alert-count">待接 {{ waitingAlerts.length }} · 处理中 {{ activeAlerts.length - waitingAlerts.length }}</span>
          <span class="care-alert-label">{{ alertSummary }}</span>
          <el-button type="danger" plain @click="openLatestAlert">查看告警</el-button>
          <el-button v-if="waitingAlerts.length" link @click="paused = !paused">{{ paused ? '恢复动效' : '暂停动效' }}</el-button>
        </div>
        <WorkSummary
          v-if="careEnabled && route.path === '/expert/workbench'"
        />
        <RouterView v-slot="{ Component }">
          <keep-alive :max="10">
            <component :is="Component" />
          </keep-alive>
        </RouterView>
      </section>
      <nav v-if="mobileTabs.length || isElder" class="care-mobile" aria-label="底部主导航">
        <button
          v-for="item in mobileTabs"
          :key="item.path"
          type="button"
          class="mobile-tab"
          :class="{ 'has-alert': item.path === '/care/alerts' && waitingAlerts.length }"
          :aria-current="route.path === item.path ? 'page' : undefined"
          @click="router.push(item.path)"
        >
          <span class="mobile-tab-icon">
            <el-icon><component :is="item.icon || 'Menu'" /></el-icon>
            <span v-if="item.path === '/care/alerts' && waitingAlerts.length" class="mobile-tab-count">{{ waitingAlerts.length }}</span>
          </span>
          <span>{{ mobileTitle[item.path] || item.name }}</span>
        </button>
        <button v-if="isElder" type="button" class="mobile-tab has-alert" :disabled="sosLoading" @click="handleSos">
          <span class="mobile-tab-icon"><el-icon><PhoneFilled /></el-icon></span>
          <span>紧急呼叫</span>
        </button>
        <button type="button" class="mobile-tab" aria-controls="main-menu" :aria-expanded="menuOpen" @click="menuOpen = !menuOpen">
          <span class="mobile-tab-icon"><el-icon><Menu /></el-icon></span>
          <span>更多</span>
        </button>
      </nav>
    </main>

    <el-dialog class="care-overlay" v-model="sosOpen" title="确认紧急呼叫对象" width="min(390px,92vw)" destroy-on-close>
      <el-select style="width: 100%" v-model="sosId" placeholder="选择老人" aria-label="呼叫对象">
        <el-option v-for="person in sosOptions" :key="person.id" :value="person.id" :label="person.name+' · #'+person.id"/>
      </el-select>
      <template #footer><el-button @click="sosOpen=false">取消</el-button><el-button type="danger" :disabled="!sosId" :loading="sosLoading" @click="confirmSos">立即呼叫</el-button></template>
    </el-dialog>
    <!-- 从大屏跳转而来时显示：右下角返回对应大屏模块 -->
    <el-tooltip
      v-if="bigScreenOrigin"
      :content="`返回${bigScreenOrigin.label}大屏`"
      placement="top"
    >
      <button
        type="button"
        class="bigscreen-return"
        aria-label="返回大屏"
        @click="backToBigScreen"
      >
        <el-icon :size="24"><RefreshLeft /></el-icon>
      </button>
    </el-tooltip>
  </div>
</template>

<script setup lang="ts">
import {
  HomeFilled,
  Warning,
  User,
  Files,
  List,
  Notebook,
  Edit,
  DataAnalysis,
  Histogram,
  TrendCharts,
  Location,
  Monitor,
  Connection,
  Document,
  Headset,
  UserFilled,
  Avatar,
  Bell,
  Share,
  Setting,
  House,
  Tools,
  Calendar,
  Operation,
  Grid,
  Menu,
  Management,
  Message,
  Search,
  Close,
  ArrowDown,
  RefreshLeft,
  PhoneFilled,
} from '@element-plus/icons-vue'
import {familySelection,residents,get,post,changed,requestId,type Resident} from './care/api'
import { restorePaths, savePaths } from '@/utils/tabSession'
import WorkSummary from './care/WorkSummary.vue'
import './care/care.css'
import { RouterView, useRouter, useRoute } from 'vue-router'
import { ref, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { ElMessage, ElMessageBox, ElNotification, type MenuInstance } from 'element-plus'
import { layoutPaths, type SidebarEntry } from '@/utils/adminSidebar'
import request from '../utils/request'
import { useMenuStore } from '@/stores/menuStore'
import { useNotificationStore } from '@/stores/notificationStore'
import { useUserStore } from '@/stores/user'
import { submitSos } from '@/api/elderPortal'
import { bigScreenOrigin, clearBigScreenOrigin } from '@/utils/bigScreenOrigin'

const router = useRouter()
const route = useRoute()
const menuOpen = ref(false)
const contentScroll = ref<HTMLElement>()
watch(() => route.path, () => { menuOpen.value = false })
watch([() => route.path, () => route.query.id], () => {
  if (contentScroll.value) contentScroll.value.scrollTop = 0
}, { flush: 'post' })

/** 返回来源大屏模块 */
function backToBigScreen() {
  const origin = bigScreenOrigin.value
  if (!origin) return
  // 地图预览大屏需要恢复跳转前所在的区域层级与地图视野
  if (origin.path === '/echart/map') {
    router.push({ path: origin.path, query: { restore: '1' } })
    return
  }
  router.push(origin.path)
}

// ===== 菜单 Store（驱动侧边栏动态渲染） =====
const menuStore = useMenuStore()
// ===== 通知 Store（邮件下拉数据） =====
const notificationStore = useNotificationStore()
// ===== 用户 Store（顶栏用户名/角色） =====
const userStore = useUserStore()

// 顶栏优先显示真实姓名，其次显示账号
const displayName = computed(() => {
  const info: any = userStore.userInfo
  return info?.realName || info?.username || '用户'
})

// ===== 各端个人主页路径（按角色分发） =====
const ROLE_PROFILE: Record<string, string> = {
  admin: '/home/profile',
  staff: '/home/profile',
  expert: '/expert/profile',
  caregiver: '/caregiver/profile',
  supervisor: '/caregiver/profile',
  elder: '/elder/profile',
}

function currentRole(): string {
  return (userStore.userInfo as any)?.role || localStorage.getItem('role') || ''
}

function getProfilePath(): string {
  return ROLE_PROFILE[currentRole()] || '/login'
}

const isAdmin = computed(() => {
  const role = currentRole()
  return role === 'admin' || role === 'staff'
})

// ===== 老人端一键呼叫 =====
const isElder = computed(() => {
  const role = (userStore.userInfo as any)?.role || localStorage.getItem('role')
  return role === 'elder'
})
const mobileTabs = computed(() => menuStore.mobileLinks.slice(0, isElder.value ? 3 : 4))
const mobileTitle: Record<string, string> = {
  '/caregiver/workbench': '工作台',
  '/caregiver/task': '今日任务',
  '/care/visits': '上门服务',
  '/care/alerts': '告警',
  '/care/work': '待办',
  '/supervisor/schedule': '排班',
  '/elder/home': '首页',
  '/home/management': '首页',
}
const sosLoading = ref(false)

const sosOpen=ref(false), sosId=ref<number>(), sosOptions=ref<Resident[]>([])
async function handleSos() {
  if (sosLoading.value) return
  sosLoading.value=true
  try {
    const choices=await residents()
    if(!choices.length)return ElMessage.warning('未关联老人档案，请直接拨打紧急电话')
    sosOptions.value=choices
    sosId.value=choices.find(p=>p.id===familySelection.value)?.id || (choices.length===1?choices[0]?.id:undefined)
    sosOpen.value=true
  } finally {sosLoading.value=false}
}
async function confirmSos(){
  if(!sosId.value||sosLoading.value)return
  sosLoading.value = true
  try {
    const res = await submitSos(undefined,sosId.value)
    sosOpen.value=false
    if (res.data.code === 200) {
      ElMessage.success('已呼叫，陪护人员将尽快响应！')
    } else {
      ElMessage.error(res.data.message || '呼叫失败')
    }
  } catch (e) {
    ElMessage.error('呼叫失败，请稍后重试')
  } finally {
    sosLoading.value = false
  }
}

// 菜单、快捷入口、面包屑与搜索共享当前角色的授权范围。
const careEnabled=computed(()=>menuStore.careEnabled)
type CareAlert = { id: string; elderId: number; name: string; version: number; waiting: boolean; sample: boolean; notify: boolean; alertType?: string; modelVersion?: string }
const activeAlerts = ref<CareAlert[]>([])
const caregiverPopupQueue = ref<CareAlert[]>([])
const caregiverPopup = computed(() => caregiverPopupQueue.value[0])
const caregiverSeenIds = new Set<string>()
let caregiverBaselineReady = false
function dismissCaregiverPopup() {
  caregiverPopupQueue.value = caregiverPopupQueue.value.slice(1)
}
function openCaregiverPopup() {
  const alert = caregiverPopup.value
  if (!alert) return
  dismissCaregiverPopup()
  void openAlert(alert)
}
const waitingAlerts = computed(() => activeAlerts.value.filter(alert => alert.waiting))
const alertSummary = computed(() => {
  const alert = waitingAlerts.value[0] || activeAlerts.value[0]
  return alert ? `${alert.name} · ${alert.sample ? '样例分析' : alert.waiting ? '疑似跌倒，等待接单' : '事件处理中'}` : ''
})
const offline = ref(!navigator.onLine)
const paused = ref(false)
const clientId = sessionStorage.getItem('care-client') || requestId()
sessionStorage.setItem('care-client', clientId)
const notices = new Map<string, ReturnType<typeof ElNotification>>()
const receipts = new Set<string>()
let lastRevision = ''
let lastVisits = ''
let disposed = false
let careTimer: ReturnType<typeof setInterval> | undefined
let careBusy = false
function disconnected() {
  offline.value = true
}
function receipt(alert: CareAlert, opened: boolean) {
  const key = [alert.id, alert.version, opened].join(':')
  if (receipts.has(key)) return
  receipts.add(key)
  void post('/care/updates/receipts', { id: alert.id, version: alert.version, clientId, opened })
    .catch(() => receipts.delete(key))
}
function openAlert(alert: CareAlert) {
  if (currentRole() === 'elder') familySelection.value = alert.elderId
  return router.push({ path: '/care/alerts', query: { id: alert.id, elderId: alert.elderId } })
}
function recordOpen() {
  const alert = activeAlerts.value.find(a => a.id === route.query.id)
  if (route.path !== '/care/alerts' || !alert) return
  receipt(alert, true)
  notices.get(alert.id + ':' + alert.version)?.close()
  caregiverPopupQueue.value = caregiverPopupQueue.value.filter(a => a.id !== alert.id)
}
watch(() => route.fullPath, recordOpen)
function showAlerts(alerts: CareAlert[]) {
  activeAlerts.value = alerts
  const waiting = waitingAlerts.value.filter(a => a.notify)
  if (owner.role === 'caregiver') {
    // First snapshot establishes a baseline; existing WAIT events stay in the
    // always-visible alert strip, not a stack of dialogs on login.
    const fresh = waiting.filter(a => !a.sample && !caregiverSeenIds.has(a.id))
    const waitingIds = new Set(waiting.filter(a => !a.sample).map(a => a.id))
    caregiverPopupQueue.value = caregiverPopupQueue.value.filter(a => waitingIds.has(a.id))
    if (caregiverBaselineReady) caregiverPopupQueue.value.push(...fresh)
    for (const alert of alerts) caregiverSeenIds.add(alert.id)
    caregiverBaselineReady = true
    for (const alert of waiting) receipt(alert, false)
    recordOpen()
    return
  }
  const keys = new Set(waiting.map(a => a.id + ':' + a.version))
  for (const [key, notice] of notices) {
    if (!keys.has(key)) notice.close()
  }
  const storageKey = 'care-announced-' + owner.id
  const previous = new Set((sessionStorage.getItem(storageKey) || '').split(','))
  for (const alert of waiting) {
    const key = alert.id + ':' + alert.version
    receipt(alert, false)
    if (previous.has(key)) continue
    notices.set(key, ElNotification({
      title: alert.sample ? '样例分析疑似跌倒' : '收到新的照护告警',
      message: alert.name + ' 有待接事件 #' + alert.id,
      type: 'error',
      position: 'bottom-right',
      duration: 6500,
      onClick: () => openAlert(alert),
      onClose: () => notices.delete(key),
    }))
  }
  sessionStorage.setItem(storageKey, [...keys].join(','))
  recordOpen()
}
async function refreshCareAlerts() {
  if (!careEnabled.value || careBusy || document.visibilityState !== 'visible' || !navigator.onLine) return
  careBusy = true
  try {
    const snapshot = await get<{ alerts: CareAlert[]; visits: unknown[]; scope: number[]; cases: unknown[] }>('/care/updates')
    if (disposed || userStore.userInfo?.id !== owner.id) return
    const revision = JSON.stringify([snapshot.alerts, snapshot.cases, snapshot.scope])
    const visits = JSON.stringify([snapshot.visits, snapshot.scope])
    if (offline.value || (lastRevision && revision !== lastRevision)) changed()
    if (offline.value || (lastVisits && visits !== lastVisits)) window.dispatchEvent(new Event('care-visits-changed'))
    lastRevision = revision
    lastVisits = visits
    offline.value = false
    showAlerts(snapshot.alerts)
  } catch {
    offline.value = true
  } finally {
    careBusy = false
  }
}
function openLatestAlert() {
  const alert = waitingAlerts.value[0] || activeAlerts.value[0]
  if (alert) void openAlert(alert)
}

const sidebarMenu = ref<MenuInstance>()
const canEditSidebar=computed(()=>menuStore.defaults.some(item=>item.path==='/home/custom/sidebar'||item.children?.some(child=>child.path==='/home/custom/sidebar')))
const sidebarMenuItems=computed(()=>menuStore.sidebar)

const searchableMenus = computed(() => sidebarMenuItems.value.flatMap(
  item => item.children?.length ? item.children : [item],
))
const activeGroup = computed(() => sidebarMenuItems.value.find(
  item => item.children?.some(child => child.path === route.path),
))
// 搜索、标签切换及浏览器前进后退也要展开目标分组，等异步菜单渲染完成再调用。
watch([() => route.path, () => activeGroup.value?.path], async ([, group]) => {
  // 首次进入子页时，Element Plus 在 mounted 阶段才注册子菜单。
  await nextTick()
  if (group && group === activeGroup.value?.path) sidebarMenu.value?.open(group)
}, { flush: 'post' })

// 面包屑和标签共享当前菜单名称，刷新后按最新的菜单和路由配置重新计算。
function pageName(path: string) {
  return searchableMenus.value.find(item => item.path === path)?.name || String(router.resolve(path).meta.title || path)
}
const breadcrumbCurrent = computed(() => pageName(route.path))
const breadcrumbParent = computed(() => activeGroup.value?.name || '')

// ===== 用户下拉菜单 =====
const handleUserCommand = (command: string) => {
  switch (command) {
    case 'profile':
      goToProfile()
      break
    case 'sidebar':
      if (canEditSidebar.value) router.push('/home/custom/sidebar')
      break
    case 'settings':
      if (isAdmin.value) {
        router.push('/home/system/permission')
      }
      break
    case 'logout':
      userStore.clearToken()
      router.push('/login')
      break
  }
}

// 仅恢复当前角色可访问的布局子页面。详情参数由地址栏保留，不写入标签缓存。
const owner = userStore.userInfo!
const allowedPaths = layoutPaths(router, owner.role)
const paths = ref(restorePaths(owner, allowedPaths))
const activeTab = computed(() => route.path)
const tabs = computed(() => paths.value.map(path => ({ path, name: pageName(path) })))
const tabsContainerRef = ref<HTMLElement | null>(null)


// 让成功导航后的实际路由统一驱动标签，覆盖菜单、搜索、通知和浏览器前进后退。
watch(activeTab, async path => {
  if (!allowedPaths.has(path)) return
  if (!paths.value.includes(path)) paths.value = [...paths.value, path]
  await nextTick()
  const activeEl = tabsContainerRef.value?.querySelector('.tab-item.active')
  activeEl?.scrollIntoView({ block: 'nearest', inline: 'center' })
}, { immediate: true })

watch(paths, value => {
  if (userStore.userInfo?.id === owner.id && userStore.userInfo.role === owner.role && userStore.isLoggedIn) {
    savePaths(owner, value)
  }
}, { immediate: true, flush: 'sync' })

function removeTab(path: string) {
  const index = paths.value.indexOf(path)
  if (index < 0) return
  if (paths.value.length === 1) return closeAllTabs()
  paths.value = paths.value.filter(item => item !== path)
  if (activeTab.value === path) router.push(paths.value[Math.min(index, paths.value.length - 1)])
}

function closeOtherTabs() {
  paths.value = [activeTab.value]
}

async function closeAllTabs() {
  // 根路由按角色分发，包括已经停留在本端首页的情形。
  await router.push('/')
  if (allowedPaths.has(route.path)) paths.value = [route.path]
}

const handleSelect = (path: string) => {
  menuOpen.value = false
  if (!path) return
  if (path !== route.path) clearBigScreenOrigin()
  router.push(path)
}

// ===== 搜索功能 =====
const searchVisible = ref(false)
const searchKeyword = ref('')
const searchInput = ref(null)
const searchResults = computed(() => {
  const keyword = searchKeyword.value.trim().toLowerCase()
  return keyword ? searchableMenus.value.filter(item => item.name.toLowerCase().includes(keyword)) : []
})

function toggleSearch() {
  searchVisible.value = !searchVisible.value
  if (searchVisible.value) {
    searchKeyword.value = ''
    setTimeout(() => {
      searchInput.value?.focus()
    }, 100)
  }
}

function selectSearchResult(item: SidebarEntry) {
  searchVisible.value = false
  searchKeyword.value = ''
  router.push(item.path)
}

// ===== 邮件通知（来自 notificationStore） =====
const mailVisible = ref(false)
const mailWrapperRef = ref(null)
const mailCount = computed(() => notificationStore.unreadCount)
const mailList = computed(() => notificationStore.notifications.slice(0, 10))

let mailTimer:ReturnType<typeof setInterval>
function updateCount(){void notificationStore.fetchUnreadCount()}
function refreshMail(){updateCount();void notificationStore.fetchNotifications({pageNum:1,pageSize:10})}
function toggleMail() {
  if(!mailVisible.value)refreshMail()
  mailVisible.value = !mailVisible.value
}

function markMailRead(id: number) {
  notificationStore.markRead(id)
}

function handleMailClick(mail: any) {
  if(!mail.read)notificationStore.markRead(mail.id)
  mailVisible.value = false

  const link = typeof mail.link === 'string' ? mail.link.trim() : ''
  if (!link) {
    return
  }
  // 通知里的 link 可能是历史遗留路径（如 /health/weekly-report 已无对应页面）。
  // 先解析路由：命中兜底 404（或完全没有匹配）就留在当前页并提示，
  // 避免 router.push 跳到空白页，用户以为「点一下系统就挂了」。
  const target = router.resolve(link)
  const hitNotFound = target.matched.some((r) => r.name === 'NotFound')
  if (!target.matched.length || hitNotFound) {
    ElMessage.warning('该通知关联的页面已不存在，已标记为已读')
    return
  }
  router.push(link)
}

function fmtTime(t: any) {
  return t ? String(t).replace('T', ' ').slice(5, 16) : ''
}

function markAllRead() {
  notificationStore.markAllRead()
  ElMessage.success('已全部标记为已读')
}

function goToProfile() {
  router.push(getProfilePath())
}

function goToProfileWithNotice() {
  router.push({ path: getProfilePath(), state: { expandNotice: true } })
}

// ===== 搜索容器 =====
const searchContainer = ref(null)

// ===== 点击外部关闭邮件下拉 =====
const handleClickOutside = (event) => {
  if (mailVisible.value && mailWrapperRef.value) {
    const isInside = mailWrapperRef.value.contains(event.target)
    if (!isInside) {
      mailVisible.value = false
    }
  }
}

// ✅ 修复：组件挂载
onMounted(() => {
  void menuStore.initialize(allowedPaths,()=>get<{enabled:boolean}>('/care/config')).then(()=>{
    if(!careEnabled.value){
      paths.value=paths.value.filter(path=>!path.startsWith('/care/'))
      if(route.path.startsWith('/care/'))router.replace(getProfilePath())
    } else if (!disposed) void refreshCareAlerts()
  })
  refreshMail()
  window.addEventListener('care-changed',refreshMail)
  window.addEventListener('focus',updateCount)
  mailTimer=setInterval(updateCount,15000)
  careTimer=setInterval(refreshCareAlerts,2000)
  window.addEventListener('online', refreshCareAlerts)
  window.addEventListener('offline', disconnected)
  document.addEventListener('visibilitychange', refreshCareAlerts)
  document.addEventListener('click', handleClickOutside)
})

// ===== 组件卸载 =====
onUnmounted(() => {
  clearInterval(mailTimer)
  window.removeEventListener('focus',updateCount)
  window.removeEventListener('care-changed',refreshMail)
  clearInterval(careTimer)
  disposed = true
  for (const notice of notices.values()) notice.close()
  window.removeEventListener('online', refreshCareAlerts)
  window.removeEventListener('offline', disconnected)
  document.removeEventListener('visibilitychange', refreshCareAlerts)
  document.removeEventListener('click', handleClickOutside)
})
</script>

<style scoped>
/* ===== 布局容器 ===== */
.layout {
  display: flex;
  height: 100vh;
  width: 100vw;
  overflow: hidden;
  background-color: #f0f2f5;
}

/* ================================================================
   侧边栏 — 深色主题（参考 Ant Design Pro / vue-vben-admin）
   ================================================================ */
.sidebar {
  width: 220px;
  min-width: 220px;
  height: 100vh;
  background: #001529;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  flex-shrink: 0;
  box-shadow: 2px 0 8px rgba(0, 0, 0, 0.15);
  z-index: 100;
}

/* --- Logo 区域 --- */
.logo {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 20px;
  flex-shrink: 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  transition: all var(--transition-normal, 0.3s ease);
}

.logo h2 {
  margin: 0;
  font-size: 19px;
  font-weight: 700;
  color: #fff;
  letter-spacing: 2px;
  white-space: nowrap;
}

.sidebar .menu {
  flex: 1;
  overflow-y: auto;
  padding: 8px 0;
}

/* --- 老人端一键呼叫按钮（侧边栏底部常驻） --- */
.sos-area {
  flex-shrink: 0;
  padding: 12px 14px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.sos-btn {
  width: 100%;
  height: 56px;
  border: none;
  border-radius: 12px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: #fff;
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 2px;
  background: linear-gradient(135deg, #ff5a5a 0%, #e02020 100%);
  box-shadow: 0 6px 18px rgba(224, 32, 32, 0.4);
  transition: all 0.2s ease;
  animation: sos-pulse 1.6s ease-in-out infinite;
}
.sos-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 10px 24px rgba(224, 32, 32, 0.55);
}
.sos-btn:disabled {
  opacity: 0.7;
  cursor: not-allowed;
}
.sos-icon {
  font-size: 22px;
}
@keyframes sos-pulse {
  0%,
  100% {
    box-shadow: 0 6px 18px rgba(224, 32, 32, 0.4);
  }
  50% {
    box-shadow: 0 6px 30px rgba(224, 32, 32, 0.75);
  }
}

/* ================================================================
   菜单样式 — 深色主题
   ================================================================ */
:deep(.el-menu) {
  border-right: none !important;
  background-color: transparent !important;
}

/* --- 菜单项默认状态 --- */
:deep(.el-menu-item) {
  height: 44px;
  line-height: 44px;
  margin: 2px 8px;
  border-radius: 6px;
  color: rgba(255, 255, 255, 0.65) !important;
  font-size: 14px;
  transition: all 0.25s ease;
  position: relative;
}

:deep(.el-sub-menu .el-sub-menu__title) {
  height: 44px;
  line-height: 44px;
  margin: 2px 8px;
  border-radius: 6px;
  color: rgba(255, 255, 255, 0.65) !important;
  font-size: 14px;
  transition: all 0.25s ease;
}

/* --- 菜单项悬停 --- */
:deep(.el-menu-item:hover),
:deep(.el-sub-menu .el-sub-menu__title:hover) {
  background-color: rgba(255, 255, 255, 0.08) !important;
  color: rgba(255, 255, 255, 0.9) !important;
}

/* --- 一级菜单激活态（独立菜单项）：#1890ff 文字加粗，深蓝底 + 左侧指示条 --- */
:deep(.el-menu-item.is-active) {
  color: #fff !important;
  font-weight: 600;
  background: linear-gradient(90deg, rgba(24, 144, 255, 0.35) 0%, rgba(24, 144, 255, 0.12) 100%) !important;
}

:deep(.el-menu-item.is-active::before) {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 3px;
  height: 20px;
  background: #1890ff;
  border-radius: 0 3px 3px 0;
}

/* --- 子菜单父级标题激活态（当子项被选中时） --- */
:deep(.el-sub-menu.parent-active > .el-sub-menu__title) {
  color: #fff !important;
  font-weight: 600;
  background: linear-gradient(90deg, rgba(24, 144, 255, 0.35) 0%, rgba(24, 144, 255, 0.12) 100%) !important;
}

:deep(.el-sub-menu.parent-active > .el-sub-menu__title::before) {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 3px;
  height: 20px;
  background: #1890ff;
  border-radius: 0 3px 3px 0;
}

/* --- 子菜单展开箭头颜色 --- */
:deep(.el-sub-menu .el-sub-menu__icon-arrow) {
  color: rgba(255, 255, 255, 0.4);
  transition: all 0.25s ease;
}

:deep(.el-sub-menu.parent-active .el-sub-menu__icon-arrow) {
  color: #1890ff;
}

/* --- 二级菜单项 --- */
:deep(.el-menu--inline) {
  background: rgba(0, 0, 0, 0.15) !important;
  border-radius: 0 0 6px 6px;
  margin: 0 8px;
}

:deep(.el-menu--inline .el-menu-item) {
  padding-left: 52px !important;
  height: 40px;
  line-height: 40px;
  margin: 1px 0;
  font-size: 13px;
  border-radius: 4px;
}

/* --- 二级菜单激活态：#40a9ff，略浅，不加粗 --- */
:deep(.el-menu--inline .el-menu-item.is-active) {
  color: #40a9ff !important;
  font-weight: 400;
  background: rgba(24, 144, 255, 0.08) !important;
}

:deep(.el-menu--inline .el-menu-item.is-active::before) {
  display: none;
}

/* --- 二级菜单悬停 --- */
:deep(.el-menu--inline .el-menu-item:hover) {
  background: rgba(255, 255, 255, 0.06) !important;
  color: rgba(255, 255, 255, 0.85) !important;
}

/* ===== 侧边栏滚动条 ===== */
.sidebar .menu::-webkit-scrollbar {
  width: 4px;
}

.sidebar .menu::-webkit-scrollbar-thumb {
  background-color: rgba(255, 255, 255, 0.12);
  border-radius: 4px;
}

.sidebar .menu::-webkit-scrollbar-track {
  background-color: transparent;
}

/* ================================================================
   主内容区域
   ================================================================ */
.main {
  flex: 1;
  display: flex;
  flex-direction: column;
  height: 100vh;
  overflow: hidden;
  background-color: #f0f2f5;
}

/* ================================================================
   Header — 白色背景 + 微妙阴影
   ================================================================ */
.header {
  height: 60px;
  min-height: 60px;
  background: #fff;
  padding: 0 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.06);
  flex-shrink: 0;
  z-index: 50;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* --- 面包屑 --- */
.breadcrumb-wrapper :deep(.el-breadcrumb) {
  font-size: 14px;
}

.breadcrumb-wrapper :deep(.el-breadcrumb__item) {
  display: flex;
  align-items: center;
}

.breadcrumb-wrapper :deep(.el-breadcrumb__inner) {
  display: flex;
  align-items: center;
  gap: 4px;
  color: #666;
  font-weight: 400;
  transition: color 0.2s;
}

.breadcrumb-wrapper :deep(.el-breadcrumb__inner:hover) {
  color: #1890ff;
}

.breadcrumb-wrapper :deep(.el-breadcrumb__separator) {
  color: #ccc;
  margin: 0 6px;
}

.breadcrumb-current {
  color: #333;
  font-weight: 500;
}

/* --- Header 右侧 --- */
.header-right {
  display: flex;
  align-items: center;
  gap: 16px;
  color: #666;
  font-size: 14px;
  position: relative;
}

.header-icon {
  cursor: pointer;
  font-size: 20px;
  color: #666;
  transition: color 0.2s;
}

.header-icon:hover {
  color: #1890ff;
}

/* --- 用户下拉 --- */
.user-dropdown {
  cursor: pointer;
}

.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border-radius: 6px;
  transition: background 0.2s;
}

.user-info:hover {
  background: #f5f5f5;
}

.admin-name {
  font-size: 14px;
  color: #333;
  font-weight: 500;
  user-select: none;
}

.dropdown-arrow {
  font-size: 12px;
  color: #999;
  transition: transform 0.2s;
}

:deep(.el-dropdown-menu__item) {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}

/* ================================================================
   搜索下拉
   ================================================================ */
.search-wrapper {
  position: relative;
}

.search-dropdown {
  position: absolute;
  top: calc(100% + 8px);
  right: -50px;
  width: 360px;
  background: #fff;
  border-radius: 10px;
  box-shadow: 0 8px 30px rgba(0, 0, 0, 0.12);
  padding: 12px 16px;
  z-index: 1000;
}

.search-input-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  border-bottom: 1px solid #e8e8e8;
  padding-bottom: 8px;
}

.search-input-wrap .el-icon {
  color: #999;
}

.search-input-wrap :deep(.el-input) {
  flex: 1;
}

.search-input-wrap :deep(.el-input__wrapper) {
  box-shadow: none !important;
  padding: 0;
}

.search-input-wrap :deep(.el-input__inner) {
  font-size: 14px;
}

.close-search {
  cursor: pointer;
  color: #999;
  transition: color 0.2s;
}

.close-search:hover {
  color: #333;
}

.search-results {
  max-height: 300px;
  overflow-y: auto;
  margin-top: 8px;
}

.search-result-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  border-radius: 6px;
  cursor: pointer;
  transition: background 0.2s;
}

.search-result-item:hover {
  background: #f0f7ff;
}

.result-name {
  font-size: 14px;
  color: #333;
  font-weight: 500;
}

.result-path {
  font-size: 12px;
  color: #999;
}

.search-empty {
  padding: 16px 0;
  text-align: center;
  color: #999;
  font-size: 14px;
}

/* ================================================================
   邮件通知
   ================================================================ */
.mail-wrapper {
  position: relative;
}

.mail-badge {
  position: absolute;
  top: -6px;
  right: -10px;
}

:deep(.mail-badge .el-badge__content) {
  font-size: 10px;
  padding: 0 5px;
  height: 18px;
  line-height: 18px;
  background-color: #f56c6c;
}

.mail-dropdown {
  position: absolute;
  top: calc(100% + 8px);
  right: -80px;
  width: 380px;
  max-height: 420px;
  background: #fff;
  border-radius: 10px;
  box-shadow: 0 8px 30px rgba(0, 0, 0, 0.12);
  z-index: 1000;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.mail-enter-active,
.mail-leave-active {
  transition: opacity 0.25s ease, transform 0.25s ease;
}

.mail-enter-from,
.mail-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}

.mail-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  border-bottom: 1px solid #f0f0f0;
  flex-shrink: 0;
}

.mail-title {
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.mail-list {
  flex: 1;
  overflow-y: auto;
  padding: 4px 0;
}

.mail-item {
  padding: 10px 16px;
  cursor: pointer;
  transition: background 0.2s;
  position: relative;
  border-bottom: 1px solid #f5f5f5;
}

.mail-item:hover {
  background: #f8f9fa;
}

.mail-item.unread {
  background: #f0f7ff;
}

.mail-item.unread:hover {
  background: #e6f0ff;
}

.mail-item-title {
  font-size: 14px;
  font-weight: 500;
  color: #333;
}

.mail-item.unread .mail-item-title {
  font-weight: 600;
}

.mail-item-content {
  font-size: 13px;
  color: #666;
  margin-top: 2px;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.mail-item-time {
  font-size: 12px;
  color: #999;
  margin-top: 4px;
}

.mail-dot {
  position: absolute;
  top: 14px;
  right: 16px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #1890ff;
}

.mail-footer {
  padding: 8px 16px;
  border-top: 1px solid #f0f0f0;
  text-align: center;
  flex-shrink: 0;
}

/* ================================================================
   标签页栏 — 现代化设计
   ================================================================ */
.tabs-bar {
  display: flex;
  align-items: center;
  background: #fff;
  border-bottom: 1px solid #f0f0f0;
  padding: 0 12px;
  min-height: 38px;
  flex-shrink: 0;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);
}

.tabs-container {
  display: flex;
  flex: 1;
  overflow-x: auto;
  gap: 4px;
  padding: 5px 0;
}

.tabs-container::-webkit-scrollbar {
  height: 2px;
}

.tabs-container::-webkit-scrollbar-thumb {
  background: #d0d0d0;
  border-radius: 2px;
}

.tab-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 14px;
  border-radius: 4px;
  cursor: pointer;
  font-size: 13px;
  color: #666;
  white-space: nowrap;
  transition: all 0.2s ease;
  background: transparent;
  border: 1px solid transparent;
  flex-shrink: 0;
}

.tab-item:hover {
  background: #f5f5f5;
  color: #333;
}

.tab-item.active {
  background: #e6f4ff;
  color: #1890ff;
  font-weight: 500;
  border-color: rgba(24, 144, 255, 0.2);
}

.tab-name {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tab-close {
  font-size: 13px;
  color: #bbb;
  border-radius: 3px;
  padding: 1px;
  transition: all 0.15s;
  cursor: pointer;
}

.tab-close:hover {
  background: rgba(0, 0, 0, 0.08);
  color: #666;
}

.tab-item.active .tab-close:hover {
  color: #1890ff;
}

.tabs-actions {
  flex-shrink: 0;
  padding-left: 8px;
  margin-left: 4px;
  border-left: 1px solid #f0f0f0;
}

/* ================================================================
   内容区域
   ================================================================ */
.content {
  flex: 1;
  padding: 16px 20px;
  overflow-y: auto;
  background-color: #f0f2f5;
}

/* ===== 内容区域滚动条 ===== */
.content::-webkit-scrollbar {
  width: 6px;
}

.content::-webkit-scrollbar-thumb {
  background-color: #d0d0d0;
  border-radius: 4px;
}

.content::-webkit-scrollbar-track {
  background-color: transparent;
}

/* ================================================================
   响应式
   ================================================================ */
@media (max-width: 768px) {
  .search-dropdown {
    width: 300px;
    right: -30px;
  }

  .mail-dropdown {
    width: 320px;
    right: -60px;
  }
}

/* ===== 右下角返回大屏悬浮按钮 ===== */
.bigscreen-return {
  position: fixed;
  right: 28px;
  bottom: 28px;
  z-index: 3000;
  width: 48px;
  height: 48px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: none;
  border-radius: 50%;
  color: #fff;
  background: linear-gradient(135deg, #1890ff 0%, #38bdf8 100%);
  box-shadow:
    0 8px 22px -6px rgba(24, 144, 255, 0.7),
    0 0 0 4px rgba(24, 144, 255, 0.12);
  cursor: pointer;
  transition: transform 0.2s ease, box-shadow 0.2s ease;
  animation: bigscreen-return-in 0.24s cubic-bezier(0.2, 0.9, 0.3, 1) both;
}

.bigscreen-return:hover {
  transform: translateY(-2px);
  box-shadow:
    0 12px 26px -6px rgba(24, 144, 255, 0.85),
    0 0 0 5px rgba(24, 144, 255, 0.18);
}

.bigscreen-return:active {
  transform: scale(0.94);
}

@keyframes bigscreen-return-in {
  from {
    opacity: 0;
    transform: translateY(12px) scale(0.85);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.care-alert-strip {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 48px;
  margin: 0 0 12px;
  padding: 8px 14px;
  border: 1px solid var(--el-color-danger-light-5);
  border-radius: 10px;
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger-dark-2);
}
.care-alert-count {
  font-weight: 700;
  white-space: nowrap;
}
.care-alert-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.care-alert-waiting {
  animation: care-alert-pulse 1.8s ease-in-out infinite;
}
@keyframes care-alert-pulse {
  50% {
    box-shadow: inset 0 0 0 1px var(--el-color-danger-light-5);
    background: var(--el-color-danger-light-8);
  }
}
@media (prefers-reduced-motion: reduce) {
  .care-alert-waiting {
    animation: none;
  }
}
.care-mobile,
.mobile-toggle.el-button,
.menu-mask {
  display: none;
}
@media (max-width: 768px) {
  .sidebar {
    display: none;
  }
  .sidebar.menu-open {
    display: flex;
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 110;
  }
  .menu-mask {
    position: fixed;
    inset: 0;
    display: block;
    border: none;
    background: var(--el-overlay-color-lighter);
    z-index: 105;
  }
  .mobile-toggle.el-button {
    display: inline-flex;
    width: 42px;
    height: 42px;
    padding: 0;
    font-size: 20px;
  }
  .header-left {
    gap: 4px;
  }
  .header-right {
    gap: 12px;
  }
  .header-right .el-divider,
  .header-right .admin-name {
    display: none;
  }
  .user-info {
    gap: 4px;
    padding: 4px;
  }
  .care-mobile {
    display: flex;
    flex: 0 0 auto;
    gap: 2px;
    padding: 5px max(6px, env(safe-area-inset-right)) calc(5px + env(safe-area-inset-bottom)) max(6px, env(safe-area-inset-left));
    background: #fff;
    border-top: 1px solid #e2e8f0;
  }
  .mobile-tab {
    flex: 1 1 0;
    min-width: 0;
    min-height: 54px;
    border: 0;
    border-radius: 12px;
    background: transparent;
    color: #526177;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 2px;
    padding: 2px;
    font: inherit;
    font-size: 11px;
    line-height: 15px;
    cursor: pointer;
  }
  .mobile-tab > span:last-child {
    max-width: 100%;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
  .mobile-tab-icon {
    position: relative;
    width: 42px;
    height: 27px;
    border-radius: 20px;
    display: grid;
    place-items: center;
    font-size: 19px;
  }
  .mobile-tab[aria-current='page'] {
    color: #1659ad;
    font-weight: 650;
  }
  .mobile-tab[aria-current='page'] .mobile-tab-icon { background: #e8f1ff; }
  .mobile-tab.has-alert { color: #b42332; }
  .mobile-tab.has-alert .mobile-tab-icon { background: #fff0f1; }
  .mobile-tab-count {
    position: absolute;
    top: -2px;
    right: 0;
    color: white;
    background: #be2334;
    border-radius: 10px;
    min-width: 15px;
    padding: 0 3px;
    font-size: 10px;
    line-height: 15px;
    text-align: center;
  }
  .layout, .main {
    height: 100dvh;
    min-width: 0;
  }
  .mobile-care-shell .tabs-bar {
    display: none;
  }
  .mobile-care-shell .header {
    box-sizing: border-box;
    height: calc(54px + env(safe-area-inset-top));
    min-height: calc(54px + env(safe-area-inset-top));
    padding-top: env(safe-area-inset-top);
  }
  .mobile-care-shell .content {
    background: #f4f6fa;
  }
  .header {
    padding: 0 12px;
  }

  .content {
    padding: 12px;
  }
  .care-alert-strip {
    align-items: flex-start;
    flex-wrap: wrap;
  }
  .care-alert-label {
    order: 3;
    flex-basis: 100%;
  }
}
@media (max-width: 480px) {
  .breadcrumb-wrapper :deep(.el-breadcrumb__item:not(:last-child)) {
    display: none;
  }
  .search-dropdown {
    width: 280px;
    right: -20px;
  }

  .mail-dropdown {
    width: 280px;
    right: -40px;
  }

  .tab-name {
    max-width: 60px;
  }

  .tabs-bar {
    padding: 0 8px;
  }
}

/* Do not restyle the desktop administrator shell. */
@media (max-width: 768px) {
  .mobile-care-shell .header {
    background: #fafdff; border-bottom: 1px solid #dce9f3;
  }
  .mobile-care-shell .content { background: #eff6fb; }
  .mobile-care-shell .care-mobile {
    background: #fbfdff; border-top-color: #dce9f3;
    box-shadow: 0 -4px 14px rgba(27, 78, 119, 0.045);
  }
  .mobile-care-shell .mobile-tab[aria-current='page'] { background: #eef5fc; }
  .mobile-care-shell .mobile-tab[aria-current='page'] .mobile-tab-icon { background: #e2eefb; }
  .mobile-care-shell .care-alert-strip { border-radius: 13px; }
}
/* Dialog is teleported to body; content classes remain scoped to this shell. */
.caregiver-alert-pop-content {
  display: flex; align-items: flex-start; gap: 14px; padding: 4px 0 14px;
  color: #322526; font-size: 17px; line-height: 1.55;
}
.caregiver-alert-pop-content strong { font-size: 22px; color: #aa2431; }
.caregiver-alert-pop-content p { margin: 7px 0 0; }
.caregiver-alert-pop-icon {
  display: flex; flex: 0 0 44px; width: 44px; height: 44px; align-items: center; justify-content: center;
  border-radius: 50%; color: white; background: #b42332; font-size: 27px; font-weight: 800;
}
.caregiver-alert-pop-actions { display: flex; gap: 12px; justify-content: stretch; margin-top: 12px; }
.caregiver-alert-pop-actions .el-button { flex: 1; height: 46px; font-size: 15px; margin: 0; }
</style>
