<script setup lang="ts">
import type { VisitPlan } from './requests'
import { computed, reactive, ref } from 'vue'
import { type Resident, post, changed, epoch } from './api'
import { items } from './visit'
const props = defineProps<{ rows: Resident[]; elderId?: number; alertId?: string }>(),
  emit = defineEmits<{ created: [number, number] }>()
const form = reactive({
  elderId: props.elderId,
  starts: '',
  ends: '',
  address: props.rows.find((e) => e.id === props.elderId)?.address || '',
  items: [] as string[],
  precautions: '',
  alertId: props.alertId || '',
})
const elder = computed(() => props.rows.find((e) => e.id === form.elderId)),
  saving = ref(false)
const minutes = computed(() => Math.floor((epoch(form.ends) - epoch(form.starts)) / 60000))
async function save() {
  saving.value = true
  try {
    const id = await post<number>('/care/visits', {
      ...form,
      alertId: form.alertId || null,
    } satisfies VisitPlan)
    changed()
    emit('created', id, form.elderId!)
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
    <el-form-item label="重点注意事项"
      ><el-input type="textarea" v-model="form.precautions" maxlength="1000"
    /></el-form-item>
    <el-form-item label="应急告警编号（普通预约留空）"
      ><el-input v-model="form.alertId" :disabled="!!alertId" /><small v-if="form.alertId"
        >应急上门允许时间冲突，请核对受影响的日常服务。</small
      ></el-form-item
    >
    <div class="plan-actions">
      <el-button
        type="primary"
        :loading="saving"
        :disabled="
          !elder?.primaryName || !form.items.length || !form.address.trim() || !(minutes > 0)
        "
        @click="save"
        >创建预约</el-button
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
@media (max-width: 768px) {
  .visit-plan .el-checkbox {
    min-height: 42px;
    margin-right: 16px;
  }
}
</style>
