/**
 * 阶段 3 关键接口契约。
 *
 * 这里的契约以服务端 Result 包装和实际控制器路径为准，供单测和
 * `scripts/check-contracts.mjs` 共用。字段只声明会被前端消费的稳定部分，
 * 允许服务端向响应中追加字段，删除或改变必填字段会被校验发现。
 */

export type ContractPrimitive = 'string' | 'number' | 'boolean'

export interface ContractSchema {
  kind: ContractPrimitive | 'object' | 'array'
  required?: boolean
  nullable?: boolean
  fields?: Record<string, ContractSchema>
  item?: ContractSchema
  validate?: (value: unknown) => boolean
}

export interface CriticalEndpointContract {
  name: string
  method: 'GET' | 'POST' | 'PUT'
  path: string
  successStatus: number
  errorStatuses: readonly number[]
  request?: ContractSchema
  response: ContractSchema
}

const string = (required = true): ContractSchema => ({ kind: 'string', required })
const number = (required = true): ContractSchema => ({ kind: 'number', required })
const boolean = (required = true): ContractSchema => ({ kind: 'boolean', required })
const object = (fields: Record<string, ContractSchema>, required = true): ContractSchema => ({
  kind: 'object',
  required,
  fields,
})
const array = (item: ContractSchema, required = true): ContractSchema => ({
  kind: 'array',
  required,
  item,
})

const result = (data: ContractSchema): ContractSchema =>
  object({
    code: number(),
    message: string(),
    data,
    timestamp: string(),
  })

const page = (item: ContractSchema): ContractSchema =>
  object({ total: number(), list: array(item) })

const person = object({ id: number(), name: string(), title: string(false) })
const mapElder = object({
  id: number(),
  name: string(),
  age: number(),
  gender: string(),
  address: string(),
  residenceType: string(false),
  remark: string(false),
  experts: array(person),
  caregivers: array(person),
})

const userInfo = object({
  id: number(),
  username: string(),
  realName: string(),
  role: string(),
})

const conversation = object({
  id: number(),
  type: string(),
  elderId: number(),
  elderName: string(),
  peerName: string(),
  peerRole: string(),
  peerUserId: number(),
  lastMessage: string(false),
  lastMessageTime: string(false),
  unreadCount: number(),
  status: string(),
  createTime: string(),
})

const attachment = object({
  id: number(false),
  fileName: string(),
  fileType: string(),
  filePath: string(),
  fileSize: number(),
})

const message = object({
  id: number(),
  conversationId: number(),
  senderId: number(),
  senderRole: string(),
  senderName: string(),
  content: string(),
  contentType: string(),
  isRead: number(),
  createTime: string(),
  attachments: array(attachment, false),
})

const alert = object({
  id: string(),
  elderlyName: string(),
  elderlyId: number(),
  warningType: string(),
  priority: string(),
  description: string(),
  time: string(),
  location: string(),
  status: string(),
  handler: string(false),
  handleTime: string(false),
  contactPhone: string(false),
  emergencyContact: string(false),
  suggestedAction: string(false),
})

const approval = object({
  id: number(),
  caregiverId: number(),
  caregiverName: string(),
  community: string(),
  applyType: string(),
  startTime: string(),
  endTime: string(),
  reason: string(false),
  status: string(),
  reviewerName: string(false),
  reviewComment: string(false),
  reviewTime: string(false),
  createTime: string(),
})

const preference = object({
  channels: array(object({ code: string(), name: string(), enable: boolean() })),
  levelFilters: array(object({ code: string(), name: string(), channels: array(string()) })),
  receivers: array(object({
    enderName: string(false),
    managerName: string(),
    managerPhone: string(),
    familyName: string(false),
    familyPhone: string(false),
    backupName: string(false),
    backupPhone: string(false),
  })),
  scenes: array(object({
    name: string(),
    enable: boolean(),
    channels: array(string()),
    delayMin: number(),
    silentMode: boolean(),
  })),
  templates: array(object({ scene: string(), content: string() })),
  silentPeriods: array(object({ start: string(), end: string(), name: string() })),
})

const dateTime = (required = true): ContractSchema => ({
  kind: 'string',
  required,
  validate: (value) => /^\d{4}-\d{2}-\d{2}(?:[ T]\d{2}:\d{2}:\d{2})?$/.test(String(value)),
})

export const criticalEndpointContracts = [
  {
    name: 'login', method: 'POST', path: '/auth/login', successStatus: 200,
    errorStatuses: [400, 401, 403, 500],
    request: {
      kind: 'object',
      required: true,
      validate: (value) => {
        if (!value || typeof value !== 'object') return false
        const candidate = value as Record<string, unknown>
        return Boolean(candidate.username || candidate.phone)
      },
      fields: {
      username: { kind: 'string', required: false, nullable: true },
      phone: { kind: 'string', required: false, nullable: true },
      password: string(),
      },
    },
    response: result(object({ token: string(), userInfo })),
  },
  {
    name: 'userProfile', method: 'GET', path: '/user/profile', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(userInfo),
  },
  {
    name: 'mapElders', method: 'GET', path: '/map/elders', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(array(mapElder)),
  },
  {
    name: 'chatConversations', method: 'GET', path: '/chat/conversations', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(array(conversation)),
  },
  {
    name: 'chatMessages', method: 'GET', path: '/chat/conversations/{id}/messages', successStatus: 200,
    errorStatuses: [400, 401, 403, 404, 500], response: result(array(message)),
  },
  {
    name: 'alertList', method: 'GET', path: '/alert/list', successStatus: 200,
    errorStatuses: [400, 401, 403, 500], response: result(page(alert)),
  },
  {
    name: 'communityList', method: 'GET', path: '/community/list', successStatus: 200,
    errorStatuses: [400, 401, 403, 500], response: result(page(object({
      id: number(), code: string(), elderName: string(), alertType: string(), action: string(),
      handler: string(false), handlerId: string(false), result: string(false), reviewStatus: string(),
      time: string(false), fullTime: string(false), description: string(false), attachments: string(false),
      community: string(false), alertCode: string(false), review: string(false), reviewTime: string(false),
      rejectReason: string(false),
    }))),
  },
  {
    name: 'communityReview', method: 'PUT', path: '/community/review/{id}', successStatus: 200,
    errorStatuses: [400, 401, 403, 404, 500],
    request: object({
      reviewStatus: { kind: 'string', validate: (value) => ['PENDING_REVIEW', 'APPROVED', 'REJECTED', 'pending_review', 'approved', 'rejected'].includes(String(value)) },
      review: string(false),
      rejectReason: string(false),
    }),
    response: result(string()),
  },
  {
    name: 'scheduleApply', method: 'POST', path: '/caregiver/schedule/apply', successStatus: 200,
    errorStatuses: [400, 401, 403, 404, 500],
    request: object({ applyType: string(), startTime: dateTime(), endTime: dateTime(), reason: string(false) }),
    response: result(number()),
  },
  {
    name: 'scheduleReview', method: 'PUT', path: '/caregiver/schedule/apply/{id}/review', successStatus: 200,
    errorStatuses: [400, 401, 403, 404, 500],
    request: object({
      status: { kind: 'string', validate: (value) => ['APPROVED', 'REJECTED'].includes(String(value)) },
      comment: string(false),
    }),
    response: result(boolean()),
  },
  {
    name: 'preferenceConfig', method: 'GET', path: '/preference/config', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(preference),
  },
  {
    name: 'preferenceSave', method: 'PUT', path: '/preference/config', successStatus: 200,
    errorStatuses: [400, 401, 403, 500], request: preference, response: result(string()),
  },
  {
    name: 'notificationList', method: 'GET', path: '/notification/list', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(page(object({
      id: number(), title: string(), content: string(), type: string(), time: string(),
      read: boolean(), link: string(false),
    }))),
  },
  {
    name: 'notificationCount', method: 'GET', path: '/notification/count', successStatus: 200,
    errorStatuses: [401, 403, 500], response: result(object({ count: number() })),
  },
] as const satisfies readonly CriticalEndpointContract[]

export type CriticalContractName = (typeof criticalEndpointContracts)[number]['name']
export type CriticalEndpointName = CriticalContractName
export type CriticalEndpointMethod = (typeof criticalEndpointContracts)[number]['method']

export function getCriticalContract(name: CriticalContractName): CriticalEndpointContract {
  const contract = criticalEndpointContracts.find((item) => item.name === name)
  if (!contract) throw new Error(`Unknown critical contract: ${name}`)
  return contract
}
