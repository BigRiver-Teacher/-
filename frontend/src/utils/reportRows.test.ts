import { expect, it, vi } from 'vitest'
import { selectedIds, collectPages } from './reportRows'

it('保留长编号，跨页去重，仅允许完整的当前选择', () => {
  const rows = [{ id: '2134326346115248101' }, { id: 7 }, { id: 7 }]
  expect(selectedIds(rows)).toEqual(['2134326346115248101', '7'])
  expect(selectedIds(rows, [7, '7'])).toEqual(['7'])
  expect(() => selectedIds(rows, [8, 7])).toThrow('筛选范围')
})
it('在服务端限制单页返回量时读取全部匹配行', async () => {
  const fetchPage = vi.fn(async ({ page }) => ({
    data: { data: { list: [{ id: page }], total: 3 } },
  }))
  const rows = await collectPages(fetchPage, { size: 500, status: 'pending' })
  expect(rows.map((r) => r.id)).toEqual([1, 2, 3])
  expect(fetchPage).toHaveBeenLastCalledWith({ page: 3, size: 500, status: 'pending' })
})
it('分页未前进时停止，避免误报已导出全部', async () => {
  await expect(
    collectPages(async () => ({ data: { data: { list: [{ id: 1 }], total: 3 } } }), {}),
  ).rejects.toThrow('分页数据')
})
