import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getMenus } from '@/api/menu'
import {
  getSidebarConfig,
  getMobileConfig,
  type SidebarConfig,
  type MobileConfig,
} from '@/api/custom'
import { type SidebarEntry, groupAdminSidebar, personalize, shortcuts } from '@/utils/adminSidebar'
import { useUserStore } from '@/stores/user'

export const useMenuStore = defineStore('menuStore', () => {
  const user = useUserStore()
  const authorized = ref<SidebarEntry[]>([])
  const saved = ref<Partial<SidebarConfig>>({})
  const mobile = ref<Partial<MobileConfig>>({})
  const careEnabled = ref(false)
  const ready = ref(false)
  const canOpenAdminDashboard = ref(false)
  const role = computed(() => user.userInfo?.role || '')
  const canUseWork = computed(() => careEnabled.value && authorized.value.some((item) => item.path === '/care/work'))
  const admin = computed(() => ['admin', 'staff'].includes(role.value))
  const defaults = computed(() => {
    const nodes = authorized.value.filter(
      (item) => careEnabled.value || !item.path.startsWith('/care/'),
    )
    return admin.value ? groupAdminSidebar(nodes, canOpenAdminDashboard.value) : nodes
  })
  const sidebar = computed(() =>
    admin.value ? personalize(defaults.value, saved.value).rendered : defaults.value,
  )
  const mobileLinks = computed(() =>
    shortcuts(defaults.value, mobile.value.tabList, role.value).filter((x) => x.visible),
  )
  let version = 0
  async function initialize(allowed: Set<string>, checkCare: () => Promise<{ enabled: boolean }>) {
    const token = user.token,
      n = ++version
    ready.value = false
    authorized.value = []
    saved.value = {}
    mobile.value = {}
    careEnabled.value = false
    canOpenAdminDashboard.value = false
    const [menus, prefs, nav, care] = await Promise.allSettled([
      getMenus(),
      admin.value ? getSidebarConfig() : null,
      getMobileConfig(),
      checkCare(),
    ])
    if (n !== version || user.token !== token) return
    if (menus.status === 'fulfilled')
      authorized.value = menus.value.data.data
        .flatMap((m) => (m.children?.length ? m.children : [m]))
        .filter((m) => allowed.has(m.path))
    if (prefs.status === 'fulfilled') saved.value = prefs.value?.data.data || {}
    if (nav.status === 'fulfilled') mobile.value = nav.value.data.data || {}
    careEnabled.value = care.status === 'fulfilled' && care.value.enabled
    canOpenAdminDashboard.value = allowed.has('/home/management')
    ready.value = true
  }
  return { initialize, defaults, sidebar, canUseWork, careEnabled, ready, mobile, mobileLinks, saved }
})
