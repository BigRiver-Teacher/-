import request from '@/utils/request'
import type { Result, PageVO } from '@/utils/request'

// ===== 类型定义 =====
export interface DetectionLink {
  detectionTaskId?: string
  eventId?: number
  confidence?: number
  modelVersion?: string
  videoId?: string
  startFrame?: number
  endFrame?: number
}

export interface AlertVO extends DetectionLink {
  /** 后端按字符串返回，兼容历史雪花 ID（19 位，超过 JS 安全整数） */
  id: string
  elderlyName: string
  elderlyId: number
  warningType: string
  workflowNode?: string
  businessSource?: string
  priority: string
  description: string
  time: string
  location: string
  status: string
  handler: string
  handleTime: string
  contactPhone: string
  emergencyContact: string
  suggestedAction: string
}

export interface AlertQueryDTO {
  page?: number
  size?: number
  /** 后端 AlertQueryDTO 字段 */
  alertType?: string
  level?: string
  status?: string
  elderName?: string
  startDate?: string
  endDate?: string
}

// ===== 告警列表（分页） =====
export function getAlertList(params: AlertQueryDTO) {
  return request.get<Result<PageVO<AlertVO>>>('/alert/list', { params })
}

// ===== 处理告警 =====
export function processAlert(id: string | number, data: { handler: string; handleNote: string }) {
  return request.put<Result<string>>(`/alert/process/${id}`, data)
}

// ===== 忽略告警 =====
export function ignoreAlert(id: string | number) {
  return request.put<Result<string>>(`/alert/ignore/${id}`)
}

// ===== 标记已读 =====
export function markAlertRead(id: string | number) {
  return request.put<Result<string>>(`/alert/read/${id}`)
}

// ===== 批量处理 =====
export function batchProcessAlerts(ids: Array<string | number>) {
  return request.put<Result<string>>('/alert/batch-process', { ids })
}

// ===== 批量忽略 =====
export function batchIgnoreAlerts(ids: Array<string | number>) {
  return request.put<Result<string>>('/alert/batch-ignore', { ids })
}

// ===== 创建告警（供视频检测等能力写入） =====
export interface AlertCreatePayload extends DetectionLink {
  elderName: string
  elderId?: number
  /** 默认 FALL */
  alertType?: string
  /** urgent / important / normal */
  level?: string
  description?: string
  /** yyyy-MM-ddTHH:mm:ss */
  alertTime?: string
  location?: string
  contactPhone?: string
  emergencyContact?: string
  suggestedAction?: string
}

export function createAlert(data: AlertCreatePayload) {
  return request.post<Result<number | string>>('/alert/create', data)
}
