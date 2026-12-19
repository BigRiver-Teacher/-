export const grades: Record<string, string> = {
  EXTREME: '极高风险',
  HIGH: '高风险',
  MEDIUM: '中风险',
  LOW: '低风险',
  PENDING: '待评估',
}
export const colors: Record<string, string> = {
  EXTREME: '#c83247',
  HIGH: '#c25414',
  MEDIUM: '#976500',
  LOW: '#06796e',
  PENDING: '#62748c',
}
export const trends: Record<string, string> = {
  UP: '上升',
  DOWN: '下降',
  FLAT: '持平',
  NEW: '暂无对比',
}
export const kinds: Record<string, string> = {
  VERIFY: '核验资料',
  ADVICE: '专家建议',
  REVIEW: '风险复核',
}
export const options: Record<string, Record<string, string>> = {
  fall: { NONE: '明确无跌倒', ONCE: '一次非重度跌倒', MULTIPLE: '多次跌倒', SEVERE: '重度跌倒' },
  gait: { NORMAL: '正常', BORDERLINE: '临界', ABNORMAL: '异常', HIGH_RISK: '高风险' },
  health: { NORMAL: '正常', GENERAL: '一般异常', IMPORTANT: '重要异常', URGENT: '紧急异常' },
  home: { PASS: '合格', NEED_FIX: '需整改', FAIL: '不合格' },
  care: { ALONE: '独居', SHARED: '非独居' },
}
export interface Rules {
  version: string
  weights: number[]
  shortDays: number
  longDays: number
}
export interface Factor {
  key: string
  title: string
  points: number | null
  max: number
  reason: string
  source: string
  ref: string
  at: string
}
export interface Snapshot {
  id: number
  create_time: string
  grade: string
  score: number | null
  basis: Factor[]
  version: string
}
export interface ResidentRisk {
  id: number
  name: string
  primaryName?: string
  grade: string
  score: number | null
  basis: Factor[]
  delta: number | null
  trend: string
  reviewId?: number
  assessed: string
}
export interface RiskList {
  list: ResidentRisk[]
  total: number
  counts: Record<string, number>
  reviews: number
  rising: number
  series: Record<string, number>
  rules: Rules
}
export interface Review {
  id: number
  kind: string
  opinion: string
  measures: string
  reviewer: string
  reviewed_at: string
  create_time: string
  next_date: string
  assessment_id: number
}
export interface RiskDetail {
  person: { name: string; id: number; primaryName?: string }
  records: Snapshot[]
  reviews: Review[]
  rules: Rules
}
export function factors(basis: Factor[]) {
  return (
    basis
      .filter((x) => x.points === null || x.points > 0)
      .map((x) => x.title + (x.points === null ? '待补' : ' +' + x.points))
      .join('、') || (basis.length ? '各项未见加分因素' : '尚无评估')
  )
}
export const scoreText = (row: Pick<Snapshot, 'score' | 'grade'>) =>
  grades[row.grade] + (row.score == null ? '' : ' · ' + row.score + ' 分')
export const changeText = (v: number | null) =>
  v == null ? '暂无对比' : v > 0 ? '↑ ' + v : v < 0 ? '↓ ' + -v : '持平'
export function rulesText(r: Rules) {
  return [
    ['历史跌倒', '近 ' + r.longDays + ' 天，明确无跌倒、一次、两次及以上或重度', '0 / 15 / 30'],
    [
      '步态稳定性',
      '近 ' + r.shortDays + ' 天最新有效结论，正常、临界、异常、高风险',
      '0 / 10 / 20 / 25',
    ],
    [
      '健康状况',
      '近 ' + r.shortDays + ' 天备注及已提交观察取最高，正常、一般、重要、紧急',
      '0 / 5 / 10 / 15',
    ],
    ['居住环境', '当前住所近 ' + r.longDays + ' 天最新检查，合格、需整改、不合格', '0 / 10 / 15'],
    ['年龄因素', '未满65、65–74、75–84、85岁以上（含）', '0 / 2 / 3 / 5'],
    ['照护情况', '独居、缺少有效主责，两项累加', '0 / 5 / 10'],
  ].map(([title, reason, raw], i) => {
    const scores = raw.split(' / ').map(Number)
    return {
      title,
      reason,
      points: scores
        .map((v) => Math.round((v * r.weights[i]) / scores[scores.length - 1]))
        .join(' / '),
    }
  })
}
