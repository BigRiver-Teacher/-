import { expect, it } from 'vitest'
import { groupAdminSidebar, type SidebarEntry } from './adminSidebar'

function page(path: string): SidebarEntry {
  return { path, name: path, icon: 'Menu' }
}

it('合并照护、独立入口和已有的告警子菜单，保留页面信息并按路径去重', () => {
  const list = { ...page('/home/alert/list'), name: '实时告警列表', icon: 'List' }
  const warning = page('/home/warning')
  const flow = page('/care/alerts')
  const menu = groupAdminSidebar([
    flow,
    { ...page('/home/alert'), children: [list] },
    warning,
    page('/care/work'),
    page('/home/management'),
    warning,
  ])
  expect(menu.map((item) => item.name)).toEqual(['工作台', '告警与处置'])
  expect(menu[1].children).toEqual([list, warning, flow])
})

it('只展示现有入口，照护关闭时不补齐缺项，也不留下空分组', () => {
  const profile = page('/home/profile')
  const device = page('/home/device')
  const extra = page('/home/new-page')
  const menu = groupAdminSidebar([profile, extra, device])
  expect(menu).toEqual([
    expect.objectContaining({ name: '设备与空间', children: [device] }),
    extra,
    profile,
  ])
  expect(groupAdminSidebar([])).toEqual([])
  expect(groupAdminSidebar([], true)).toEqual([])
})

it('旧库仅返回照护菜单时，在已通过路由角色检查的情况下仍统一到管理工作台', () => {
  const work = page('/care/work')
  const alerts = page('/care/alerts')
  expect(groupAdminSidebar([work, alerts], true)).toEqual([
    { path: '/home/management', name: '工作台', icon: 'HomeFilled' },
    expect.objectContaining({ name: '告警与处置', children: [alerts] }),
  ])
  expect(groupAdminSidebar([work], false)).toEqual([work])
})

import { personalize, shortcuts } from './adminSidebar'
it('keeps authorization separate from customization, migrates legacy IDs, preserves new routes', () => {
  const entries = groupAdminSidebar([
    { path: '/home/device', name: '设备', icon: 'Connection' },
    ...[page('/care/work'), page('/care/alerts')],
  ])
  const changed = personalize(entries, {
    items: [
      { id: '6', name: '设备维护', icon: 'Grid', group: null, visible: true },
      { id: '/expert/consult', name: '咨询', icon: 'User', group: null, visible: true },
    ],
  })
  expect(changed.rendered[0]).toMatchObject({ path: '/home/device', name: '设备维护' })
  expect(changed.rows.some((n) => n.path === '/expert/consult')).toBe(false)
  expect(changed.rows.some((n) => n.path === '/care/work')).toBe(true)
})
it('filters mobile paths by the current role and preserves explicit hidden entries', () => {
  const nodes = [page('/care/work'), page('/care/visits')]
  const list = shortcuts(
    nodes,
    [
      { path: '/home/system/log', name: '日志', id: 'log', icon: 'Grid', visible: true },
      { path: '/care/work', name: '工作', icon: 'Grid', visible: false, id: 'work' },
    ],
    'elder',
  )
  expect(list.some((x) => x.visible)).toBe(false)
  expect(list.some((x) => x.path === '/home/system/log')).toBe(false)
  expect(shortcuts(nodes, undefined, 'elder').some((x) => x.visible)).toBe(true)
})

it('管理端默认导航只显示一个工作台，保留业务入口', () => {
  const links = [
    ...[page('/care/work'), page('/care/alerts')],
    page('/home/device'),
    page('/home/management'),
    page('/home/profile'),
  ]
  const visible = shortcuts(groupAdminSidebar(links), undefined, 'admin').filter(
    (item) => item.visible,
  )
  expect(visible.map((n) => n.path)).toEqual([
    '/home/management',
    '/home/device',
    '/home/profile',
  ])
})
it('旧演示配置不替换管理员默认折叠分组', () => {
  const defaults = groupAdminSidebar([
    page('/home/management'),
    page('/home/elder/base'),
    page('/home/device'),
    page('/home/alert/list'),
    page('/home/system/log'),
  ])
  const names = ['首页概览', '老人档案', '设备管理', '告警列表', '操作日志']
  const groups = ['工作台', '数据管理', '告警联动', '系统设置'].map((name, i) => ({
    id: String(i),
    name,
  }))
  const items = ['home-management', 'data-elder', 'data-device', 'alert-list', 'system-log'].map(
    (id, i) => ({ id, name: names[i], icon: 'Grid', group: '1', visible: true }),
  )
  expect(personalize(defaults, { groups, items }).rendered.map((n) => n.name)).toEqual(
    defaults.map((n) => n.name),
  )
})
