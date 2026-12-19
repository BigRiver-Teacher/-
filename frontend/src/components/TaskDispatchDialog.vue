<template>
  <el-dialog
    :model-value="modelValue"
    title="下发今日任务"
    width="560px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <el-form label-width="96px">
      <el-form-item label="承办陪护" required>
        <el-select v-model="form.handlerId" filterable placeholder="选择陪护人员" style="width: 100%">
          <el-option
            v-for="c in caregivers"
            :key="c.id"
            :label="`${c.name}（${c.community || '未分配社区'}）`"
            :value="c.userId"
            :disabled="!c.userId"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="服务老人">
        <el-select v-model="form.elderId" filterable clearable placeholder="可选，关联到具体老人" style="width: 100%">
          <el-option v-for="e in elders" :key="e.id" :label="e.name" :value="Number(e.id)" />
        </el-select>
      </el-form-item>
      <el-row :gutter="12">
        <el-col :span="12">
          <el-form-item label="任务类型">
            <el-select v-model="form.taskType" style="width: 100%">
              <el-option v-for="t in TASK_TYPES" :key="t.value" :label="t.label" :value="t.value" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="优先级">
            <el-select v-model="form.priority" style="width: 100%">
              <el-option label="紧急" value="urgent" />
              <el-option label="重要" value="important" />
              <el-option label="普通" value="normal" />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="任务内容" required>
        <el-input v-model="form.content" type="textarea" :rows="2" placeholder="例如：上午为张建国测量血压并记录" />
      </el-form-item>
      <el-row :gutter="12">
        <el-col :span="12">
          <el-form-item label="执行时间">
            <el-date-picker
              v-model="form.taskDate"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm:ss"
              style="width: 100%"
            />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="执行地点">
            <el-input v-model="form.location" placeholder="选填，如 3 栋 502" />
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item label="备注">
        <el-input v-model="form.note" type="textarea" :rows="2" placeholder="选填" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">确认下发</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getCaregiverList } from '@/api/caregiver'
import { getElderList } from '@/api/elder'
import { createScheduleTask } from '@/api/schedule'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void; (e: 'success'): void }>()

const TASK_TYPES = [
  { label: '健康检查', value: 'HEALTH_CHECK' },
  { label: '环境巡检', value: 'ENV_INSPECT' },
  { label: '康复训练', value: 'REHAB_TRAINING' },
  { label: '用药提醒', value: 'MEDICATION' },
  { label: '日常巡视', value: 'DAILY_VISIT' },
  { label: '营养餐', value: 'NUTRITION' },
  { label: '心理关怀', value: 'PSYCHOLOGY' },
]

const caregivers = ref<Array<any>>([])
const elders = ref<Array<any>>([])
const submitting = ref(false)

const defaultTime = () => {
  const d = new Date()
  d.setMinutes(d.getMinutes() + 30, 0, 0)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:00`
}

const form = ref({
  handlerId: null as number | null,
  elderId: null as number | null,
  taskType: 'HEALTH_CHECK',
  priority: 'important',
  content: '',
  taskDate: defaultTime(),
  location: '',
  note: '',
})

async function loadOptions() {
  try {
    const [cg, el] = await Promise.all([getCaregiverList({ page: 1, size: 100 }), getElderList({ page: 1, size: 200 })])
    caregivers.value = cg.data.data?.list || []
    elders.value = el.data.data?.list || []
  } catch {
    caregivers.value = []
    elders.value = []
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      form.value = {
        handlerId: null,
        elderId: null,
        taskType: 'HEALTH_CHECK',
        priority: 'important',
        content: '',
        taskDate: defaultTime(),
        location: '',
        note: '',
      }
      loadOptions()
    }
  },
)

async function submit() {
  const f = form.value
  if (!f.handlerId) {
    ElMessage.warning('请选择承办陪护')
    return
  }
  if (!f.content.trim()) {
    ElMessage.warning('请填写任务内容')
    return
  }
  const cg = caregivers.value.find((c) => Number(c.userId) === Number(f.handlerId))
  const elder = elders.value.find((e) => Number(e.id) === Number(f.elderId))
  submitting.value = true
  try {
    await createScheduleTask({
      taskType: f.taskType,
      elderId: f.elderId,
      elderName: elder?.name,
      location: f.location,
      priority: f.priority,
      content: f.content.trim(),
      taskDate: f.taskDate,
      handlerId: f.handlerId,
      handler: cg?.name,
      note: f.note,
    })
    ElMessage.success(`任务已下发给 ${cg?.name || '陪护'}`)
    emit('update:modelValue', false)
    emit('success')
  } catch (e: any) {
    ElMessage.error(e?.message || '下发失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}
</script>
