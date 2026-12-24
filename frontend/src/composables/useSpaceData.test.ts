import { effectScope } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { getSpaceList } from '@/api/space'
import { buildSpaceQuery, calculateSpaceStats, mapSpace, useSpaceData } from './useSpaceData'

vi.mock('@/api/space', () => ({ getSpaceList: vi.fn() }))
const mockGetSpaceList = vi.mocked(getSpaceList)

afterEach(() => {
  vi.useRealTimers()
  vi.resetAllMocks()
})

describe('useSpaceData', () => {
  it('builds query parameters and maps serialized fields', () => {
    expect(buildSpaceQuery({ building: 'A栋', floor: '3层', occupancyStatus: 'occupied', safetyRating: 'A', elderName: '张' })).toEqual({
      page: 1, size: 1000, building: 'A栋', floor: '3层', occupancyStatus: 'occupied', safetyRating: 'A', elderName: '张',
    })
    expect(mapSpace({ facilities: '["扶手"]', risks: 'invalid', moveInDate: '2026-12-01T09:00:00' })).toMatchObject({
      facilities: ['扶手'], risks: [], moveInDate: '2026-12-01 09:00:00',
    })
  })

  it('calculates occupancy and safety statistics', () => {
    expect(calculateSpaceStats([
      { occupancyStatus: 'occupied', safetyRating: 'A' },
      { occupancyStatus: 'vacant', safetyRating: 'B' },
      { occupancyStatus: 'vacant', safetyRating: 'C' },
    ])).toEqual({ total: 3, occupied: 1, vacant: 2, safeRooms: 2 })
  })

  it('keeps current data on failed loads and debounces filter changes', async () => {
    vi.useFakeTimers()
    mockGetSpaceList.mockResolvedValueOnce({ data: { data: { list: [{ id: 1, building: 'A栋' }] } } } as any)
    const scope = effectScope()
    const data = scope.run(() => useSpaceData())!
    await data.loadData()
    expect(data.spaceList.value).toHaveLength(1)
    mockGetSpaceList.mockRejectedValueOnce(new Error('offline'))
    data.filterForm.building = 'B栋'
    data.filterForm.floor = '2层'
    await vi.advanceTimersByTimeAsync(299)
    expect(mockGetSpaceList).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(1)
    await Promise.resolve()
    expect(mockGetSpaceList).toHaveBeenCalledTimes(2)
    expect(data.spaceList.value).toHaveLength(1)
    scope.stop()
  })
})
