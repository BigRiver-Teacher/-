import request from '@/utils/request'
import type { Result, PageVO } from '@/utils/request'

// ===== 类型定义 =====
export interface CommunityVO {
  id: string | number
  code: string
  elderName: string
  alertType: string
  action: string
  handler: string
  handlerId: string
  result: string
  reviewStatus: string
  time: string
  fullTime: string
  description: string
  /** 后端实体以 JSON 字符串存储，兼容已转换为数组的响应 */
  attachments: string | string[]
  community: string
  alertCode: string
  review: string
  reviewTime: string
  rejectReason: string
  createTime: string
}

export interface CommunityDTO {
  id?: string | number
  elderName: string
  alertType: string
  action: string
  handler?: string
  handlerId?: string
  result?: string
  description: string
  attachments?: string[]
  community: string
  alertCode?: string
}

export interface CommunityQueryDTO {
  page?: number
  size?: number
  elderName?: string
  handler?: string
  result?: string
  reviewStatus?: string
  alertType?: string
  startDate?: string
  endDate?: string
}

// ===== 社区处理台账列表（分页） =====
export function getCommunityList(params?: CommunityQueryDTO) {
  return request.get<Result<PageVO<CommunityVO>>>('/community/list', { params })
}

// ===== 新增台账 =====
export function addCommunity(data: CommunityDTO) {
  return request.post<Result<string>>('/community', data)
}

// ===== 编辑台账 =====
export function updateCommunity(id: string | number, data: Partial<CommunityDTO>) {
  return request.put<Result<string>>(`/community/${id}`, data)
}

// ===== 删除台账 =====
export function deleteCommunity(id: string | number) {
  return request.delete<Result<string>>(`/community/${id}`)
}

// ===== 审核台账 =====
export function reviewCommunity(
  id: string | number,
  data: { reviewStatus: string; review: string; rejectReason: string },
) {
  return request.put<Result<string>>(`/community/review/${id}`, data)
}


export function saveCommunityFiles(id: string | number | undefined, record: CommunityDTO, files: File[]) {
  const body = new FormData()
  body.append('record', new Blob([JSON.stringify(record)], { type: 'application/json' }))
  for (const file of files) body.append('files', file)
  return id ? request.put('/community/' + id, body) : request.post('/community', body)
}

export async function fetchCommunityFile(id: string | number, key: string) {
  const {data} = await request.get<Blob>('/community/' + id + '/attachments/' + key, { responseType: 'blob' })
  if (data.type.includes('json')) throw new Error(JSON.parse(await data.text()).message || '读取附件失败')
  return data
}
