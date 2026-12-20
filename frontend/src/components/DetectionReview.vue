<script setup lang="ts">
import { ref, watch } from 'vue'
import request, { type Result } from '@/utils/request'
const props = defineProps<{ id: string; readonly?: boolean }>()
type Review = { result: string; reason?: string; reviewer: string; reviewedAt: string }
const history = ref<Review[]>([])
const result = ref('')
const reason = ref('')
const busy = ref(false)
async function load() {
  const id = props.id
  const response = await request.get<Result<Review[]>>('/alert/' + id + '/verification')
  if (id === props.id) history.value = response.data.data
}
watch(
  () => props.id,
  () => {
    history.value = []
    reason.value = ''
    result.value = ''
    void load()
  },
  { immediate: true },
)
async function save() {
  busy.value = true
  try {
    await request.post('/alert/' + props.id + '/verification', {
      result: result.value,
      reason: reason.value,
    })
    result.value = ''
    reason.value = ''
    await load()
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section class="detection-review">
    <h4>人工核实记录</h4>
    <template v-if="!readonly">
      <el-radio-group v-model="result"
        ><el-radio value="CONFIRMED">确认跌倒</el-radio
        ><el-radio value="FALSE_ALARM">误报</el-radio></el-radio-group
      >
      <el-input
        v-if="result === 'FALSE_ALARM'"
        v-model="reason"
        maxlength="1000"
        placeholder="请说明误报原因"
      />
      <el-button
        type="primary"
        :disabled="!result || (result === 'FALSE_ALARM' && !reason.trim())"
        :loading="busy"
        @click="save"
        >保存核实记录</el-button
      >
    </template>
    <p v-for="(item, i) in history" :key="i">
      {{ item.reviewedAt }} · {{ item.reviewer }} ·
      {{ item.result === 'FALSE_ALARM' ? '误报 · ' + item.reason : '确认跌倒' }}
    </p>
  </section>
</template>
<style scoped>
.detection-review {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  font-size: 14px;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.detection-review h4 {
  color: #333;
  font-size: 15px;
  font-weight: 600;
}
@media (max-width: 768px) {
  .detection-review .el-button {
    min-height: 42px;
  }
}
</style>
