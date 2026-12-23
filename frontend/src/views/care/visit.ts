export const items: Record<string, string> = {
  MEAL: '餐食照护',
  CLEAN: '环境清洁',
  DAILY: '起居照护',
  MEDICATION: '用药提醒',
  HEALTH: '健康观察',
  SAFETY: '安全观察',
}
export const results: Record<string, string> = {
  DONE: '已完成',
  PARTIAL: '部分完成',
  MISSED: '未完成',
  REFUSED: '老人拒绝',
}
export const states: Record<string, string> = {
  PLANNED: '待签到',
  CHECKED_IN: '已签到',
  SERVING: '服务中',
  CHECKED_OUT: '待提交日志',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  TERMINATED: '已终止',
}
export const severity: Record<string, string> = {
  NORMAL: '正常',
  GENERAL: '一般异常',
  IMPORTANT: '重要异常',
  URGENT: '紧急异常',
}
export const issues: Record<string, string> = {
  LATE: '超时未签到',
  SHORT: '时长不足',
  HEALTH: '重要或紧急观察',
  OWNER: '主责已变更',
  TERMINATED: '异常终止',
  CONFLICT: '应急时间冲突',
}
export const fields: Record<string, string[]> = {
  mental: ['精神状态', '良好', '一般', '较差', '未观察'],
  food: ['进食情况', '正常', '较少', '未进食', '未观察'],
  sleep: ['睡眠情况', '正常', '一般', '较差', '未知'],
  mobility: ['活动能力', '独立活动', '需要搀扶', '卧床', '未观察'],
  mood: ['情绪状态', '平稳', '低落', '焦虑', '未观察'],
  medication: ['用药情况', '已提醒', '未提醒', '无需提醒', '未知'],
  discomfort: ['身体不适', '无', '有', '未观察'],
}
export type Item = {
  item: string
  status: string
  note: string
  recorded_at: string
  photos?: { id: number }[]
  canCapture?: boolean
  tasks?: Housework[]
}
export type Housework = {
  id: number
  name: string
  started_at?: string
  result?: string
  note?: string
  finished_at?: string
  photos?: { photoId: string; phase: 'BEFORE' | 'AFTER'; captured_at: string }[]
}
export type Visit = {
  assignment_version:number
  batch_id?:string
  caregiver_id:number
  candidates?:{caregiver_id:number;name:string}[]
  id: number
  elder_id: number
  name: string
  caregiver: string
  caregiverPhone?: string
  address: string
  precautions: string
  starts: string
  ends: string
  status: string
  pending: number
  checkin_at: string
  checkout_at: string
  submitted_at: string
  duration_seconds: number
  late_due: string
  cancelled_reason: string
  alert_id?: string
  canExecute: boolean
  serverTime: string
  items: Item[]
  observation: Record<string, string>
  feedback?: { rating: number; confirmed_at: string; feedback: string }
  feedbacks?: { rating: number; feedback: string }[]
  exceptions?: {
    id: number
    reason: string
    kind: string
    conclusion: string
    reviewed_at: string
    create_time: string
  }[]
  risk?: { grade: string; score: number }
}
export const openVisit = (status: string) => ['CHECKED_IN', 'SERVING'].includes(status)
export const canPhotograph = (status: string, item: Item) =>
  openVisit(status) && item.canCapture === true
export const validItem = (item: Item) =>
  !!results[item.status] && (item.status === 'DONE' || !!item.note?.trim())
export const validObservation = (o: Record<string, string>) =>
  Object.entries(fields).every(([k, v]) => v.slice(1).includes(o[k])) &&
  !!severity[o.severity] &&
  (o.severity === 'NORMAL' || !!o.note?.trim())
