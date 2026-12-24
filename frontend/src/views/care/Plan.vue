<script setup lang="ts">
import type { VisitPlan } from './requests'
import { computed, reactive, ref, watch } from 'vue'
import { type Resident, post, changed, epoch, requestId, stamp } from './api'
import { items } from './visit'
const props = defineProps<{ rows: Resident[]; elderId?: number; alertId?: string }>(),
  emit = defineEmits<{ created: [number, number] }>()
const form = reactive({
  elderId: props.elderId,
  starts: '',
  ends: '',
  address: props.rows.find((e) => e.id === props.elderId)?.address || '',
  items: [] as string[],
  tasks: ['客厅拖地', '厨房台面'],
  precautions: '',
  alertId: props.alertId || '',
})
const elder = computed(() => props.rows.find((e) => e.id === form.elderId)),
  saving = ref(false)
const minutes = computed(() =>
  form.ends && form.starts ? Math.floor((epoch(form.ends) - epoch(form.starts)) / 60000) : 0,
)
function addTask() {
  if (form.tasks.length < 30) form.tasks.push('')
}
function removeTask(index: number) {
  if (form.tasks.length > 1) form.tasks.splice(index, 1)
}
type Preview = {
  starts: string
  blocked: boolean
  message: string
  options: { caregiver_id: number; name: string; scheduled: boolean }[]
}
const count = ref(1),
  interval = ref(1),
  caregiver = ref<number>(),
  preview = ref<Preview[]>([])
const token = ref(requestId())
function shift(value: string, days: number) {
  return new Date(Date.parse(value + 'Z') + days * 86400000).toISOString().slice(0, 19)
}
const plans = computed<VisitPlan[]>(() => {
  if (!form.elderId || !form.starts || !form.ends || !(minutes.value > 0)) return []
  const total = form.alertId ? 1 : count.value
  if (!Number.isInteger(total) || total < 1 || total > 62) return []
  return Array.from({ length: total }, (_, i) => ({
    ...form,
    elderId: form.elderId!,
    starts: shift(form.starts, i * interval.value),
    ends: shift(form.ends, i * interval.value),
    caregiverId: caregiver.value || null,
    alertId: form.alertId || null,
    tasks: form.items.includes('CLEAN') ? form.tasks.map((x) => x.trim()) : null,
  }))
})
const options = ref<Preview['options']>([])
watch(
  () => [form.elderId, form.starts, form.ends, count.value, interval.value],
  () => {
    options.value = []
    caregiver.value = undefined
  },
  { flush: 'sync' },
)
watch(
  plans,
  () => {
    preview.value = []
    token.value = requestId()
  },
  { deep: true, flush: 'sync' },
)
const valid = computed(
  () =>
    plans.value.length > 0 &&
    form.items.length &&
    form.address.trim() &&
    (!form.items.includes('CLEAN') || form.tasks.every((t) => t.trim())),
)
async function check() {
  if (!valid.value || saving.value) return
  const current = token.value
  saving.value = true
  try {
    const rows = await post<Preview[]>('/care/visits/preview', { plans: plans.value })
    if (current !== token.value) return
    preview.value = rows
    options.value = rows[0].options.filter((o) =>
      rows.every((r) => r.options.some((x) => x.caregiver_id === o.caregiver_id)),
    )
  } finally {
    saving.value = false
  }
}
async function save() {
  if (
    saving.value ||
    !valid.value ||
    preview.value.length !== plans.value.length ||
    preview.value.some((r) => r.blocked)
  )
    return
  saving.value = true
  const elderId = form.elderId!,
    key = token.value
  try {
    const id =
      plans.value.length === 1
        ? await post<number>('/care/visits', { ...plans.value[0], requestId: key })
        : (await post<number[]>('/care/visits/batch', { plans: plans.value, requestId: key }))[0]
    changed()
    emit('created', id, elderId)
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <el-form class="visit-plan" label-position="top">
    <el-form-item label="服务对象"
      ><el-select
        filterable
        v-model="form.elderId"
        :disabled="!!alertId"
        @change="form.address = elder?.address || ''"
        ><el-option
          v-for="r in rows"
          :key="r.id"
          :label="r.name + ' · #' + r.id"
          :value="r.id" /></el-select
    ></el-form-item>
    <el-form-item label="主责护工"
      ><strong>{{ elder?.primaryName || '未指定' }}</strong>
      <el-button
        v-if="elder && !elder.primaryName"
        type="primary"
        link
        @click="$router.push({ path: '/care/primary', query: { id: elder.id } })"
        >先指定主责</el-button
      ></el-form-item
    >
    <el-form-item label="服务地址"
      ><el-input v-model="form.address" maxlength="500"
    /></el-form-item>
    <el-form-item label="开始时间（北京时间）"
      ><el-date-picker type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" v-model="form.starts"
    /></el-form-item>
    <el-form-item label="结束时间"
      ><el-date-picker
        type="datetime"
        value-format="YYYY-MM-DDTHH:mm:ss"
        v-model="form.ends"
      /><span v-if="minutes > 0">计划 {{ minutes }} 分钟</span></el-form-item
    >
    <el-form-item label="计划项目"
      ><el-checkbox-group v-model="form.items"
        ><el-checkbox v-for="(name, k) in items" :value="k" :key="k">{{
          name
        }}</el-checkbox></el-checkbox-group
      ></el-form-item
    >
    <el-form-item v-if="form.items.includes('CLEAN')" label="具体家务项目">
      <div class="task-plan-list">
        <div v-for="(task, index) in form.tasks" :key="index" class="care-tools">
          <el-input
            v-model="form.tasks[index]"
            :placeholder="'家务项目 ' + (index + 1)"
            maxlength="80"
          />
          <el-button
            v-if="form.tasks.length > 1"
            aria-label="删除家务项目"
            @click="removeTask(index)"
            >删除</el-button
          >
        </div>
        <el-button v-if="form.tasks.length < 30" plain @click="addTask">增加家务项目</el-button>
      </div>
    </el-form-item>
    <el-form-item label="重点注意事项"
      ><el-input type="textarea" v-model="form.precautions" maxlength="1000"
    /></el-form-item>
    <el-form-item label="应急告警编号（普通预约留空）"
      ><el-input v-model="form.alertId" :disabled="!!alertId" /><small v-if="form.alertId"
        >应急上门允许时间冲突，请核对受影响的日常服务。</small
      ></el-form-item
    >
    <el-form-item v-if="!form.alertId" label="预约次数（含首次）">
      <el-input-number v-model="count" :min="1" :max="62" step-strictly />
      <el-radio-group v-if="count > 1" v-model="interval"
        ><el-radio :value="1">每天</el-radio
        ><el-radio :value="7">每周同一天</el-radio></el-radio-group
      >
    </el-form-item>
    <el-form-item v-if="options.length" label="执行护工（更改后请重新预览）">
      <el-select v-model="caregiver" clearable placeholder="默认主责护工">
        <el-option
          v-for="o in options"
          :key="o.caregiver_id"
          :value="o.caregiver_id"
          :label="o.name + ' · #' + o.caregiver_id"
        />
      </el-select>
    </el-form-item>
    <div v-for="row in preview" :key="row.starts">
      <el-tag :type="row.blocked ? 'danger' : 'info'">{{ row.message }}</el-tag>
      {{ stamp(row.starts) }}
    </div>
    <div class="plan-actions">
      <el-button :loading="saving" :disabled="!valid" @click="check">预览冲突</el-button>
      <el-button
        type="primary"
        :loading="saving"
        :disabled="!valid || !preview.length || preview.some((r) => r.blocked)"
        @click="save"
        >创建预约{{ plans.length > 1 ? ' × ' + plans.length : '' }}</el-button
      >
    </div></el-form
  >
</template>
<style scoped>
.visit-plan :deep(.el-date-editor.el-input) {
  width: 100%;
}
.plan-actions {
  display: flex;
  justify-content: flex-end;
}
.task-plan-list {
  display: grid;
  width: 100%;
  gap: 8px;
}
@media (max-width: 768px) {
  .visit-plan .el-checkbox {
    min-height: 42px;
    margin-right: 16px;
  }
}
</style>
