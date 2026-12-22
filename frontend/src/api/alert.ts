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
  archivedAt?: string
  archivedBy?: string
  archiveReason?: string
  workflowNode?: string
  businessSource?: string
  priority: string
  description: string
  time: string
  location: string
  status: string
  handler: string
  read?: boolean
  handleNote?: string
  handleTime: string
  contactPhone: string
  emergencyContact: string
  suggestedAction: string
}

export interface AlertQueryDTO {
  archived?: boolean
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

// 管理端本地按级别排序和筛选，分批读取，避免仅使用默认第一页或截断到固定条数。
export async function fetchAlertPages(params: AlertQueryDTO = {}) {
  const rows = new Map<string, AlertVO>()
  for (let page = 1; ; page++) {
    const { data } = await getAlertList({ ...params, page, size: 300 })
    const prior = rows.size
    for (const item of data.data.list)
      rows.set(item.id, { ...item, warningType: canonicalAlertType(item.warningType) })
    if (rows.size === prior || rows.size >= data.data.total) return [...rows.values()]
  }
}

// ===== 处理告警 =====
export function processAlert(id: string | number, data: { handler?: string; handleNote: string }) {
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

export function batchReadAlerts(ids: string[]) {
  return request.put<Result<void>>('/alert/batch-read', { ids })
}

// ===== 批量处理 =====
export function batchProcessAlerts(ids: Array<string | number>, handle?: string) {
  return request.put<Result<string>>('/alert/batch-process', {
    ids,
    handle,
    handleNote: '批量处理',
  })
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

export const archiveAlert = (id: string, reason: string) =>
  request.put<Result<void>>('/alert/archive/' + id, { reason })

export const alertTypes = [
  'FALL',
  'EMERGENCY',
  'ABNORMAL_GAIT',
  'DEVICE_OFFLINE',
  'HEART_RATE_ABNORMAL',
  'BP_ABNORMAL',
  'POOR_SLEEP',
]
export function canonicalAlertType(value: string) {
  const code = value?.trim().toUpperCase()
  const aliases: Record<string, string> = {
    FALL_DETECT: 'FALL',
    FALL_DELECT: 'FALL',
    HEART_RATE: 'HEART_RATE_ABNORMAL',
    BLOOD_PRESSURE: 'BP_ABNORMAL',
    ACTIVITY_ANORMAL: 'ABNORMAL_GAIT',
    SOS: 'EMERGENCY',
    SOS_CALL: 'EMERGENCY',
    SOS_CLALL: 'EMERGENCY',
  }
  return aliases[code] || code
}
