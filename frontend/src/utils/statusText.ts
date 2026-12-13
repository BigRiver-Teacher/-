/**
 * 状态/类型文案统一映射。
 *
 * 后端部分枚举在库里存的是英文编码（如 intervention.status = ONGOING、type = FALL_PREVENTION），
 * 前端如果直接 {{ row.status }} 就会出现截图里的 "ONGOING"。所有端统一走这里，保证界面上不出现英文状态。
 */

export type StatusKind =
  | 'interventionStatus'
  | 'interventionType'
  | 'alertStatus'
  | 'alertType'
  | 'taskStatus'
  | 'taskType'
  | 'applyType'
  | 'applyStatus'
  | 'occupyStatus'
  | 'inspectionResult'
  | 'consultStatus'
  | 'priority'

const DICT: Record<StatusKind, Record<string, string>> = {
  interventionStatus: {
    DRAFT: '草稿',
    PENDING: '待处理',
    APPROVED: '已通过',
    ONGOING: '进行中',
    PAUSED: '已暂停',
    COMPLETED: '已完成',
    TERMINATED: '已终止',
  },
  interventionType: {
    FALL_PREVENTION: '跌倒预防',
    COGNITIVE_TRAINING: '认知训练',
    CHRONIC_DISEASE: '慢病管理',
    REHABILITATION: '康复训练',
    NUTRITION: '营养干预',
    PSYCHOLOGICAL: '心理干预',
  },
  alertStatus: {
    PENDING: '待处理',
    PROCESSING: '处理中',
    RESOLVED: '已解决',
    IGNORED: '已忽略',
  },
  alertType: {
    FALL: '跌倒',
    ABNORMAL_GAIT: '步态异常',
    DEVICE_OFFLINE: '设备离线',
    EMERGENCY: '紧急求助',
    SOS: '紧急呼叫',
  },
  taskStatus: {
    PENDING: '待处理',
    PROCESSING: '进行中',
    COMPLETED: '已完成',
    CANCELLED: '已取消',
  },
  taskType: {
    HEALTH_CHECK: '健康检查',
    DEVICE_REPAIR: '设备维修',
    ENV_INSPECT: '环境巡检',
    REHAB_TRAINING: '康复训练',
    MEDICATION: '用药提醒',
    NUTRITION: '营养餐',
    PSYCHOLOGY: '心理关怀',
    DAILY_VISIT: '日常巡视',
    SCHEDULE: '日程安排',
  },
  applyType: {
    LEAVE: '请假',
    SHIFT: '换班',
    SCHEDULE: '排班变更',
  },
  applyStatus: {
    PENDING: '待审批',
    APPROVED: '已通过',
    REJECTED: '已驳回',
  },
  occupyStatus: {
    OCCUPIED: '已入住',
    VACANT: '空闲',
    REPAIR: '待维修',
  },
  inspectionResult: {
    PASS: '合格',
    FAIL: '不合格',
    NEED_FIX: '需整改',
  },
  consultStatus: {
    PENDING: '待分配',
    ONGOING: '进行中',
    COMPLETED: '已完成',
    CANCELLED: '已取消',
  },
  priority: {
    URGENT: '紧急',
    HIGH: '重要',
    IMPORTANT: '重要',
    MEDIUM: '中等',
    NORMAL: '普通',
    LOW: '低',
  },
}

/** 未知编码兜底显示，避免出现空白；不会把英文原样抛给用户 */
export function statusText(code?: string | null, kind: StatusKind = 'taskStatus'): string {
  if (!code) return '-'
  const key = String(code).trim().toUpperCase()
  return DICT[kind]?.[key] ?? '其他'
}

/** 状态对应的 el-tag 类型 */
export function statusTagType(code?: string | null, kind: StatusKind = 'taskStatus'): string {
  const key = String(code ?? '').trim().toUpperCase()
  const maps: Partial<Record<StatusKind, Record<string, string>>> = {
    interventionStatus: {
      ONGOING: 'primary',
      PENDING: 'warning',
      APPROVED: 'success',
      COMPLETED: 'success',
      PAUSED: 'warning',
      TERMINATED: 'danger',
      DRAFT: 'info',
    },
    alertStatus: {
      PENDING: 'warning',
      PROCESSING: 'primary',
      RESOLVED: 'success',
      IGNORED: 'info',
    },
    taskStatus: {
      PENDING: 'warning',
      PROCESSING: 'primary',
      COMPLETED: 'success',
      CANCELLED: 'info',
    },
    applyStatus: {
      PENDING: 'warning',
      APPROVED: 'success',
      REJECTED: 'danger',
    },
    inspectionResult: {
      PASS: 'success',
      FAIL: 'danger',
      NEED_FIX: 'warning',
    },
    priority: {
      URGENT: 'danger',
      HIGH: 'warning',
      IMPORTANT: 'warning',
      MEDIUM: 'primary',
      NORMAL: 'info',
      LOW: 'info',
    },
  }
  return maps[kind]?.[key] ?? 'info'
}
