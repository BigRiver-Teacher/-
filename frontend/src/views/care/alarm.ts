export interface DispatchPosition {
  status: 'LIVE' | 'OFF' | 'LOCATING' | 'EXPIRED' | 'ENDED'
  longitude?: number
  latitude?: number
  accuracyM?: number
  updatedAt?: string
  expiresAt?: string
  coordinateSystem?: 'WGS84'
}
export interface NavigationDestination {
  address: string
  longitude?: number | null
  latitude?: number | null
}
export interface Alarm {
  voiceReports?: { transcript: string; created_at: string }[]
  id: string
  name?: string
  label: string
  elderId?: number
  created?: string
  elder_name?: string
  elder_id?: number
  workflow_node?: string
  business_source?: string
  alert_type?: string
  description?: string
  location?: string
  contact_phone?: string
  contacts?: Array<{ name: string; relationship: string; phone: string }>
  response_due?: string
  ownerName?: string
  ownerPhone?: string
  dispatch_version?: number
  eta?: string
  eta_updated_at?: string
  dispatchLocation?: DispatchPosition
  destination?: NavigationDestination
  canShareLocation?: boolean
  responded_at?: string
  departed_at?: string
  arrived_at?: string
  handler?: string
  canDispatch?: boolean
  verified_as?: string
  serverTime?: string
  demo?: boolean
  progress?: Array<{ public_text: string; create_time: string }>
  candidates?: Array<{ user_id: number; name: string }>
  case?: { id: number; state: string; advice_status: string; material_status: string; plan_version: number }
  follow_due?: string
  escalated_at?: string
  canAct: boolean
  canReview: boolean
  visit_id?: number
  detection_task_id?: string
  event_id?: number
  confidence?: number
  start_frame?: number
  end_frame?: number
  model_version?: string
  timeline?: Array<{ actor_name: string; action: string; note: string; create_time: string }>
}
export const alarmNodes: Record<string, string> = {
  WAIT: '待接单',
  VERIFY: '核实中',
  HANDLE: '处置中',
  REVIEW: '待复核',
  FOLLOW: '待回访',
  CLOSED: '已归档',
}
export const labels: Record<string, string> = {
  CREATE: '生成业务告警',
  NOTIFY: '通知主责护工',
  ESCALATE: '升级介入',
  CONTACT: '紧急联络',
  ARRIVE: '登记到场',
  ASSIST: '协助处置',
  ACCEPT: '确认接单',
  FALSE_ALARM: '核实为误报',
  FALL: '确认跌倒',
  EMERGENCY: '确认其他紧急事件',
  UNREACHABLE: '无法联系',
  RESOLVE: '提交处置结果',
  APPROVE: '复核通过',
  RETURN: '退回核实',
  FOLLOW: '回访归档',
  OVERDUE: '回访超时',
  LINK: '关联服务',
  DEPART: '记录出发',
  ETA: '更新预计到达',
  HANDOVER: '记录交接',
  TRANSFER: '改派',
  DECLINE: '请求改派',
  TAKEOVER: '主管介入',
  RETRY: '再次回访',
}
export const sources: Record<string, string> = {
  MANUAL: '人工上报',
  AI: '视频跌倒',
  CAMERA: '设备监测',
  SAMPLE: '样例分析',
  SOS: '家属求助',
  RESIDENT_SOS: '老人本人求助',
  RESIDENT_VOICE: '小夕语音求助',
  VISIT: '服务上报',
}
export function available(node?: string, canReview = false) {
  switch (node) {
    case 'WAIT':
      return ['ACCEPT']
    case 'VERIFY':
      return ['FALL', 'EMERGENCY', 'FALSE_ALARM', 'UNREACHABLE']
    case 'HANDLE':
      return ['RESOLVE']
    case 'REVIEW':
      return canReview ? ['APPROVE', 'RETURN'] : []
    case 'FOLLOW':
      return ['FOLLOW']
    default:
      return []
  }
}
