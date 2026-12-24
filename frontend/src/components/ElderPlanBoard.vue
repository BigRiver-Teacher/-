<template>
  <div class="plan-board">
    <div class="pb-head">
      <div class="pb-title">
        用药与日程安排
        <span class="pb-elder">{{ elderName || '当前老人' }}</span>
      </div>
      <div class="pb-actions">
        <el-button size="small" plain @click="shiftWeek(-1)">上一周</el-button>
        <span class="pb-week">{{ weekRangeText }}</span>
        <el-button size="small" plain @click="shiftWeek(1)">下一周</el-button>
        <el-button size="small" type="primary" :disabled="!elderId" @click="openCreate">新增安排</el-button>
      </div>
    </div>

    <WeekTimetable mode="plan" :items="planItems" :week-start="weekStart" @select="openDetail" />

    <el-dialog v-model="createVisible" title="新增用药 / 日程安排" width="520px" :close-on-click-modal="false">
      <el-form label-width="90px">
        <el-form-item label="类型">
          <el-radio-group v-model="form.taskType">
            <el-radio-button value="MEDICATION">用药提醒</el-radio-button>
            <el-radio-button value="SCHEDULE">日程安排</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="事项内容" required>
          <el-input v-model="form.content" placeholder="例如：服用降压药 1 片 / 下午社区医生随访" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="13">
            <el-form-item label="日期" required>
              <el-date-picker v-model="form.date" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="11">
            <el-form-item label="时间" required>
              <el-time-picker v-model="form.time" format="HH:mm" value-format="HH:mm" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="频次">
          <el-select v-model="form.repeat" style="width: 100%">
            <el-option label="仅当天" value="ONCE" />
            <el-option label="本周每天" value="DAILY_WEEK" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.note" type="textarea" :rows="2" placeholder="剂量、注意事项等" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="安排详情" width="460px">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="类型">{{ statusText(detail.taskType, 'taskType') }}</el-descriptions-item>
        <el-descriptions-item label="事项">{{ detail.triggerReson || detail.content || '-' }}</el-descriptions-item>
        <el-descriptions-item label="时间">{{ fmt(detail.taskDate) }}</el-descriptions-item>
        <el-descriptions-item label="老人">{{ detail.elderName || elderName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusTagType(detail.taskStatus, 'taskStatus') as any" size="small">
            {{ statusText(detail.taskStatus, 'taskStatus') }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="备注">{{ detail.note || '-' }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import WeekTimetable from '@/components/WeekTimetable.vue'
import { createScheduleTask, getScheduleTasksRange } from '@/api/schedule'
import { statusText, statusTagType } from '@/utils/statusText'

const props = defineProps<{ elderId?: number | null; elderName?: string }>()

const tasks = ref<any[]>([])
const weekOffset = ref(0)
const createVisible = ref(false)
const detailVisible = ref(false)
const submitting = ref(false)
const detail = ref<any>(null)

const weekStartDate = computed(() => {
  const now = new Date()
  const base = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  base.setDate(base.getDate() - ((base.getDay() + 6) % 7) + weekOffset.value * 7)
  return base
})

const pad = (n: number) => String(n).padStart(2, '0')
const fmtDate = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`

const weekStart = computed(() => fmtDate(weekStartDate.value))
const weekEnd = computed(() => {
  const d = new Date(weekStartDate.value)
  d.setDate(d.getDate() + 6)
  return fmtDate(d)
})
const weekRangeText = computed(() => `${weekStart.value.slice(5)} ~ ${weekEnd.value.slice(5)}`)

const planItems = computed(() =>
  tasks.value.map((t) => ({
    ...t,
    date: String(t.taskDate || '').slice(0, 10),
    time: String(t.taskDate || '').slice(11, 16),
    title: t.triggerReson || statusText(t.taskType, 'taskType'),
    subtitle: statusText(t.taskType, 'taskType'),
    tone: t.taskType === 'MEDICATION' ? 'danger' : 'primary',
  })),
)

const form = ref({
  taskType: 'MEDICATION',
  content: '',
  date: fmtDate(new Date()),
  time: '08:00',
  repeat: 'ONCE',
  note: '',
})

const fmt = (t?: string) => (t ? String(t).replace('T', ' ').slice(0, 16) : '-')

async function load() {
  if (!props.elderId) {
    tasks.value = []
    return
  }
  try {
    const res = await getScheduleTasksRange({
      startDate: weekStart.value,
      endDate: weekEnd.value,
      elderId: Number(props.elderId),
    })
    const list = res.data.data?.list || []
    tasks.value = list.filter((t: any) => ['MEDICATION', 'SCHEDULE'].includes(String(t.taskType || '').toUpperCase()))
  } catch {
    tasks.value = []
  }
}

function shiftWeek(delta: number) {
  weekOffset.value += delta
  load()
}

function openCreate() {
  form.value = {
    taskType: 'MEDICATION',
    content: '',
    date: fmtDate(weekStartDate.value),
    time: '08:00',
    repeat: 'ONCE',
    note: '',
  }
  createVisible.value = true
}

async function submit() {
  const f = form.value
  if (!f.content.trim()) {
    ElMessage.warning('请填写事项内容')
    return
  }
  submitting.value = true
  try {
    const dates: string[] = []
    if (f.repeat === 'DAILY_WEEK') {
      const base = new Date(`${f.date}T00:00:00`)
      for (let i = 0; i < 7; i++) {
        const d = new Date(base)
        d.setDate(base.getDate() + i)
        dates.push(fmtDate(d))
      }
    } else {
      dates.push(f.date)
    }
    for (const d of dates) {
      await createScheduleTask({
        taskType: f.taskType,
        elderId: props.elderId ? Number(props.elderId) : null,
        elderName: props.elderName,
        priority: 'normal',
        content: f.content.trim(),
        taskDate: `${d} ${f.time}:00`,
        note: f.note,
      })
    }
    ElMessage.success('安排已保存')
    createVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

function openDetail(item: any) {
  detail.value = item
  detailVisible.value = true
}

watch(() => props.elderId, load, { immediate: true })
</script>

<style scoped>
.plan-board {
  padding: 4px 0;
}

.pb-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.pb-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.pb-elder {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 400;
  color: #909399;
}

.pb-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pb-week {
  font-size: 12px;
  color: #606266;
  min-width: 96px;
  text-align: center;
}
</style>
