// IDs issued by the alert system may exceed Number.MAX_SAFE_INTEGER.
export interface PrimaryChoice {
  caregiverId: number
  confirmBinding: boolean
  confirmCommunity: boolean
}
export interface WorkflowCommand {
  action: string
  note: string
  severity?: string
  expectedNode?: string
  visitId?: number
  expectedVersion?: number
  requestId?: string
  ownerUserId?: number
  etaMinutes?: number
  depart?: boolean
  retryAt?: string | null
}
export interface TravelSession {
  sessionId: string
  dispatchVersion: number
}
export interface TravelFix {
  sessionId: string
  dispatchVersion: number
  longitude: number
  latitude: number
  accuracyM: number
  measuredMs: number
}
export interface RiskNote {
  assessmentId: number
  opinion: string
  measures?: string
  nextDate?: string | null
  data?: Record<string, string>
}
export interface VisitPlan {
  elderId: number
  starts: string
  ends: string
  address: string
  items: string[]
  precautions?: string
  alertId?: string | null
  caregiverId?: number | null
  tasks?: string[] | null
  requestId?: string | null
}
export interface VisitBatch {
  plans?: VisitPlan[]
  requestId?: string
}
export interface VisitChange {
  caregiverId: number
  expectedVersion: number
  reason: string
  remaining: boolean
  requestId?: string
}
export interface HouseworkTask {
  result: string
  note?: string
  requestId?: string
}
export interface PhotoTicket {
  visitId: number
  taskId: number
  phase: string
  requestId: string
}
export interface CareReceipt {
  id: number
  version: number
  clientId: string
  opened: boolean
}
export interface CareCaseCommand {
  action: string
  note: string
  expertUser?: number
  due?: string
  adviceId?: number
  taskId?: number
  taskKind?: string
  title?: string
  assignee?: number
  taskDue?: string
  version?: number
  requestId?: string
}
export interface CaseUpload {
  institution: string
  visited: string
  kind: string
  file: File
}
export interface VisitClock {
  kind: 'IN' | 'OUT'
  reason?: string
}
export interface VisitItem {
  item: string
  status: string
  note?: string
}
export interface Observation {
  mental: string
  food: string
  sleep: string
  mobility: string
  mood: string
  medication: string
  discomfort: string
  severity: string
  note?: string
}
export interface VisitNote {
  note: string
}
export interface Feedback {
  rating?: number
  feedback?: string
}
export interface ConsentChange {
  elderId: number
  familyUserId?: number
  item: string
  granted: boolean
  evidence: string
}
export interface ResidentHelpRequest {
  requestId: string
  elderId?: number
}
export interface ResidentVoiceRequest {
  requestId: string
  text: string
}
