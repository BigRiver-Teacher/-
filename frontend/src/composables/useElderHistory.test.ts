import { expect, it, vi } from 'vitest'
import { loadHistory } from './useElderHistory'

it('按档案 ID 读取所有页，同名老人互不混入', async () => {
  const pages = [[{ id: 10, elderId: 1, name: '同名' }], [{ id: 11, elderId: 2, name: '同名' }]]
  const fetch = vi.fn(async ({ page }: { page: number }) => ({
    data: { data: { list: pages[page - 1], total: 2 } },
  }))
  expect(await loadHistory(fetch, 2, () => false)).toEqual(pages[1])
  expect(fetch).toHaveBeenLastCalledWith({ page: 2, elderId: 2, size: 500 })
  expect(await loadHistory(fetch, undefined, () => false)).toEqual(pages.flat())
})

it('切换档案后停止旧请求的翻页', async () => {
  const fetch = vi.fn(async () => ({ data: { data: { list: [{ id: 1, elderId: 1 }], total: 5 } } }))
  expect(await loadHistory(fetch, 1, () => true)).toEqual([])
  expect(fetch).toHaveBeenCalledTimes(1)
})
