<template>
  <div class="actions">
    <el-button
      v-for="action in actions[status]"
      :key="action"
      size="small"
      :disabled="busy"
      :type="
        ['delete', 'terminate'].includes(action)
          ? 'danger'
          : action === 'pause'
            ? 'warning'
            : 'primary'
      "
      link
      @click="emit('action', action)"
      >{{ labels[action] }}</el-button
    >
  </div>
</template>

<script setup lang="ts">
defineProps<{ status: string; busy: boolean }>()
const labels = {
  edit: '编辑',
  submit: '提交审核',
  delete: '删除',
  review: '审核',
  start: '开始执行',
  pause: '暂停',
  resume: '恢复执行',
  add: '添加执行记录',
  complete: '完成',
  terminate: '终止',
}
type Action = keyof typeof labels
const emit = defineEmits<{ action: [action: Action] }>()
const actions: Record<string, Action[]> = {
  draft: ['edit', 'submit', 'delete'],
  pending: ['review'],
  approved: ['start', 'terminate'],
  ongoing: ['add', 'pause', 'complete', 'terminate'],
  paused: ['resume', 'terminate'],
}
</script>

<style scoped>
.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.actions .el-button {
  margin: 0;
}
</style>
