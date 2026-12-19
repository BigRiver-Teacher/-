import { describe, expect, it } from 'vitest'
import { assertContractRequest, assertContractResponse, assertContractStatus, collectContractIssues } from './validateContract'
import { getCriticalContract } from './criticalContracts'

const result = <T>(data: T) => ({ code: 200, message: '操作成功', data, timestamp: '2026-12-19 00:00:00' })

describe('critical API contracts', () => {
  it('keeps the endpoint inventory explicit', () => {
    expect(getCriticalContract('login')).toMatchObject({ method: 'POST', path: '/auth/login' })
    expect(getCriticalContract('mapElders')).toMatchObject({ method: 'GET', path: '/map/elders' })
    expect(getCriticalContract('preferenceSave')).toMatchObject({ method: 'PUT', path: '/preference/config' })
  })

  it('accepts representative success and request samples for every critical endpoint', () => {
    const userInfo = { id: 1, username: 'admin', realName: '管理员', role: 'admin' }
    assertContractRequest('login', { phone: '13800000000', password: '====' })
    assertContractResponse('login', result({ token: 'jwt', userInfo }))
    assertContractResponse('userProfile', result(userInfo))
    assertContractResponse('mapElders', result([{
      id: 1, name: '张三', age: 80, gender: 'MALE', address: '南昌市东湖区',
      residenceType: 'COMMUNITY', remark: '', experts: [], caregivers: [],
    }]))
    assertContractResponse('chatConversations', result([{
      id: 1, type: 'CONSULT', elderId: 2, elderName: '李四', peerName: '王医生',
      peerRole: 'expert', peerUserId: 3, lastMessage: '您好', lastMessageTime: '2026-12-19 10:00:00',
      unreadCount: 0, status: 'OPEN', createTime: '2026-12-18 10:00:00',
    }]))
    assertContractResponse('chatMessages', result([]))
    assertContractResponse('alertList', result({ total: 0, list: [] }))
    assertContractResponse('communityList', result({ total: 0, list: [] }))
    assertContractRequest('communityReview', { reviewStatus: 'approved', review: '已核验', rejectReason: '' })
    assertContractResponse('communityReview', result('审核成功'))
    assertContractRequest('scheduleApply', { applyType: 'LEAVE', startTime: '2026-12-20 09:00:00', endTime: '2026-12-20 18:00:00' })
    assertContractResponse('scheduleApply', result(10))
    assertContractRequest('scheduleReview', { status: 'APPROVED' })
    assertContractResponse('scheduleReview', result(true))
    const preference = { channels: [], levelFilters: [], receivers: [], scenes: [], templates: [], silentPeriods: [] }
    assertContractResponse('preferenceConfig', result(preference))
    assertContractRequest('preferenceSave', preference)
    assertContractResponse('preferenceSave', result('配置保存成功'))
    assertContractResponse('notificationList', result({ total: 0, list: [] }))
    assertContractResponse('notificationCount', result({ count: 0 }))
  })

  it('fails when a required field is deleted or its type changes', () => {
    const valid = result({ id: 1, username: 'admin', realName: '管理员', role: 'admin' })
    const missingRole = result({ id: 1, username: 'admin', realName: '管理员' })
    expect(collectContractIssues(getCriticalContract('userProfile').response, missingRole).some((issue) => issue.path === '$.data.role')).toBe(true)
    const changedId = result({ ...valid.data, id: '1' })
    expect(() => assertContractResponse('userProfile', changedId)).toThrow(/data.id/)
  })

  it('rejects undocumented status codes while keeping known errors', () => {
    assertContractStatus('login', 200)
    assertContractStatus('login', 401)
    expect(() => assertContractStatus('login', 418)).toThrow(/undocumented HTTP status/)
  })
})
