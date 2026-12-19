import { effectScope } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { getExpertList } from '@/api/expert'
import { getConsultList } from '@/api/consult'
import {
  formatSchedule,
  mapConsult,
  mapExpert,
  useExpertData,
} from './useExpertData'

vi.mock('@/api/expert', () => ({ getExpertList: vi.fn() }))
vi.mock('@/api/consult', () => ({ getConsultList: vi.fn() }))

const mockGetExpertList = vi.mocked(getExpertList)
const mockGetConsultList = vi.mocked(getConsultList)

afterEach(() => {
  vi.resetAllMocks()
})

describe('expert data mapping', () => {
  it('maps title, status, schedule and consultation time while preserving fields', () => {
    expect(
      mapExpert({
        id: 7,
        name: '李医生',
        title: 'chief_physician',
        status: 'ACTIVE',
        schedule: '{"mon":"AM","fri":"FULL"}',
      }),
    ).toMatchObject({
      id: 7,
      name: '李医生',
      title: '主任医师',
      status: 'online',
      schedule: '周一(上午) 周五(全天)',
    })
    expect(formatSchedule('{invalid')).toBe('{invalid')
    expect(mapConsult({ id: 3, consultTime: '2026-12-18T09:30:00' })).toEqual({
      id: 3,
      consultTime: '2026-12-18T09:30:00',
      time: '2026-12-18 09:30:00',
    })
  })
})

describe('useExpertData', () => {
  it('loads both lists with existing paging requests and computes statistics', async () => {
    const today = new Date().toISOString().split('T')[0]
    mockGetExpertList.mockResolvedValue({
      data: { data: { list: [{ id: 1, title: 'attendee', status: 'ACTIVE' }] } },
    } as any)
    mockGetConsultList.mockResolvedValue({
      data: {
        data: {
          list: [
            { id: 1, consultTime: `${today}T09:00:00`, status: 'pending' },
            { id: 2, consultTime: `${today}T10:00:00`, status: 'ongoing' },
            { id: 3, consultTime: '2026-12-01T10:00:00', status: 'completed', rating: 4 },
            { id: 4, consultTime: '2026-12-02T10:00:00', status: 'completed', rating: 5 },
          ],
        },
      },
    } as any)

    const scope = effectScope()
    const data = scope.run(() => useExpertData())!
    await data.loadData()

    expect(mockGetExpertList).toHaveBeenCalledWith({ page: 1, size: 10000 })
    expect(mockGetConsultList).toHaveBeenCalledWith({ page: 1, size: 10000 })
    expect(data.expertList.value[0]).toMatchObject({ title: '主治医师', status: 'online' })
    expect(data.stats).toMatchObject({
      totalExperts: 1,
      todayConsultations: 2,
      pendingAssign: 1,
      ongoingConsultations: 1,
      avgSatisfaction: 4.5,
    })
    scope.stop()
  })

  it('filters and paginates experts, then reset returns to the first page', () => {
    const scope = effectScope()
    const data = scope.run(() => useExpertData())!
    data.expertList.value = [
      { id: 1, name: '张三', title: '主任医师', status: 'online' },
      { id: 2, name: '张四', title: '主任医师', status: 'offline' },
      { id: 3, name: '李五', title: '康复师', status: 'online' },
    ]
    data.expertPageSize.value = 1
    data.expertFilter.name = '张'
    data.expertFilter.status = 'online'
    expect(data.expertTotal.value).toBe(1)
    expect(data.paginatedExperts.value.map((item) => item.id)).toEqual([1])

    data.expertPage.value = 2
    data.resetExpertFilter()
    expect(data.expertPage.value).toBe(1)
    expect(data.expertTotal.value).toBe(3)
    expect(data.paginatedExperts.value.map((item) => item.id)).toEqual([1])
    scope.stop()
  })

  it('filters consultation records by status and date range with pagination', () => {
    const scope = effectScope()
    const data = scope.run(() => useExpertData())!
    data.consultList.value = [
      { id: 1, elderName: '王阿姨', status: 'pending', type: '健康咨询', urgency: 'normal', time: '2026-12-10 09:00:00' },
      { id: 2, elderName: '王叔叔', status: 'completed', type: '健康咨询', urgency: 'urgent', time: '2026-12-11 09:00:00' },
      { id: 3, elderName: '赵阿姨', status: 'pending', type: '用药指导', urgency: 'normal', time: '2026-12-20 09:00:00' },
    ]
    data.consultPageSize.value = 1
    data.consultFilter.elderName = '王'
    data.consultFilter.status = 'pending'
    data.consultFilter.dateRange = ['2026-12-10', '2026-12-10']
    expect(data.consultTotal.value).toBe(1)
    expect(data.paginatedConsults.value.map((item) => item.id)).toEqual([1])

    data.consultPage.value = 2
    data.resetConsultFilter()
    expect(data.consultPage.value).toBe(1)
    expect(data.consultTotal.value).toBe(3)
    expect(data.paginatedConsults.value.map((item) => item.id)).toEqual([1])
    scope.stop()
  })
})
