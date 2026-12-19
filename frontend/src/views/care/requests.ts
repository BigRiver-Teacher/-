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
