<template>
  <div class="caregiver-workbench">
    <div class="welcome-card">
      <h1 class="welcome-title">陪护工作台</h1>
      <div class="welcome-sub">{{ wb.name || '陪护人员' }} · {{ positionText(wb.position) }}</div>
    </div>

    <button v-if="menuStore.defaults.some((item) => item.path === '/care/visits')"
      type="button" class="visit-entry" @click="router.push('/care/visits')">
      <span class="visit-entry-icon"><el-icon><Camera /></el-icon></span>
      <span class="visit-entry-copy"><strong>上门打卡与拍照</strong><small>查看预约、到户签到、上传服务照片</small></span>
      <el-icon class="visit-entry-arrow"><ArrowRight /></el-icon>
    </button>

    <div class="stats-row">
      <button class="stat-card" @click="router.push('/caregiver/task')">
        <div class="stat-label">今日任务</div>
        <div class="stat-value">{{ wb.taskCount ?? '-' }}</div>
      </button>
      <button class="stat-card" :class="{ danger: (wb.alertCount ?? 0) > 0 }" @click="router.push('/caregiver/alert')">
        <div class="stat-label">待处置</div>
        <div class="stat-value">{{ wb.alertCount ?? '-' }}</div>
      </button>
      <button class="stat-card" @click="router.push('/caregiver/elder')">
        <div class="stat-label">负责老人</div>
        <div class="stat-value">{{ wb.elderCount ?? '-' }}</div>
      </button>
    </div>

    <div class="quick-entry">
      <el-button @click="router.push('/caregiver/chat')">联系家属 / 老人</el-button>
      <el-button v-if="menuStore.canUseWork" @click="router.push('/care/work')">全部待办</el-button>
      <el-button @click="openApply">请假 / 换班申请</el-button>
    </div>

    <!-- 本周上班时间安排（周视图） -->
    <div class="shift-card">
      <div class="shift-card__head">
        <span class="shift-card__title">本周上班时间安排</span>
        <span class="shift-card__hint" :class="{ 'empty-week': !shiftItems.length }">{{ shiftRangeText }}</span>
      </div>
      <WeekTimetable mode="shift" :items="shiftItems" :clickable="false" />
    </div>

    <!-- 请假/换班申请弹窗 -->
    <el-dialog v-model="applyVisible" title="请假 / 换班申请" width="min(520px, 92vw)">
      <el-form label-width="90px">
        <el-form-item label="申请类型">
          <el-radio-group v-model="applyForm.applyType">
            <el-radio-button value="LEAVE">请假</el-radio-button>
            <el-radio-button value="SHIFT">换班</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="开始时间">
          <el-date-picker
            v-model="applyForm.startTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择开始时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束时间">
          <el-date-picker
            v-model="applyForm.endTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择结束时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="申请原因">
          <el-input v-model="applyForm.reason" type="textarea" :rows="2" placeholder="请填写申请原因" />
        </el-form-item>
      </el-form>

      <el-divider content-position="left">我的申请记录</el-divider>
      <el-table :data="myApplies" size="small" max-height="200">
        <el-table-column prop="applyType" label="类型" width="70">
          <template #default="{ row }">{{ row.applyType === 'LEAVE' ? '请假' : '换班' }}</template>
        </el-table-column>
        <el-table-column label="时间" min-width="140">
          <template #default="{ row }">{{ fmt(row.startTime) }} ~ {{ fmt(row.endTime) }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="120" show-overflow-tooltip />
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
      </el-table>

      <template #footer>
        <el-button @click="applyVisible = false">关闭</el-button>
        <el-button type="primary" :loading="submitting" @click="submitApply">提交申请</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getCaregiverWorkbench, getMySchedule, type CaregiverWorkbench, type CaregiverShift } from '@/api/caregiverPortal'
import { statusText as dictText } from '@/utils/statusText'
import { submitCaregiverApply, getMyApplies, type ScheduleApply } from '@/api/supervisorPortal'
import WeekTimetable from '@/components/WeekTimetable.vue'
import { useMenuStore } from '@/stores/menuStore'

const router = useRouter()
const menuStore = useMenuStore()
const wb = ref<CaregiverWorkbench>({})
const shiftItems = ref<Array<{ date: string; shift: string; startTime?: string; endTime?: string; note?: string }>>([])

const shiftRangeText = computed(() => {
  if (!shiftItems.value.length) return '本周暂无排班'
  const days = new Set(shiftItems.value.map((s) => s.date)).size
  return `本周共 ${days} 天有班`
})
const applyVisible = ref(false)
const submitting = ref(false)
const myApplies = ref<ScheduleApply[]>([])
const applyForm = ref({
  applyType: 'LEAVE',
  startTime: '',
  endTime: '',
  reason: '',
})

const positionText = (p?: string) => dictText(p, 'caregiverPosition')

const statusText = (s?: string) => dictText(s, 'applyStatus')
const statusType = (s?: string) => ({ PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' }[s as string] as any || 'info')
const fmt = (v?: string) => (v ? String(v).replace('T', ' ').slice(0, 16) : '-')

async function loadApplies() {
  try {
    const res = await getMyApplies()
    if (res.data.code === 200) myApplies.value = res.data.data || []
  } catch (e) {
    console.warn('加载申请记录失败', e)
  }
}

function openApply() {
  applyForm.value = { applyType: 'LEAVE', startTime: '', endTime: '', reason: '' }
  applyVisible.value = true
  loadApplies()
}

async function submitApply() {
  if (!applyForm.value.startTime || !applyForm.value.endTime) {
    ElMessage.warning('请选择开始和结束时间')
    return
  }
  submitting.value = true
  try {
    await submitCaregiverApply({
      applyType: applyForm.value.applyType,
      startTime: applyForm.value.startTime,
      endTime: applyForm.value.endTime,
      reason: applyForm.value.reason,
    })
    ElMessage.success('申请已提交，等待主管审批')
    applyVisible.value = false
    await loadApplies()
  } catch (e) {
    ElMessage.error('提交失败')
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  try {
    const res = await getCaregiverWorkbench()
    if (res.data.code === 200) {
      wb.value = res.data.data || {}
    }
  } catch (e) {
    console.warn('加载工作台失败', e)
  }
  await loadShift()
})

async function loadShift() {
  try {
    const res = await getMySchedule()
    if (res.data.code === 200) {
      shiftItems.value = (res.data.data || []).map((s: CaregiverShift) => ({
        date: String(s.workDate).slice(0, 10),
        shift: s.shift,
        startTime: s.startTime || undefined,
        endTime: s.endTime || undefined,
        note: s.note || undefined,
      }))
    }
  } catch {
    shiftItems.value = []
  }
}
</script>

<style scoped>
.shift-card {
  margin-top: 16px;
  padding: 14px 16px 16px;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.04);
}

.shift-card__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 12px;
}

.shift-card__title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.shift-card__hint {
  font-size: 12px;
  color: #909399;
}

.caregiver-workbench {
  padding: 8px 4px;
}

.welcome-card {
  color: #1e3550;
  padding: 8px 0;
  margin-bottom: 16px;
}

.welcome-title {
  font-size: 22px;
  font-weight: 600;
  margin: 0;
}

.welcome-sub {
  margin-top: 6px;
  font-size: 14px;
  opacity: 0.9;
}

.stats-row {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
  margin-bottom: 20px;
}

.stat-card {
  background: #fff;
  border: 1px solid #dce5ef;
  border-radius: 8px;
  font: inherit;
  padding: 20px;
  text-align: center;
  cursor: pointer;
}

.stat-card.danger .stat-value {
  color: #f5222d;
}

.stat-label {
  font-size: 14px;
  color: #526177;
}

.stat-value {
  font-size: 28px;
  font-weight: 600;
  color: #205daf;
  margin-top: 8px;
}

.quick-entry {
  background: #fff;
  border-radius: 10px;
  padding: 20px;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.06);
}
.visit-entry {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  min-height: 68px;
  margin: 0 0 14px;
  padding: 12px;
  border: 1px solid #d6e4f8;
  border-radius: 14px;
  background: #fff;
  text-align: left;
  color: #1c3658;
  font: inherit;
  cursor: pointer;
}
.visit-entry-icon {
  flex: 0 0 42px;
  height: 42px;
  display: grid;
  place-items: center;
  color: #fff;
  background: #205daf;
  border-radius: 12px;
  font-size: 21px;
}
.visit-entry-copy { display: grid; gap: 3px; min-width: 0; }
.visit-entry-copy small { color: #526782; font-size: 12px; }
.visit-entry-arrow { margin-left: auto; color: #205daf; }
@media (max-width: 768px) {
  .caregiver-workbench { display: flex; flex-direction: column; padding: 0; }
  .welcome-card { margin-bottom: 8px; }
  .welcome-title { font-size: 19px; }
  .welcome-sub { font-size: 13px; }
  .stats-row { gap: 8px; margin-bottom: 0; grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .stat-card { padding: 10px 4px; }
  .stat-label { font-size: 12px; color: #526177; }
  .stat-value { color: #205daf; font-size: 22px; margin-top: 4px; }
  .shift-card { order: 1; margin-top: 12px; padding: 12px; }
  .shift-card__head { flex-wrap: wrap; gap: 4px 12px; }
  .shift-card__hint.empty-week { display: none; }
  .quick-entry { order: 2; margin-top: 12px; padding: 10px; display: flex; flex-wrap: wrap; gap: 8px; }
  .quick-entry .el-button { margin: 0; min-height: 42px; white-space: normal; }
}

/* Mobile-only visual hierarchy: a welcome hero, grouped metrics and calm cards. */
@media (max-width: 768px) {
  .caregiver-workbench { gap: 0; }
  .welcome-card {
    margin-bottom: 14px; padding: 18px 20px;
    border-radius: 18px;
    color: #fff;
    background: linear-gradient(120deg, #183c63 0%, #266a9f 72%, #347ca7 100%);
    box-shadow: 0 8px 22px rgba(24, 63, 103, 0.12);
  }
  .welcome-title { font-size: 22px; font-weight: 700; line-height: 1.35; }
  .welcome-sub { color: #e3f0fa; opacity: 1; margin-top: 8px; }
  .visit-entry {
    min-height: 76px; padding: 14px; margin-bottom: 12px;
    border: 1px solid #e0edf8; border-radius: 16px;
    background: #f9fcff; box-shadow: 0 5px 15px rgba(27, 78, 119, 0.045);
  }
  .visit-entry-icon { border-radius: 13px; }
  .stats-row {
    padding: 8px; gap: 0; background: #fff; border: 1px solid #e2edf5;
    border-radius: 17px; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045);
  }
  .stat-card { min-width: 0; min-height: 84px; border: 0; border-radius: 12px; background: transparent; padding: 10px 4px; }
  .stat-card + .stat-card { border-left: 1px solid #eaf0f7; }
  .stat-card.danger { background: #fff3f4; }
  .stat-card.danger .stat-value { color: #b42332; }
  .stat-value { margin-top: 4px; font-size: 26px; }
  .stat-label { color: #536b84; font-size: 13px; }
  .stat-card:focus-visible, .visit-entry:focus-visible { outline: 3px solid #205daf; outline-offset: 2px; }
  .shift-card, .quick-entry {
    margin-top: 14px; background: #fff; border-radius: 17px;
    border: 1px solid #e2edf5; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045);
  }
  .shift-card { padding: 15px; }
  .shift-card__title { color: #24435e; }
  .shift-card__hint { color: #61778d; }
  .quick-entry { padding: 12px; gap: 8px; }
  .quick-entry .el-button { border-radius: 10px; flex: 1 1 150px; color: #205daf; border-color: #dbe8f4; background: #f5f9fd; }
  .quick-entry .el-button:hover, .quick-entry .el-button:focus-visible { background: #e5f0fb; border-color: #9fbedf; }
  .caregiver-workbench :deep(.wt-mobile-day) { border-radius: 10px; }
}
@media (max-width: 400px) {
  .welcome-card { padding: 16px; }
  .stat-label { font-size: 12px; }
  .stat-value { font-size: 23px; }
  .quick-entry .el-button { flex-basis: 126px; }
}
</style>
