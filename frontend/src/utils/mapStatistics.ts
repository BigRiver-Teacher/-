import { statusText } from '@/utils/statusText'

export interface MapPerson {
  id: number
  name: string
  title?: string
}

export interface MapElder {
  id: number
  name: string
  age: number
  gender: string
  address: string
  residenceType: string
  remark: string
  experts: MapPerson[]
  caregivers: MapPerson[]
}

export interface TitleShare {
  name: string
  value: number
  percent: number
  color: string
}

const FALLBACK_COLORS = ['#38e1ff', '#22d3a7', '#8b5cf6', '#f5a524', '#ff5c7c', '#4f8cff']
export const EXPERT_TITLE_COLORS: Record<string, string> = {
  主任医师: '#38e1ff',
  副主任医师: '#22d3a7',
  主治医师: '#8b5cf6',
  康复师: '#f5a524',
  教授: '#4f8cff',
  其他: '#a8c2de',
}

export const CAREGIVER_POSITION_COLORS: Record<string, string> = {
  陪护主管: '#38e1ff',
  护理主管: '#4f8cff',
  高级陪护员: '#22d3a7',
  陪护员: '#8b5cf6',
  康复护理师: '#f5a524',
  心理辅导师: '#ff5c7c',
  其他: '#a8c2de',
}

export function communityKey(address: string): string {
  return (address || '')
    .trim()
    .replace(/\d+\s*(?:号楼|栋|幢).*$/, '')
    .trim()
}

function resolveTitle(raw: string | undefined, kind: 'expertTitle' | 'caregiverPosition') {
  const text = (raw || '').trim()
  if (!text) return '未填写'
  const mapped = statusText(text, kind)
  if (mapped !== '-' && mapped !== '其他') return mapped
  return /[\u4e00-\u9fa5]/.test(text) ? text : '其他'
}

export function buildTitleShares(
  list: MapPerson[],
  kind: 'expertTitle' | 'caregiverPosition',
  colors: Record<string, string>,
): TitleShare[] {
  const titleById = new Map<number, string>()
  list.forEach((person) => {
    if (!titleById.get(person.id)) titleById.set(person.id, person.title || '')
  })
  const groups = new Map<string, number>()
  titleById.forEach((title) => {
    const name = resolveTitle(title, kind)
    groups.set(name, (groups.get(name) || 0) + 1)
  })
  const total = titleById.size || 1
  return [...groups.entries()]
    .map(([name, value]) => ({ name, value, percent: Math.round((value / total) * 100) }))
    .sort((a, b) => b.value - a.value)
    .map((item, index) => ({
      ...item,
      color: colors[item.name] || FALLBACK_COLORS[index % FALLBACK_COLORS.length],
    }))
}

export function donutStyle(shares: TitleShare[]) {
  const total = shares.reduce((sum, share) => sum + share.value, 0)
  if (!total) return { background: 'rgba(86, 148, 220, 0.16)' }
  let accumulated = 0
  const stops = shares.map((share) => {
    const start = (accumulated / total) * 100
    accumulated += share.value
    return (
      share.color + ' ' + start.toFixed(2) + '% ' + ((accumulated / total) * 100).toFixed(2) + '%'
    )
  })
  return { background: 'conic-gradient(' + stops.join(', ') + ')' }
}
