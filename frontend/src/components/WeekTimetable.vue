<template>
  <div class="week-timetable" :class="`is-${mode}`">
    <div class="wt-mobile">
      <p v-if="!hasWeekItems" class="wt-mobile-placeholder">{{ mode === 'shift' ? '本周暂无排班' : '本周暂无安排' }}</p>
      <section v-for="d in (hasWeekItems ? weekDays : [])" :key="d.key" class="wt-mobile-day" :class="{ today: d.isToday }">
        <div class="wt-mobile-date">
          <strong>{{ d.week }}</strong>
          <time :datetime="d.key">{{ d.md }}</time>
          <span v-if="d.isToday" class="wt-mobile-today">今天</span>
        </div>
        <div class="wt-mobile-items">
          <template v-if="dailyItems.get(d.key)?.length">
            <component
              :is="clickable ? 'button' : 'div'"
              v-for="item in dailyItems.get(d.key)"
              :key="item.__key"
              :type="clickable ? 'button' : undefined"
              class="wt-item"
              :class="[item.__tone, { clickable }]"
              @click="clickable && emit('select', item)"
            >
              <span class="wt-item-title">{{ item.__title }}</span>
              <span v-if="item.__sub" class="wt-item-sub">{{ item.__sub }}</span>
            </component>
          </template>
          <span v-else class="wt-mobile-empty">{{ mode === 'shift' ? '暂无排班' : '暂无安排' }}</span>
        </div>
      </section>
    </div>
    <div class="wt-head">
      <div class="wt-corner">{{ mode === 'shift' ? '班次' : '时段' }}</div>
      <div
        v-for="d in weekDays"
        :key="d.key"
        class="wt-day"
        :class="{ today: d.isToday }"
      >
        <span class="wt-week">{{ d.week }}</span>
        <span class="wt-date">{{ d.md }}</span>
      </div>
    </div>

    <div v-for="row in rows" :key="row.key" class="wt-row">
      <div class="wt-slot">
        <span class="wt-slot-name">{{ row.label }}</span>
        <span v-if="row.range" class="wt-slot-range">{{ row.range }}</span>
      </div>
      <div v-for="d in weekDays" :key="d.key" class="wt-cell">
        <button
          v-for="item in cellItems(row, d)"
          :key="item.__key"
          type="button"
          class="wt-item"
          :class="[item.__tone, { clickable: clickable }]"
          @click="clickable && emit('select', item)"
        >
          <span class="wt-item-title">{{ item.__title }}</span>
          <span v-if="item.__sub" class="wt-item-sub">{{ item.__sub }}</span>
        </button>
        <span v-if="!cellItems(row, d).length" class="wt-empty">—</span>
      </div>
    </div>

    <div v-if="legend.length" class="wt-legend">
      <span v-for="l in legend" :key="l.text" class="wt-legend-item">
        <i :class="l.tone"></i>{{ l.text }}
      </span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

type Mode = 'shift' | 'plan'

interface TimetableItem {
  /** 日期 yyyy-MM-dd；也可以给 dayKey(mon..sun) 由组件换算到本周 */
  date?: string
  dayKey?: string
  /** shift 模式：MORNING/AFTERNOON/NIGHT/FULL/REST/LEAVE；plan 模式可留空 */
  shift?: string
  /** plan 模式：HH:mm */
  time?: string
  title?: string
  subtitle?: string
  tone?: 'primary' | 'success' | 'warning' | 'danger' | 'info'
  [key: string]: any
}

const props = withDefaults(
  defineProps<{
    mode?: Mode
    items?: TimetableItem[]
    weekStart?: string
    clickable?: boolean
  }>(),
  { mode: 'plan', items: () => [], weekStart: '', clickable: true },
)

const emit = defineEmits<{ (e: 'select', item: any): void }>()

const WEEK_LABELS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const DAY_KEYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun']

const pad = (n: number) => String(n).padStart(2, '0')
const toDateStr = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`

/** 本周周一（按本地时间） */
const monday = computed(() => {
  if (props.weekStart) {
    const [y, m, dd] = props.weekStart.split('-').map(Number)
    const base = new Date(y, m - 1, dd)
    const offset = (base.getDay() + 6) % 7
    base.setDate(base.getDate() - offset)
    return base
  }
  const now = new Date()
  const base = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  base.setDate(base.getDate() - ((base.getDay() + 6) % 7))
  return base
})

const weekDays = computed(() => {
  const todayStr = toDateStr(new Date())
  return WEEK_LABELS.map((week, i) => {
    const d = new Date(monday.value)
    d.setDate(d.getDate() + i)
    const date = toDateStr(d)
    return {
      key: date,
      dayKey: DAY_KEYS[i],
      week,
      md: `${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
      isToday: date === todayStr,
    }
  })
})

const SHIFT_ROWS = [
  { key: 'morning', label: '上午', range: '06:00-12:00', shifts: ['MORNING', 'AM'] },
  { key: 'afternoon', label: '下午', range: '12:00-18:00', shifts: ['AFTERNOON', 'PM'] },
  { key: 'night', label: '夜间', range: '18:00-次日', shifts: ['NIGHT'] },
  { key: 'full', label: '全天 / 休息', range: '', shifts: ['FULL', 'REST', 'LEAVE', ''] },
]

const PLAN_ROWS = [
  { key: 'dawn', label: '早晨', range: '06:00-09:00', from: 6, to: 9 },
  { key: 'morning', label: '上午', range: '09:00-12:00', from: 9, to: 12 },
  { key: 'noon', label: '中午', range: '12:00-14:00', from: 12, to: 14 },
  { key: 'afternoon', label: '下午', range: '14:00-18:00', from: 14, to: 18 },
  { key: 'evening', label: '晚上', range: '18:00-22:00', from: 18, to: 22 },
  { key: 'other', label: '其他时段', range: '', from: -1, to: -1 },
]

const rows = computed(() => (props.mode === 'shift' ? SHIFT_ROWS : PLAN_ROWS))

const SHIFT_TEXT: Record<string, string> = {
  MORNING: '上午班',
  AM: '上午班',
  AFTERNOON: '下午班',
  PM: '下午班',
  NIGHT: '夜班',
  FULL: '全天班',
  REST: '休息',
  LEAVE: '请假',
}

const normalized = computed(() => {
  return props.items.map((raw, idx) => {
    const date = raw.date || (raw.dayKey ? weekDays.value.find((d) => d.dayKey === String(raw.dayKey).toLowerCase())?.key : '')
    const shift = String(raw.shift || '').toUpperCase()
    let sub = raw.subtitle || ''
    if (props.mode === 'shift') {
      if (raw.startTime && raw.endTime) sub = `${raw.startTime}-${raw.endTime}${raw.note ? ' · ' + raw.note : ''}`
      else if (raw.note) sub = raw.note
    } else if (raw.time) {
      sub = `${raw.time}${raw.subtitle ? ' · ' + raw.subtitle : ''}`
    }
    const title =
      raw.title ||
      (props.mode === 'shift' ? SHIFT_TEXT[shift] || '排班' : raw.content || '安排')
    let tone: string = raw.tone || 'primary'
    if (props.mode === 'shift') {
      tone = shift === 'REST' || shift === 'LEAVE' ? 'info' : shift === 'NIGHT' ? 'warning' : 'primary'
    } else if (raw.taskType === 'MEDICATION') {
      tone = 'danger'
    } else if (raw.taskType === 'SCHEDULE') {
      tone = 'primary'
    }
    return { ...raw, date, shift, __key: `${date}-${shift}-${idx}`, __title: title, __sub: sub, __tone: `tone-${tone}` }
  })
})
const dailyItems = computed(() =>
  new Map(weekDays.value.map((day) => [
    day.key,
    normalized.value.filter((item) => item.date === day.key)
      .sort((a, b) => String(a.time || a.startTime || '').localeCompare(String(b.time || b.startTime || ''))),
  ])),
)
const hasWeekItems = computed(() => weekDays.value.some((day) => dailyItems.value.get(day.key)?.length))

function cellItems(row: any, day: any) {
  return normalized.value
    .filter((it) => it.date === day.key)
    .filter((it) => {
      if (props.mode === 'shift') {
        return (row.shifts as string[]).includes(it.shift || '')
      }
      if (row.key === 'other') {
        return !PLAN_ROWS.slice(0, 5).some((r) => {
          const h = Number((it.time || '00:00').slice(0, 2))
          return h >= r.from && h < r.to
        })
      }
      const h = Number((it.time || '00:00').slice(0, 2))
      return h >= row.from && h < row.to
    })
    .sort((a, b) => String(a.time || '').localeCompare(String(b.time || '')))
}

const legend = computed(() => {
  if (props.mode === 'shift') {
    return [
      { tone: 'tone-primary', text: '白班' },
      { tone: 'tone-warning', text: '夜班' },
      { tone: 'tone-info', text: '休息 / 请假' },
    ]
  }
  return [
    { tone: 'tone-danger', text: '用药提醒' },
    { tone: 'tone-primary', text: '日程安排' },
  ]
})
</script>

<style scoped>
.week-timetable {
  width: 100%;
  border: 1px solid #ebeef5;
  border-radius: 10px;
  overflow: hidden;
  background: #fff;
  font-size: 12px;
}

.wt-head,
.wt-row {
  display: grid;
  grid-template-columns: 96px repeat(7, minmax(0, 1fr));
}

.wt-head {
  background: #f5f7fa;
  border-bottom: 1px solid #ebeef5;
}

.wt-corner,
.wt-day,
.wt-slot,
.wt-cell {
  border-right: 1px solid #f0f2f5;
}

.wt-corner,
.wt-slot {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  padding: 8px 10px;
  color: #606266;
  font-weight: 600;
  background: #fafbfc;
}

.wt-day {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 8px 4px;
  color: #606266;
}

.wt-day.today {
  background: #ecf5ff;
  color: #409eff;
}

.wt-week {
  font-weight: 600;
}

.wt-date {
  font-size: 11px;
  color: #909399;
}

.wt-day.today .wt-date {
  color: #409eff;
}

.wt-cell {
  min-height: 76px;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  border-bottom: 1px solid #f0f2f5;
}

.wt-row:last-child .wt-cell,
.wt-row:last-child .wt-slot {
  border-bottom: none;
}

.wt-slot-range {
  font-size: 11px;
  font-weight: 400;
  color: #a8abb2;
}

.wt-item {
  display: flex;
  flex-direction: column;
  gap: 1px;
  width: 100%;
  padding: 4px 6px;
  border: none;
  border-left: 3px solid #409eff;
  border-radius: 4px;
  background: #f2f8ff;
  color: #303133;
  text-align: left;
  font-size: 12px;
  line-height: 1.35;
  cursor: default;
}

.wt-item.clickable {
  cursor: pointer;
}

.wt-item.clickable:hover {
  filter: brightness(0.97);
  box-shadow: 0 1px 4px rgba(64, 158, 255, 0.25);
}

.wt-item-title {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wt-item-sub {
  color: #7a8899;
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tone-danger {
  border-left-color: #f56c6c;
  background: #fef0f0;
}

.tone-warning {
  border-left-color: #e6a23c;
  background: #fdf6ec;
}

.tone-success {
  border-left-color: #67c23a;
  background: #f0f9eb;
}

.tone-info {
  border-left-color: #909399;
  background: #f4f4f5;
}

.tone-primary {
  border-left-color: #409eff;
  background: #f2f8ff;
}

.wt-empty {
  color: #dcdfe6;
  font-size: 12px;
  padding-left: 4px;
}

.wt-legend {
  display: flex;
  gap: 16px;
  padding: 8px 12px;
  border-top: 1px solid #f0f2f5;
  background: #fafbfc;
  color: #909399;
  font-size: 12px;
}

.wt-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.wt-legend-item i {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  border-left: 3px solid #409eff;
  background: #f2f8ff;
}

.wt-legend-item i.tone-danger {
  border-left-color: #f56c6c;
  background: #fef0f0;
}

.wt-legend-item i.tone-warning {
  border-left-color: #e6a23c;
  background: #fdf6ec;
}

.wt-legend-item i.tone-info {
  border-left-color: #909399;
  background: #f4f4f5;
}

.wt-legend-item i.tone-primary {
  border-left-color: #409eff;
  background: #f2f8ff;
}
.wt-mobile { display: none; }
@media (max-width: 768px) {
  .wt-head, .wt-row, .wt-legend { display: none; }
  .wt-mobile { display: block; }
  .wt-mobile-placeholder { color: #66758a; margin: 0; padding: 14px 12px; }
  .wt-mobile-day {
    display: grid;
    grid-template-columns: 66px minmax(0, 1fr);
    gap: 12px;
    padding: 10px 12px;
    border-bottom: 1px solid #edf1f7;
  }
  .wt-mobile-day:last-child { border: 0; }
  .wt-mobile-day.today { background: #f6f9ff; }
  .wt-mobile-date { display: flex; flex-wrap: wrap; align-content: center; gap: 3px 6px; color: #465872; }
  .wt-mobile-date strong { color: #1b2b44; }
  .wt-mobile-today { color: #1659ad; font-size: 11px; font-weight: 600; }
  .wt-mobile-items { display: grid; gap: 6px; align-content: center; min-height: 31px; }
  .wt-mobile-empty { color: #66758a; }
  .wt-item { padding: 7px 9px; }
  .wt-item.clickable { min-height: 44px; }
  .wt-item-title, .wt-item-sub { white-space: normal; overflow-wrap: anywhere; }
}
</style>
