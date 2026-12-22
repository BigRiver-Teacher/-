import request from '@/utils/request'
import type { Result, PageVO } from '@/utils/request'

// ===== 类型定义 =====
export interface InterventionVO {
  id: number
  actualStartTime?: string
  pausedAt?: string
  pausedDays?: number
  completedAt?: string
  completedBy?: number
  summary?: string
  terminatedAt?: string
  terminatedBy?: number
  terminationReason?: string
  reviews?: {
    status: string
    reviewNote: string
    reviewerId: number
    reviewerName: string
    reviewedAt: string
  }[]
  code: string
  name: string
  type: string
  priority: string
  status: string
  leader: string
  targetGroup: string
  totalWeeks: number
  currentWeek: number
  frequency: string
  startDate: string | null
  endDate: string | null
  associatedElders: string[] | string
  goals: string[] | string
  measures: string[] | string
  notes: string
  rating: number
  avgExecRating: number
  progress: number
  executedCount: number
  totalCount: number
  abnormalCount: number
  records?: InterventionRecordVO[]
  createTime: string
}

// ===== 执行记录（InterventionRecord） =====
export interface InterventionRecordVO {
  id: number
  interventionId: number
  executeDate: string
  elderId?: number
  elderName: string
  executor: string
  status: string
  rating: number
  remark?: string
  note?: string
  attachments?: string[]
  createTime: string
}

export interface ReviewDTO {
  status: 'approved' | 'rejected'
  reviewNote: string
}

export interface ExecRecordSaveDTO {
  interventionId: number
  elderId: number
  executeDate: string
  attachments?: string[]
  executor: string
  status: string
  rating: number
  note?: string
}

// ===== 干预方案列表（分页） =====
export interface InterventionCreateDTO {
  submitForReview?: boolean
  name: string
  type: string
  priority: string
  leader: string
  totalWeeks: number
  frequency: string
  startDate: string
  endDate: string
  associatedElders: number[]
  goals: string[]
  measures: string[]
  notes?: string
  targetGroup?: string
}

export function getInterventionList(params: {
  page?: number
  size?: number
  /** 方案名称/编号模糊搜索，后端字段名是 keyword */
  keyword?: string
  type?: string
  status?: string
  priority?: string
}) {
  return request.get<Result<PageVO<InterventionVO>>>('/intervention/list', { params })
}

// ===== 干预方案详情 =====
export function getInterventionById(id: number) {
  return request.get<Result<InterventionVO>>(`/intervention/${id}`)
}

// ===== 干预方案执行记录 =====
export function getInterventionRecords(id: number, params: { page?: number; size?: number } = {}) {
  return request.get<Result<PageVO<InterventionRecordVO>>>(`/intervention/records/${id}`, {
    params,
  })
}

// ===== 更新干预方案 =====
// ===== 新增方案 =====
export function createIntervention(data: InterventionCreateDTO) {
  return request.post<Result<InterventionVO>>('/intervention', data)
}

// ===== 更新方案 =====
export function updateIntervention(
  id: number,
  data: Omit<InterventionCreateDTO, 'submitForReview'>,
) {
  return request.put<Result<InterventionVO>>(`/intervention/${id}`, data)
}

// ===== 删除干预方案 =====
export function deleteIntervention(id: number) {
  return request.delete<Result<void>>(`/intervention/${id}`)
}

// ===== 审核干预方案 =====
export function reviewIntervention(id: number, data: ReviewDTO) {
  return request.put<Result<void>>(`/intervention/review/${id}`, data)
}

export function transitionIntervention(
  id: number,
  action: 'submit' | 'start' | 'pause' | 'resume',
) {
  return request.put<Result<void>>(`/intervention/${action}/${id}`)
}

export function terminateIntervention(id: number, reason: string) {
  return request.put<Result<void>>(`/intervention/terminate/${id}`, { reason })
}

export function completeIntervention(id: number, summary: string, rating: number) {
  return request.put<Result<void>>(`/intervention/complete/${id}`, { summary, rating })
}

export function saveInterventionRecord(data: ExecRecordSaveDTO, files: File[], id?: number) {
  const form = new FormData()
  form.append('record', new Blob([JSON.stringify(data)], { type: 'application/json' }))
  files.forEach((file) => form.append('files', file))
  return id
    ? request.put<Result<string>>('/intervention/record/' + id, form)
    : request.post<Result<string>>('/intervention/record', form)
}

export function downloadRecordAttachment(id: number, key: string) {
  return request.get<Blob>(`/intervention/record/${id}/attachments/${key}`, {
    responseType: 'blob',
  })
}
