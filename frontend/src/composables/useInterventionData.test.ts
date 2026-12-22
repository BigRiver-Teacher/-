import { effectScope } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { getElderList } from '@/api/elder'
import { getInterventionList } from '@/api/intervention'
import { useInterventionData } from './useInterventionData'

vi.mock('@/api/elder', () => ({ getElderList: vi.fn() }))
vi.mock('@/api/intervention', () => ({ getInterventionList: vi.fn() }))

const mockGetElderList = vi.mocked(getElderList)
const mockGetInterventionList = vi.mocked(getInterventionList)

afterEach(() => {
  vi.resetAllMocks()
})

describe('useInterventionData', () => {
  it('loads and maps records, then filters and paginates by elder name', async () => {
    mockGetElderList.mockResolvedValue({
      data: { data: { list: [{ id: 9, name: '陈阿妹' }] } },
    } as any)
    mockGetInterventionList.mockResolvedValue({
      data: {
        data: {
          list: [
            {
              id: 1,
              name: '跌倒风险评估',
              type: 'FALL_PREVENTION',
              status: 'ongoing',
              priority: 'urgent',
              rating: 4.5,
              associatedElders: '[9]',
              goals: '["平衡训练"]',
              measures: '["步行练习"]',
              startDate: '2026-12-01T09:00:00',
            },
            { id: 2, name: '认知训练', type: 'COGNITIVE_TRAINING', status: 'completed', rating: 3 },
          ],
        },
      },
    } as any)
    const scope = effectScope()
    const data = scope.run(() => useInterventionData())!

    await data.loadElderOptions()
    await data.loadData()

    expect(data.stats).toMatchObject({ total: 2, ongoing: 1, completed: 1, avgRating: 3.8 })
    expect(data.interventionList.value[0]).toMatchObject({
      associatedElders: [9],
      goals: ['平衡训练'],
      measures: ['步行练习'],
      startDate: '2026-12-01 09:00:00',
    })
    data.filterForm.elderName = '陈阿'
    expect(data.total.value).toBe(1)
    expect(data.paginatedList.value.map((item) => item.id)).toEqual([1])
    scope.stop()
  })
})

it('keeps paused plans separate from pending review after reload and filtering', async () => {
  mockGetInterventionList.mockResolvedValue({data:{data:{list:[{id:1,status:'PAUSED'}, {id:2,status:'pending'}]}}} as any)
  const scope = effectScope()
  const data = scope.run(()=>useInterventionData())!
  await data.loadData()
  expect(data.stats).toMatchObject({total:2,paused:1,pendingReview:1,ongoing:0})
  data.filterForm.status='paused'
  await import('vue').then(v=>v.nextTick())
  expect(data.stats).toMatchObject({total:1,paused:1,pendingReview:0})
  scope.stop()
})
