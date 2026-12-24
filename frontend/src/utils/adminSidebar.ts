import type { Router } from 'vue-router'

export function layoutPaths(router: Router, role: string): Set<string> {
  return new Set(
    router
      .getRoutes()
      .filter((record) => {
        if (!record.meta.title || record.redirect || record.name === 'NotFound') return false
        const target = router.resolve(record.path)
        const roles = target.meta.roles as string[] | undefined
        return target.matched.length > 1 && !!roles?.includes(role)
      })
      .map((record) => record.path),
  )
}

export interface SidebarEntry {
  path: string
  name: string
  icon: string
  children?: SidebarEntry[] | null
}

// 只声明展示顺序和分组。实际入口、名称和图标来自角色菜单及已启用的照护功能。
const sections = [
  {
    name: '告警与处置',
    icon: 'Bell',
    paths: [
      '/home/alert/list',
      '/home/warning',
      '/care/alerts',
      '/home/alert/community',
    ],
  },
  {
    name: '老人管理',
    icon: 'User',
    paths: [
      '/home/elder/base',
      '/care/risk',
      '/home/elder/gait',
      '/home/elder/fall-record',
      '/home/elder/health-note',
    ],
  },
  {
    name: '照护服务',
    icon: 'UserFilled',
    paths: ['/care/visits', '/home/schedule', '/home/caregiver', '/care/primary', '/care/consent'],
  },
  {
    name: '康养与咨询',
    icon: 'Headset',
    paths: ['/home/intervention', '/home/expert', '/home/chat-monitor'],
  },
  {
    name: '设备与空间',
    icon: 'House',
    paths: ['/home/device', '/home/space'],
  },
  {
    name: '系统设置',
    icon: 'Setting',
    paths: [
      '/home/system/permission',
      '/home/system/log',
      '/home/system/backup',
      '/home/alert/preference',
      '/home/alert/push-log',
      '/home/system/model',
      '/home/algo-test',
      '/home/custom/sidebar', '/home/custom/dashboard', '/home/custom/mobile',
    ],
  },
]

export function groupAdminSidebar(items: SidebarEntry[], canOpenDashboard = false): SidebarEntry[] {
  const pages = new Map<string, SidebarEntry>()
  for (const item of items) {
    for (const page of item.children?.length ? item.children : [item]) {
      if (page.path) pages.set(page.path, page)
    }
  }

  const result: SidebarEntry[] = []
  function take(path: string) {
    const page = pages.get(path)
    pages.delete(path)
    return page
  }

  const dashboard = take('/home/management')
  const work = take('/care/work')
  if (dashboard || (work && canOpenDashboard)) {
    result.push({ path: '/home/management', name: '工作台', icon: dashboard?.icon || 'HomeFilled' })
  } else if (work) result.push(work)
  for (const { name, icon, paths } of sections) {
    const children = paths.map(take).filter(Boolean)
    if (children.length) result.push({ path: 'group:' + name, name, icon, children })
  }
  // 新增的后端入口在归类前仍可直接访问。
  const profile = take('/home/profile')
  result.push(...pages.values())
  if (profile) result.push(profile)
  return result
}

import type { SidebarConfig, MobileTab } from '@/api/custom'
const oldPaths: Record<string, string> = {
  '1': '/home/management',
  '2': '/home/warning',
  '3-1': '/home/elder/base',
  '3-2': '/home/elder/gait',
  '3-3': '/home/elder/fall-record',
  '3-4': '/home/elder/health-note',
  '6': '/home/device',
  '7': '/home/expert',
  '8': '/home/caregiver',
  '9': '/home/profile',
  '10-1': '/home/alert/list',
  '10-2': '/home/alert/push-log',
  '10-3': '/home/alert/community',
  '10-4': '/home/alert/preference',
  '11': '/home/space',
  '12': '/home/intervention',
  '13': '/home/schedule',
  '14-1': '/home/system/permission',
  '14-2': '/home/system/log',
  '14-3': '/home/system/backup',
  '14-4': '/home/system/model',
  '15-1': '/home/custom/sidebar',
  '15-2': '/home/custom/dashboard',
  '15-3': '/home/custom/mobile',
  'home-management': '/home/management',
  'data-elder': '/home/elder/base',
  'data-device': '/home/device',
  'alert-list': '/home/alert/list',
  'system-log': '/home/system/log',
}
const groupIds = ['alerts', 'elders', 'care', 'wellness', 'devices', 'system']
// 仅按现有授权路由合并。旧菜单编号不再承担路由或权限判断。
export function personalize(defaults: SidebarEntry[], config: Partial<SidebarConfig> = {}) {
  // 旧版演示库只有五个固定入口，不能用其四个示例分组覆盖当前默认结构。
  const sample = ['home-management', 'data-elder', 'data-device', 'alert-list', 'system-log']
  const titles = ['首页概览', '老人档案', '设备管理', '告警列表', '操作日志']
  if (
    config.items?.length === sample.length &&
    config.items.every(
      (p, i) => p?.id === sample[i] && p.visible !== false && p.name === titles[i],
    ) &&
    config.groups?.map((g) => g.name).join(',') === '工作台,数据管理,告警联动,系统设置'
  )
    config = {}
  const groups: Record<string, { name: string; icon: string }> = Object.create(null)
  const pages = new Map<string, { page: SidebarEntry; parentId: string | null }>()
  for (const node of defaults) {
    if (node.children?.length) {
      const id = groupIds[sections.findIndex((s) => 'group:' + s.name === node.path)] || node.path
      groups[id] = { name: node.name, icon: node.icon }
      for (const page of node.children) pages.set(page.path, { page, parentId: id })
    } else pages.set(node.path, { page: node, parentId: null })
  }
  for (const g of config.groups || []) {
    if (g && /^[a-zA-Z0-9_-]+$/.test(g.id) && g.name?.trim())
      groups[g.id] = { name: g.name.trim(), icon: groups[g.id]?.icon || 'Grid' }
  }
  const rows = []
  const seen = new Set<string>()
  for (const pref of [
    ...(config.items || []),
    ...[...pages.keys()].map((id) => ({ id }) as Partial<SidebarConfig['items'][number]>),
  ]) {
    if (!pref?.id) continue
    const path = oldPaths[pref.id] || pref.id
    const source = pages.get(path)
    if (!source || seen.has(path)) continue
    seen.add(path)
    const group =
      pref.group === null ? null : pref.group && groups[pref.group] ? pref.group : source.parentId
    rows.push({
      id: path,
      route: path,
      path,
      name: pref.name?.trim() || source.page.name,
      icon: pref.icon && /^[A-Z][A-Za-z0-9]*$/.test(pref.icon) ? pref.icon : source.page.icon,
      parentId: group,
      visible: pref.visible !== false,
    })
  }
  const rendered: SidebarEntry[] = []
  const placed = new Map<string, SidebarEntry>()
  for (const page of rows) {
    if (!page.visible) continue
    const id = page.parentId
    if (!id) {
      rendered.push(page)
      continue
    }
    if (!placed.has(id)) {
      const node = { ...groups[id], path: 'group:' + id, children: [] }
      rendered.push(node)
      placed.set(id, node)
    }
    placed.get(id)!.children!.push(page)
  }
  const savedGroups = new Set(config.groups?.map((g) => g.id))
  for (const id of Object.keys(groups))
    if (config.groups && !savedGroups.has(id) && !rows.some((r) => r.parentId === id))
      delete groups[id]
  return { groups, rows, rendered }
}
export function shortcuts(nodes: SidebarEntry[], tabs: MobileTab[] | undefined, role: string) {
  const pages = new Map(
    nodes.flatMap((n) => (n.children?.length ? n.children : [n])).map((n) => [n.path, n]),
  )
  const legacy: Record<string, string> = {
    '/home': '/home/management',
    '/warning': '/home/warning',
    '/elder': '/home/elder/base',
    '/device': '/home/device',
    '/profile': '/home/profile',
  }
  const result: MobileTab[] = []
  for (const pref of tabs || []) {
    if (!pref?.path) continue
    const path = legacy[pref.path] || pref.path,
      node = pages.get(path)
    if (node) {
      result.push({
        id: path,
        path,
        name: pref.name?.trim() || node.name,
        icon: node.icon,
        visible: pref.visible !== false,
      })
      pages.delete(path)
    }
  }
  const configured = result.length > 0
  const preferred: Record<string, string[]> = {
    admin: [
      '/home/management',
      '/home/alert/list',
      '/home/elder/base',
      '/home/device',
      '/home/profile',
    ],
    expert: [
      '/expert/workbench',
      '/expert/consult',
      '/care/work',
      '/care/risk',
      '/expert/schedule',
      '/expert/profile',
    ],
    caregiver: [
      '/caregiver/workbench',
      '/care/visits',
      '/care/alerts',
      '/caregiver/task',
      '/care/work',
      '/caregiver/elder',
    ],
    supervisor: [
      '/supervisor/schedule',
      '/care/visits',
      '/care/alerts',
      '/care/work',
      '/supervisor/apply',
      '/supervisor/team',
    ],
    elder: ['/elder/home', '/care/alerts', '/care/visits', '/elder/consult', '/elder/reminder'],
  }
  const order = preferred[role === 'staff' ? 'admin' : role] || []
  const sorted = [...new Set([...order, ...pages.keys()])]
    .map((path) => pages.get(path))
    .filter((n): n is SidebarEntry => !!n)
  for (const node of sorted) {
    const visible = !configured && (order.includes(node.path) || result.length < 2)
    result.push({
      id: node.path,
      path: node.path,
      name: role === 'elder' && node.path === '/care/visits' ? '家人照护' : node.name,
      icon: node.icon,
      visible,
    })
  }
  return result
}
