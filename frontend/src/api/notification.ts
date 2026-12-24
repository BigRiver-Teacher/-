import request from '@/utils/request'
import type { Result, PageVO } from '@/utils/request'

// ===== 类型定义 =====
export interface NotificationVO {
  id: number
  title: string
  content: string
  type: string
  time: string
  read: boolean
  link?: string
}

/** 后端 NotificationController 使用 pageNum/pageSize 查询参数。
 * page/size 保留为兼容旧调用方，发送请求时会归一化为后端字段。 */
export interface NotificationPageQuery {
  pageNum?: number
  pageSize?: number
  page?: number
  size?: number
}

// ===== 通知列表（分页） =====
export function publishNotification(data:{title:string;type:string;target:string;content:string}) {
  return request.post<Result<number>>('/notification/publish',data)
}
export function getNotificationList(params: NotificationPageQuery = {}) {
  const pageNum = params.pageNum ?? params.page ?? 1
  const pageSize = params.pageSize ?? params.size ?? 10
  return request.get<Result<PageVO<NotificationVO>>>('/notification/list', {
    params: { pageNum, pageSize },
  })
}

// ===== 未读通知数量 =====
export function getUnreadCount() {
  return request.get<Result<Record<string, number>>>('/notification/count')
}

// ===== 标记单条已读 =====
export function markNotificationRead(id: number) {
  return request.put<Result<boolean>>(`/notification/${id}/read`)
}

// ===== 全部标记已读 =====
export function markAllNotificationsRead() {
  return request.put<Result<boolean>>('/notification/read-all')
}
