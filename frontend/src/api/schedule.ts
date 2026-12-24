import request from '@/utils/request'
import type { Result, PageVO } from '@/utils/request'

// ===== 类型定义 =====
export interface ScheduleTaskVO {
  id: number
  businessType?: string
  taskCode: string
  taskType: string
  elderName: string | null
  location: string | null
  priority: string
  taskStatus: string
  triggerReson: string
  relateAlertCode: string | null
  relateDeviceSn: string | null
  handleResult: string | null
  handler: string | null
  completeTime: string | null
  note: string | null
  taskDate: string
  createTime: string
}

export interface ScheduleTaskQueryDTO {
  date?: string
  startDate?: string
  endDate?: string
  taskType?: string
  taskStatus?: string
  elderName?: string
  page?: number
  size?: number
}

export interface ProcessTaskDTO {
  taskStatus: string
  handleResult: string
  handler: string
  note?: string
}

// ===== 按日期查询任务（分页） =====
export function getScheduleTasks(params: ScheduleTaskQueryDTO) {
  return request.get<Result<PageVO<ScheduleTaskVO>>>('/schedule/tasks', { params })
}

export function getScheduleStats(params: ScheduleTaskQueryDTO) {
  return request.get<Result<{ total: number; urgent: number; pending: number; completed: number }>>(
    '/schedule/tasks/stats', { params },
  )
}

// ===== 任务详情 =====
export function getScheduleTaskById(id: number) {
  return request.get<Result<ScheduleTaskVO>>(`/schedule/task/${id}`)
}

// ===== 处理任务 =====
export function processScheduleTask(id: number, data: ProcessTaskDTO) {
  return request.put<Result<void>>(`/schedule/task/${id}/process`, data)
}

export interface ScheduleTaskCreateDTO {
  taskType: string
  elderId?: number | null
  elderName?: string
  location?: string
  priority?: string
  content: string
  /** yyyy-MM-dd HH:mm:ss */
  taskDate: string
  handlerId?: number | null
  handler?: string
  note?: string
}

/** 创建任务：任务下发 / 用药与日程设置 */
export function createScheduleTask(data: ScheduleTaskCreateDTO) {
  return request.post<Result<number>>('/schedule/task', data)
}

/** 区间查询（周视图） */
export function getScheduleTasksRange(params: {
  startDate: string
  endDate: string
  elderId?: number
  handlerId?: number
  page?: number
  size?: number
}) {
  return request.get<Result<PageVO<ScheduleTaskVO>>>('/schedule/tasks', {
    params: { page: 1, size: 200, ...params },
  })
}
