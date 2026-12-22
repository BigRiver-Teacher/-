<script setup lang="ts">
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import { selectedIds, type ReportRow } from '@/utils/reportRows'
const props = defineProps<{
  kind: string
  rows?: ReportRow[]
  selected?: (string | number)[]
  schedule?: Record<string, unknown>
  consults?: ReportRow[]
  selectedConsults?: (string | number)[]
  link?: boolean
}>()
const busy = ref(false)
const count = computed(() => (props.selected?.length || 0) + (props.selectedConsults?.length || 0))
async function reason(blob: Blob) {
  try {
    return JSON.parse(await blob.text()).message || '生成文件失败'
  } catch {
    return '返回的文件无效，请刷新后重试'
  }
}
async function download() {
  if (busy.value) return
  busy.value = true
  try {
    const onlySelected = count.value > 0
    const ids = props.schedule
      ? props.selected
      : onlySelected && !props.selected?.length
        ? []
        : selectedIds(props.rows || [], props.selected)
    const consultIds = props.consults
      ? onlySelected && !props.selectedConsults?.length
        ? []
        : selectedIds(props.consults, props.selectedConsults)
      : undefined
    if (!props.schedule && !ids?.length && !consultIds?.length)
      throw new Error('当前条件下没有可导出的记录')
    const result = await request.post(
      '/reports/' + props.kind,
      { ids, consultIds, schedule: props.schedule },
      { responseType: 'blob', timeout: 180000 },
    )
    const blob = result.data as Blob
    const pdf = ['expert', 'plan'].includes(props.kind)
    const signature = await blob.slice(0, 4).text()
    if (!blob.size || !(pdf ? signature === '%PDF' : signature.startsWith('PK')))
      throw new Error(await reason(blob))
    const header = result.headers['content-disposition'] || ''
    const file = header.match(/filename\*=UTF-8''([^;]+)/i)
    const a = document.createElement('a')
    a.download = file
      ? decodeURIComponent(file[1])
      : '报表_' + Date.now() + (pdf ? '.pdf' : '.xlsx')
    a.href = URL.createObjectURL(blob)
    document.body.append(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(a.href), 30000)
    ElMessage.success('文件已生成，已开始下载')
  } catch (error: any) {
    const data = error.response?.data
    ElMessage.error(data instanceof Blob ? await reason(data) : error.message || '导出失败')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <el-button
    :type="link ? 'primary' : 'success'"
    :link="link"
    :plain="!link"
    :loading="busy"
    icon="Download"
    @click="download"
  >
    <slot>导出</slot>{{ count ? '（已选 ' + count + '）' : '' }}
  </el-button>
</template>
