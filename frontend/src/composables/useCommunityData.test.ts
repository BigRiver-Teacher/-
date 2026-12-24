import { describe, expect, it, beforeEach, vi } from 'vitest'
import { mapCommunityRecord, useCommunityData } from './useCommunityData'

const { getCommunityList, reviewCommunity } = vi.hoisted(() => ({
  getCommunityList: vi.fn(),
  reviewCommunity: vi.fn(),
}))

vi.mock('@/api/community', () => ({ getCommunityList, reviewCommunity }))

const backendRecord = {
  id: 7,
  code: 'CL-007',
  elderName: '李建国',
  alertType: 'FALL',
  action: '上门查看',
  handler: '王工',
  handlerId: 'u-3',
  result: '已解决',
  reviewStatus: 'PENDING_REVIEW',
  time: '2026-12-19T09:04:00',
  fullTime: '2026-12-19T09:04:00',
  description: '已完成现场确认',
  attachments: ['photo.pdf'],
  community: '朝阳社区',
  alertCode: 'AL-7',
  review: '',
  reviewTime: '',
  rejectReason: '',
}

const secondRecord = {
  ...backendRecord,
  id: 8,
  code: 'CL-008',
  elderName: '陈素芬',
  reviewStatus: 'APPROVED',
  fullTime: '2026-12-18 08:30:00',
  time: '08:30',
}

describe('useCommunityData', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    getCommunityList.mockResolvedValue({ data: { data: { list: [backendRecord, secondRecord] } } })
    reviewCommunity.mockResolvedValue({})
  })

  it('maps backend fields and normalizes the pending review status', () => {
    expect(mapCommunityRecord(backendRecord)).toMatchObject({
      id: 7,
      code: 'CL-007',
      reviewStatus: 'pending_review',
      time: '09:04',
      fullTime: '2026-12-19 09:04:00',
      attachments: ['photo.pdf'],
    })
  })

  it('parses the JSON string used by the backend for legacy attachments', () => {
    expect(mapCommunityRecord({ ...backendRecord, attachments: '["photo-a.jpg","photo-b.jpg"]' }).attachments)
      .toEqual(['photo-a.jpg', 'photo-b.jpg'])
    expect(mapCommunityRecord({ ...backendRecord, attachments: 'invalid-json' }).attachments).toEqual([])
  })

  it('loads with filters, maps the list, and updates the stats', async () => {
    const data = useCommunityData()
    await data.loadCommunity({
      elderName: '李',
      handler: '王',
      result: '解决',
      reviewStatus: 'pending_review',
      dateRange: ['2026-12-01', '2026-12-31'],
    })

    expect(getCommunityList).toHaveBeenCalledWith({
      page: 1,
      size: 1000,
      elderName: '李',
      handler: '王',
      result: '解决',
      reviewStatus: 'pending_review',
      startDate: '2026-12-01',
      endDate: '2026-12-31',
    })
    expect(data.communityList.value.map(({ reviewStatus }) => reviewStatus)).toEqual([
      'pending_review',
      'approved',
    ])
    expect(data.stats).toMatchObject({ total: 2, pendingReview: 1, completed: 1 })
    expect(data.loading.value).toBe(false)
    expect(data.error.value).toBeNull()
  })

  it('filters and groups records and updates local review state and stats', async () => {
    const data = useCommunityData()
    await data.loadCommunity()

    data.filterForm.elderName = '李'
    expect(data.filteredList.value.map(({ id }) => id)).toEqual([7])
    expect(data.total.value).toBe(1)
    expect(data.groupedList.value).toMatchObject([{ date: '2026-12-19', items: [{ id: 7 }] }])

    const row = data.communityList.value[0]
    data.applyReviewResult(row, 'rejected', '需要补充材料', '2026-12-19 10:00:00')

    expect(row).toMatchObject({
      reviewStatus: 'rejected',
      reviewer: '需要补充材料',
      reviewTime: '2026-12-19 10:00:00',
      rejectReason: '需要补充材料',
    })
    expect(data.stats).toMatchObject({ total: 1, pendingReview: 0, completed: 1 })
    data.filterForm.elderName = ''
    await Promise.resolve()
    expect(data.stats).toMatchObject({ total: 2, pendingReview: 0, completed: 2 })
  })

  it('preserves the existing list and exposes load errors', async () => {
    const data = useCommunityData()
    await data.loadCommunity()
    const original = data.communityList.value
    const error = new Error('load failed')
    getCommunityList.mockRejectedValueOnce(error)

    await data.loadCommunity()

    expect(data.communityList.value).toBe(original)
    expect(data.loading.value).toBe(false)
    expect(data.error.value).toBe(error)
  })

  it('applies the review locally only after the API succeeds', async () => {
    const data = useCommunityData()
    await data.loadCommunity()
    const row = data.communityList.value[0]

    reviewCommunity.mockRejectedValueOnce(new Error('review failed'))
    await expect(
      data.reviewRecord(row, {
        reviewStatus: 'approved',
        review: '审核通过',
        rejectReason: '',
      }),
    ).rejects.toThrow('review failed')
    expect(row.reviewStatus).toBe('pending_review')
    expect(data.error.value).toEqual(expect.objectContaining({ message: 'review failed' }))

    await data.reviewRecord(row, {
      reviewStatus: 'approved',
      review: '审核通过',
      rejectReason: '',
    })
    expect(reviewCommunity).toHaveBeenCalledWith(7, {
      reviewStatus: 'approved',
      review: '审核通过',
      rejectReason: '',
    })
    expect(row).toMatchObject({ reviewStatus: 'approved', reviewer: '审核通过' })
    expect(data.error.value).toBeNull()
  })
})
