import { expect, it, vi } from 'vitest'
vi.mock('@/api/custom', () => ({ getDashboardConfig: vi.fn() }))
import { mergeCards } from './dashboard'

it('按稳定编号保留顺序，忽略过期数值、重复项和无效宽度', () => {
  const legacy = {
    name: '今日记录',
    id: '7',
    visible: true,
    colspan: 2,
    previewValue: 123456,
    icon: 'Grid',
    color: '#33aa88',
    type: '统计',
  }
  const result = mergeCards([
    legacy,
    legacy,
    { ...legacy, id: 'm1', colspan: 10 },
    { ...legacy, id: 'invalid' },
  ])
  expect(result.map((c) => c.id)).toEqual(['m4', 'm1', 'm2', 'm3', 'm5', 'm6'])
  expect(result[0]).toMatchObject({ name: '今日记录', colspan: 2, color: '#33aa88' })
  expect(result[0]).not.toHaveProperty('previewValue')
  expect(result[1].colspan).toBe(1)
  result[2].name = '修改草稿'
  expect(mergeCards()[1].name).toBe('在线设备')
})
