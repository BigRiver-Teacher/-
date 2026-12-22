<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import ElderPicker from './ElderPicker.vue'
import { alertTypes, createAlert, type AlertCreatePayload } from '@/api/alert'
import { statusText } from '@/utils/statusText'
import { useUserStore } from '@/stores/user'
const props = defineProps<{ fallOnly?: boolean }>()
const user = useUserStore()
const open = ref(false),
  saving = ref(false)
const form = ref<AlertCreatePayload>({ elderName: '' })
const emit = defineEmits(['created'])
function start() {
  form.value = { elderName: '', alertType: 'FALL', level: 'high', description: '', location: '' }
  open.value = true
}
async function submit() {
  if (saving.value) return
  if (!form.value.elderId || !form.value.description?.trim())
    return ElMessage.warning('请选择老人并填写告警描述')
  saving.value = true
  try {
    const { data } = await createAlert(form.value)
    open.value = false
    window.dispatchEvent(new Event('care-changed'))
    emit('created')
    ElMessage.success('已上报告警 #' + data.data)
  } catch {
    /* 请求拦截器展示失败原因，保留填报内容 */
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <el-button
    v-if="['admin', 'staff'].includes(user.userInfo?.role)"
    type="success"
    @click="start"
    >{{ props.fallOnly ? '添加预警' : '人工上报' }}</el-button
  >
  <el-dialog
    v-model="open"
    title="人工上报告警"
    width="min(94vw,520px)"
    append-to-body
    destroy-on-close
    :close-on-click-modal="false"
  >
    <el-form label-width="90px" :disabled="saving">
      <el-form-item label="老人档案" required
        ><ElderPicker v-model="form.elderId" @selected="form.elderName = $event.name"
      /></el-form-item>
      <el-form-item label="类型"
        ><el-select v-model="form.alertType" :disabled="fallOnly"
          ><el-option
            v-for="t in alertTypes"
            :key="t"
            :value="t"
            :label="statusText(t, 'alertType')" /></el-select
      ></el-form-item>
      <el-form-item label="等级"
        ><el-radio-group v-model="form.level"
          ><el-radio v-for="l in ['high', 'medium', 'low']" :key="l" :value="l">{{
            statusText(l, 'alertLevel')
          }}</el-radio></el-radio-group
        ></el-form-item
      >
      <el-form-item label="发生地点"
        ><el-input v-model.trim="form.location" maxlength="100"
      /></el-form-item>
      <el-form-item label="告警描述" required
        ><el-input
          v-model.trim="form.description"
          type="textarea"
          :rows="4"
          maxlength="500"
          show-word-limit
      /></el-form-item>
      <el-alert
        v-if="form.level === 'high'"
        type="warning"
        :closable="false"
        title="启用智慧照护时，紧急告警将进入接警处置流程并通知相关人员。"
      />
    </el-form>
    <template #footer
      ><el-button @click="open = false" :disabled="saving">取消</el-button
      ><el-button type="primary" :loading="saving" @click="submit">确认上报</el-button></template
    >
  </el-dialog>
</template>
