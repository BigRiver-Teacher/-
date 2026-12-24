import request, { type Result, type PageVO } from '@/utils/request'
import { ref, onActivated, onDeactivated, onMounted, onBeforeUnmount } from 'vue'
export type Resident = {
  id: number
  name: string
  community: string
  primaryName?: string
  caregiverId?: number
  ownerId?: number
  caregiverPhone?: string
  address: string
}
export type Candidate = {
  id: number
  name: string
  community: string
  relationId?: number
  assigned: number
}
export type WorkItem = {
  id: string
  type: string
  name: string
  elderId?: number
  node: string
  label: string
  detail: string
  urgent: boolean
  created: string
  due?: string
  tabs: string[]
}
export type Summary = {
  total: number
  urgent: number
  soon: number
  today: number
  done: number
  overdue: number
  serverTime: string
}
export type Items = PageVO<WorkItem>
export const get = async <T>(url: string, params?: object) =>
  (await request.get<Result<T>>(url, { params })).data.data
export const post = async <T = void>(url: string, body?: unknown) =>
  (await request.post<Result<T>>(url, body)).data.data
export const put = async <T = void>(url: string, body?: unknown) =>
  (await request.put<Result<T>>(url, body)).data.data
export const familySelection = ref<number>()
export const residents = () => get<Resident[]>('/care/residents')
export const role = () => localStorage.getItem('role') || ''
export const manager = () => ['admin', 'staff', 'supervisor'].includes(role())
export function requestId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join('')
}
export function changed() {
  window.dispatchEvent(new Event('care-changed'))
}
export function useRefresh(load: () => Promise<void>, pollMs = 15000) {
  let timer: ReturnType<typeof setInterval> | undefined
  let pending = false
  const busy = ref(false),
    failed = ref(false)
  async function refresh() {
    if (busy.value) {
      pending = true
      return
    }
    busy.value = true
    try {
      await load()
      failed.value = false
    } catch {
      failed.value = true
    } finally {
      busy.value = false
      if (pending && timer) {
        pending = false
        void refresh()
      }
    }
  }
  const start = () => {
    if (timer) return
    void refresh()
    timer = setInterval(() => { if (!document.hidden) void refresh() }, pollMs)
    window.addEventListener('focus', refresh)
    window.addEventListener('care-changed', refresh)
  }
  const stop = () => {
    clearInterval(timer)
    timer = undefined
    pending = false
    window.removeEventListener('focus', refresh)
    window.removeEventListener('care-changed', refresh)
  }
  onMounted(start)
  onActivated(start)
  onDeactivated(stop)
  onBeforeUnmount(stop)
  return { refresh, busy, failed }
}
export const stamp = (v?: string) => v?.replace('T', ' ').slice(0, 19) || '—'
export const epoch = (v: string) => Date.parse(v.replace(' ', 'T').slice(0, 19) + '+08:00')
export const day = (ms = Date.now()) => new Date(ms + 28800000).toISOString().slice(0, 10)
export const clock = (seconds: number) =>
  [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
    .map((x) => String(x).padStart(2, '0'))
    .join(':')
export function countdown(row: Pick<WorkItem, 'due' | 'created'>, now: number) {
  if (!row.due) return { label: '到达 ' + stamp(row.created), tone: '' }
  const remaining = epoch(row.due) - now
  const tone =
    remaining <= 0 ? 'late' : remaining * 5 < epoch(row.due) - epoch(row.created) ? 'soon' : ''
  return {
    label:
      (tone === 'late' ? '已超期 ' : tone === 'soon' ? '即将超时 ' : '剩余 ') +
      clock(Math.ceil(Math.abs(remaining) / 1000)),
    tone,
  }
}
