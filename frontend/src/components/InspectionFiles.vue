<script setup lang="ts">
import { ref, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import {
  appendInspectionFiles,
  inspectionFile,
  type InspectionRecordVO,
  type InspectionFile,
} from '@/api/space'
const props = defineProps<{ record: InspectionRecordVO }>()
const emit = defineEmits<{ refresh: [] }>()
const groups = [
  { code: 'BEFORE', label: '整改前' },
  { code: 'AFTER', label: '整改后' },
]
const preview = ref('')
const busy = ref(false)
function release() {
  if (preview.value) URL.revokeObjectURL(preview.value)
  preview.value = ''
}
onBeforeUnmount(release)
async function open(file: InspectionFile) {
  const blob = (await inspectionFile(file.id)).data
  if (blob.type !== file.mime) return ElMessage.error('附件不可读或无访问权限')
  release()
  const url = URL.createObjectURL(blob)
  if (file.mime.startsWith('image/')) preview.value = url
  else {
    const a = document.createElement('a')
    a.href = url
    a.download = file.name
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}
async function append(e: Event, phase: string) {
  const input = e.target as HTMLInputElement
  if (!input.files?.length || busy.value) return
  busy.value = true
  try {
    await appendInspectionFiles(props.record.id, phase, Array.from(input.files))
    emit('refresh')
  } finally {
    input.value = ''
    busy.value = false
  }
}
</script>
<template>
  <section class="evidence">
    <div v-for="g in groups" :key="g.code">
      <b>{{ g.label }}</b>
      <el-button
        link
        type="primary"
        v-for="file in record.attachments?.filter((f) => f.phase === g.code)"
        :key="file.id"
        @click="open(file)"
        >{{ file.name }}</el-button
      >
      <label
        ><el-icon><Plus /></el-icon>补传<input
          type="file"
          hidden
          multiple
          accept="image/png,image/jpeg,application/pdf"
          :disabled="busy"
          @change="append($event, g.code)"
      /></label>
    </div>
    <el-image-viewer v-if="preview" teleported :url-list="[preview]" @close="release" />
  </section>
</template>
<style scoped>
.evidence {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(180px, 100%), 1fr));
  width: 100%;
  gap: 10px;
}
.evidence > div {
  display: flex;
  flex-direction: column;
  align-items: start;
  gap: 5px;
  min-width: 0;
  background: var(--el-fill-color-light);
  padding: 10px;
  border-radius: 6px;
}
b {
  font-weight: 600;
}
label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--el-color-primary);
  cursor: pointer;
}
.evidence .el-button {
  margin-left: 0;
  white-space: normal;
  overflow-wrap: anywhere;
  max-width: 100%;
}
@media (max-width: 768px) {
  label,
  .evidence .el-button {
    min-height: 42px;
  }
}
</style>
