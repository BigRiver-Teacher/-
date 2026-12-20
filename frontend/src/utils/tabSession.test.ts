// @vitest-environment happy-dom
import { afterEach, expect, it, vi } from 'vitest'
import { clearTabs, restorePaths, savePaths } from './tabSession'

const owner = { id: 15, role: 'elder' }
const allowed = new Set(['/elder/home', '/care/work'])

afterEach(() => {
  vi.unstubAllGlobals()
  sessionStorage.clear()
})

it('按原顺序恢复，去重并过滤失效、越权页面及详情参数', () => {
  savePaths(owner, [
    '/care/work',
    '/care/work',
    '/home/device',
    '/care/visits?id=11',
    '/elder/home',
    '/removed',
  ])
  expect(restorePaths(owner, allowed)).toEqual(['/care/work', '/elder/home'])
})

it.each([
  { id: 16, role: 'elder' },
  { id: 15, role: 'admin' },
])('换号或换角色不恢复标签 %o', (other) => {
  savePaths(owner, ['/care/work'])
  expect(restorePaths(other, allowed)).toEqual([])
  expect(restorePaths(owner, allowed)).toEqual([])
})

it('退出仅清理标签缓存', () => {
  sessionStorage.setItem('unrelated', 'ok')
  savePaths(owner, ['/care/work'])
  clearTabs()
  expect(restorePaths(owner, allowed)).toEqual([])
  expect(sessionStorage.getItem('unrelated')).toBe('ok')
})

it('损坏的缓存和存储不可用都不会阻止导航', () => {
  savePaths(owner, ['/care/work'])
  sessionStorage.setItem(sessionStorage.key(0)!, '{')
  expect(restorePaths(owner, allowed)).toEqual([])
  vi.stubGlobal('sessionStorage', undefined)
  savePaths(owner, ['/care/work'])
  expect(restorePaths(owner, allowed)).toEqual([])
  clearTabs()
})
