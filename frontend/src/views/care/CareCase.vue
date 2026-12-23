<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount, onDeactivated } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { get, post, role, useRefresh, changed, stamp, requestId } from './api'
const route = useRoute()
const id = computed(() => String(route.params.id || route.query.id || ''))
const family = role() === 'elder'
type CaseData = {
  id: number
  elderId: number
  ownerId?: number
  alertId: string
  name: string
  state: string
  adviceStatus?: string
  advice?: string
  materialStatus?: string
  planVersion: number
  nextContact?: string
  canConfirm?: boolean
  canPlan?: boolean
  canMedical?: boolean
  canCoordinate?: boolean
  canReviewMaterial?: boolean
  canAssign?: boolean
  timeline: Array<{ action: string; note: string; created: string; actor_name: string }>
  experts?: Array<{ id: number; name: string }>
  caregivers?: Array<{ id: number; name: string }>
  expertUser?: number
  expertDue?: string
  adviceId?: number
  event?: { alert_time: string; verified_as: string; handle_note: string; handover_note: string }
  tasks?: Array<{
    id: number
    version: number
    kind: string
    title: string
    due: string
    result?: string
    assigneeName: string
    canComplete?: boolean
    visit_id?: number
    follow_id?: number
    completed?: string
  }>
  materials?: Array<{
    id: number
    institution: string
    visited: string
    kind: string
    reviewed_at?: string
  }>
}
let revision = 0
const data = ref<CaseData>()
const { refresh, failed } = useRefresh(async () => {
  const current = id.value
  const generation = revision
  if (!current) return
  try {
    const result = await get<CaseData>('/care/cases/' + current)
    if (generation !== revision || current !== id.value) return
    if (!result.canMedical) clearPreview()
    data.value = result
  } catch (error) {
    if (generation === revision) {
      clearPreview()
      data.value = undefined
    }
    throw error
  }
})
const note = ref('')
const saving = ref(false)
const taskTitle = ref('')
const taskKind = ref('CALL')
const taskAssignee = ref<number>()
const taskDue = ref('')
const reviewNote = ref('')
const reviewDue = ref('')
const materialInstitution = ref('')
const materialVisited = ref('')
const materialKind = ref('TREATMENT')
const materialFile = ref<File>()
const canCoordinate = computed(() => data.value?.canCoordinate === true)
const previewUrl = ref('')
const previewType = ref('')
const previewVisible = ref(false)
let attempt = 0
function clearPreview() {
  ++attempt
  previewVisible.value = false
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
}
function reset() {
  ++revision
  clearPreview()
  data.value = undefined
  note.value =
    reviewNote.value =
    taskTitle.value =
    taskDue.value =
    materialInstitution.value =
    materialVisited.value =
      ''
  taskAssignee.value = materialFile.value = undefined
  taskKind.value = 'CALL'
  materialKind.value = 'TREATMENT'
  reviewDue.value = ''
}
onBeforeUnmount(reset)
onDeactivated(reset)
watch(
  id,
  () => {
    reset()
    if (id.value) void refresh()
  },
  { flush: 'sync' },
)
async function openMaterial(material: { id: number }) {
  clearPreview()
  const token = attempt
  const response = await request.get('/care/cases/' + id.value + '/materials/' + material.id, {
    responseType: 'blob',
  })
  if (token !== attempt || !data.value?.canMedical) return
  const blob = response.data as Blob
  const type = blob.type.split(';')[0].toLowerCase()
  if (!['image/jpeg', 'image/png', 'application/pdf'].includes(type)) {
    clearPreview()
    await refresh()
    return ElMessage.error('无法预览，请核对原件格式和访问权限')
  }
  previewType.value = type
  previewUrl.value = URL.createObjectURL(blob)
  previewVisible.value = true
}
async function reviewMaterial(material: number) {
  await post('/care/cases/' + id.value + '/materials/' + material + '/review', {
    action: 'MATERIAL_REVIEW',
    note: '核对材料来源和完整性',
    requestId: requestId(),
  })
  await refresh()
  changed()
}
async function askToReview() {
  if (!reviewNote.value.trim()) return ElMessage.warning('请说明希望调整的内容')
  await action('DECLINE_PLAN', {
    version: data.value?.planVersion,
    due: reviewDue.value,
    note: reviewNote.value.trim(),
  })
  reviewNote.value = ''
}
async function action(action: string, extra: Record<string, unknown> = {}) {
  if (!data.value || saving.value) return
  saving.value = true
  try {
    const reasons: Record<string, string> = {
      COMPLETE_TASK: '执行结果',
      ARCHIVE: '归档总结',
      ADDENDUM: '更正说明',
      NO_RESPONSE: '未回复情况',
      MATERIAL_NONE: '未取得材料的原因',
      RETURN_ADVICE: '退回理由',
    }
    const labels: Record<string, string> = {
      ASSIGN_EXPERT: '分配专家跟进',
      APPROVE_ADVICE: '复核建议通过',
      PLAN: taskTitle.value,
      CONFIRM_PLAN: '家属确认计划',
      APPROVE_PLAN: '主管核对通过',
    }
    const target = id.value
    let description = labels[action] || note.value.trim()
    if (reasons[action]) {
      const input = await ElMessageBox.prompt(reasons[action], '照护记录', {
        inputValidator: (value) => !!value?.trim() || '请填写说明',
        inputType: 'textarea',
      }).catch(() => null)
      if (!input || target !== id.value) return
      description = input.value.trim()
    }
    await post('/care/cases/' + target + '/actions', {
      action,
      note: description,
      requestId: requestId(),
      ...extra,
    })
    if (target !== id.value) return
    note.value = ''
    await refresh()
    changed()
    ElMessage.success('照护档案已更新')
  } finally {
    saving.value = false
  }
}
async function uploadMaterial() {
  if (!materialFile.value || !materialInstitution.value.trim() || !materialVisited.value)
    return ElMessage.warning('请填写材料来源、就诊时间并选择文件')
  const form = new FormData()
  form.append('institution', materialInstitution.value)
  form.append('visited', materialVisited.value)
  form.append('kind', materialKind.value)
  form.append('file', materialFile.value)
  await post('/care/cases/' + id.value + '/materials', form)
  materialFile.value = undefined
  await refresh()
  changed()
}
</script>
<template>
  <main class="care-page care-case-page">
    <header class="page-title">
      <h2>本次事件照护档案</h2>
      <el-button plain @click="refresh">刷新</el-button>
    </header>
    <el-alert v-if="failed" type="error" title="档案不存在或当前账号无权访问" />
    <template v-if="data">
      <section class="care-panel">
        <h3>应急 {{ data.alertId }} · {{ data.state }}</h3>
        <p>
          专家建议 {{ data.adviceStatus }} · 医疗材料 {{ data.materialStatus }} · 计划版本
          {{ data.planVersion }}
        </p>
        <p v-if="data.advice">专家建议 · {{ data.advice }}</p>
      </section>
      <section v-if="data.event" class="care-panel">
        <h3>事件依据</h3>
        <p>
          事件时间 {{ stamp(data.event.alert_time) }} · 核实结论
          {{ data.event.verified_as || '待核实' }}
        </p>
        <p v-if="data.event.handle_note">处置事实 · {{ data.event.handle_note }}</p>
        <p v-if="data.event.handover_note">交接记录 · {{ data.event.handover_note }}</p>
      </section>
      <section v-if="data.canAssign && data.state !== 'ARCHIVED'" class="care-panel">
        <h3>专家跟进</h3>
        <div class="care-tools">
          <el-select v-model="data.expertUser" placeholder="选择关联专家">
            <el-option
              v-for="expert in data.experts"
              :key="expert.id"
              :label="expert.name"
              :value="expert.id"
            />
          </el-select>
          <el-date-picker
            v-model="data.expertDue"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="答复期限"
          />
          <el-button
            type="primary"
            :disabled="!data.expertUser || !data.expertDue"
            @click="action('ASSIGN_EXPERT', { expertUser: data.expertUser, due: data.expertDue })"
            >分配专家</el-button
          >
        </div>
        <el-button v-if="data.adviceStatus === 'PENDING'" @click="action('NO_RESPONSE')"
          >记录专家尚未回复</el-button
        >
      </section>
      <section v-if="data.canMedical" class="care-panel">
        <h3>医疗材料</h3>
        <div v-for="material in data.materials" :key="material.id" class="care-tools">
          <strong>{{ material.institution }}</strong
          >{{ stamp(material.visited) }} · {{ material.kind }}
          <el-tag v-if="material.reviewed_at" type="success">已核对来源</el-tag>
          <el-button
            v-else-if="data.canReviewMaterial"
            size="small"
            @click="reviewMaterial(material.id)"
            >核对来源</el-button
          >
          <el-button link @click="openMaterial(material)">查看原件</el-button>
        </div>
        <div v-if="data.state !== 'ARCHIVED'" class="case-material-form">
          <el-input v-model="materialInstitution" placeholder="医疗机构" maxlength="150" />
          <el-date-picker
            v-model="materialVisited"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="就诊时间"
          />
          <el-select v-model="materialKind"
            ><el-option label="治疗方案" value="TREATMENT" /><el-option
              label="出院记录"
              value="DISCHARGE" /><el-option label="处方材料" value="PRESCRIPTION" /><el-option
              label="其他"
              value="OTHER"
          /></el-select>
          <el-upload
            :auto-upload="false"
            :limit="1"
            :on-change="(file) => (materialFile = file.raw)"
            :on-remove="() => (materialFile = undefined)"
            ><el-button>选择医疗材料</el-button></el-upload
          >
          <el-button type="primary" :disabled="!materialFile" @click="uploadMaterial"
            >登记材料来源</el-button
          >
          <el-button
            v-if="canCoordinate && data.materialStatus === 'PENDING'"
            @click="action('MATERIAL_NONE')"
            >记录暂未取得材料</el-button
          >
        </div>
      </section>
      <section v-if="data.adviceStatus" class="care-panel">
        <h3>专家建议 {{ data.adviceStatus }}</h3>
        <el-input
          v-if="role() === 'expert' && data.adviceStatus === 'PENDING'"
          v-model="note"
          type="textarea"
          placeholder="填写可观察事实、就医建议及照护注意事项"
        />
        <el-button
          v-if="role() === 'expert' && data.adviceStatus === 'PENDING'"
          type="primary"
          :disabled="!note.trim()"
          @click="action('ADVICE')"
          >提交建议复核</el-button
        >
        <div v-if="data.canAssign && data.adviceStatus === 'REVIEW'" class="case-material-form">
          <el-button type="success" @click="action('APPROVE_ADVICE', { adviceId: data.adviceId })"
            >复核通过并发布</el-button
          >
          <el-button @click="action('RETURN_ADVICE', { adviceId: data.adviceId })"
            >退回专家补充</el-button
          >
        </div>
      </section>
      <section v-if="data.canPlan" class="care-panel">
        <h3>协商照护任务</h3>
        <div v-for="task in data.tasks" :key="task.id" class="care-tools">
          第 {{ task.version }} 版 · {{ task.title }} · {{ task.assigneeName || '待确认' }} ·
          {{ stamp(task.due) }} ·
          {{
            task.result ||
            (task.completed
              ? '已完成'
              : task.version !== data.planVersion
                ? '已被替代'
                : task.visit_id
                  ? '已生成上门单 #' + task.visit_id
                  : data.state === 'ACTIVE'
                    ? '待执行'
                    : '未生效')
          }}
          <el-button
            v-if="task.canComplete"
            type="primary"
            size="small"
            @click="action('COMPLETE_TASK', { taskId: task.id })"
            >确认任务完成</el-button
          >
          <el-button
            v-if="task.follow_id"
            link
            @click="$router.push({ path: '/care/alerts', query: { id: data.alertId } })"
            >应急回访</el-button
          >
          <el-button
            v-if="task.visit_id"
            link
            @click="$router.push({ path: '/care/visits', query: { id: task.visit_id } })"
            >打开上门单</el-button
          >
        </div>
        <div v-if="canCoordinate && data.state !== 'ARCHIVED'" class="case-material-form">
          <el-input v-model="taskTitle" placeholder="照护任务" maxlength="255" />
          <el-select v-model="taskKind"
            ><el-option label="电话回访" value="CALL" /><el-option
              label="安排上门"
              value="VISIT" /><el-option label="复评" value="REVIEW"
          /></el-select>
          <el-select v-model="taskAssignee" placeholder="选择责任护工"
            ><el-option
              v-for="person in data.caregivers"
              :key="person.id"
              :label="person.name"
              :value="person.id"
          /></el-select>
          <el-date-picker
            v-model="taskDue"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="截止时间"
          />
          <el-button
            type="primary"
            :disabled="
              !taskTitle.trim() ||
              !taskDue ||
              !taskAssignee ||
              !['RECEIVED', 'NO_RESPONSE'].includes(data.adviceStatus || '')
            "
            @click="
              action('PLAN', {
                version: data.planVersion,
                taskKind,
                title: taskTitle,
                assignee: taskAssignee,
                taskDue,
              })
            "
            >提出照护计划</el-button
          >
        </div>
        <el-button
          v-if="data.canConfirm && data.state === 'PLAN_PENDING'"
          type="primary"
          @click="action('CONFIRM_PLAN', { version: data.planVersion })"
          >确认该计划</el-button
        >
        <el-input
          v-if="data.canConfirm && data.state === 'PLAN_PENDING'"
          v-model="reviewNote"
          placeholder="说明需要调整的内容"
          maxlength="500"
        />
        <el-date-picker
          v-if="data.canConfirm && data.state === 'PLAN_PENDING'"
          v-model="reviewDue"
          type="datetime"
          value-format="YYYY-MM-DDTHH:mm:ss"
          placeholder="约定再联系时间"
        />
        <el-button
          v-if="data.canConfirm && data.state === 'PLAN_PENDING'"
          type="warning"
          :disabled="!reviewNote.trim() || !reviewDue"
          @click="askToReview"
          >提出修改并约定再联系</el-button
        >
        <el-button
          v-if="data.canAssign && data.state === 'PLAN_REVIEW'"
          type="success"
          @click="action('APPROVE_PLAN', { version: data.planVersion })"
          >主管核对并执行</el-button
        >
        <el-button
          v-if="data.canAssign && data.state === 'ACTIVE' && data.materialStatus !== 'PENDING'"
          type="success"
          @click="action('ARCHIVE')"
          >申请归档核对</el-button
        >
      </section>
      <el-button v-if="canCoordinate && data.state === 'ARCHIVED'" @click="action('ADDENDUM')"
        >追加更正说明</el-button
      >
      <section class="care-panel">
        <h3>事件与照护时间线</h3>
        <el-timeline
          ><el-timeline-item
            v-for="(event, index) in data.timeline"
            :key="index"
            :timestamp="stamp(event.created)"
            >{{ event.actor_name }} · {{ event.action }} · {{ event.note }}</el-timeline-item
          ></el-timeline
        >
      </section>
    </template>
    <el-dialog
      v-model="previewVisible"
      title="医疗材料原件"
      width="min(900px,94vw)"
      destroy-on-close
      @close="clearPreview"
    >
      <img
        v-if="previewUrl && previewType.startsWith('image/')"
        :src="previewUrl"
        alt="医疗材料原件"
        style="max-width: 100%; max-height: 75vh"
      />
      <iframe
        v-else-if="previewUrl && previewType === 'application/pdf'"
        :src="previewUrl"
        title="医疗材料原件"
        style="width: 100%; height: 75vh; border: 0"
      />
    </el-dialog>
  </main>
</template>
<style scoped>
.care-case-page {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  overflow-wrap: anywhere;
  gap: 12px;
}
.page-title,
.case-material-form {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.page-title {
  justify-content: space-between;
}
.case-material-form > * {
  min-width: 0;
}
@media (max-width: 768px) {
  .case-material-form {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
