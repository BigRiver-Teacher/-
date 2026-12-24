<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, onDeactivated, onActivated, watch } from 'vue'
import request from '@/utils/request'
const props = defineProps<{ id: number | string }>()
const url = ref(''),
  error = ref(false)
let version = 0
function release() {
  version++
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
}
async function load() {
  release()
  error.value = false
  const n = version
  try {
    const result = await request.get<Blob>('/care/photos/' + props.id, { responseType: 'blob' })
    if (n !== version) return
    if (!result.data.type.startsWith('image/')) throw Error()
    url.value = URL.createObjectURL(result.data)
  } catch {
    if (n === version) error.value = true
  }
}
let active = false
function start() {
  if (active) return
  active = true
  window.addEventListener('focus', load)
  if (!url.value && version > 1) void load()
}
function stop() {
  active = false
  window.removeEventListener('focus', load)
  release()
}
onMounted(start)
onActivated(start)
onBeforeUnmount(stop)
onDeactivated(stop)
watch(() => props.id, load, { immediate: true })
</script>
<template>
  <el-image
    v-if="url"
    alt="服务记录照片"
    style="width: 108px; height: 90px; border-radius: 8px"
    fit="cover"
    :src="url"
    :preview-src-list="[url]"
    preview-teleported
  /><small v-else-if="error">照片不可访问</small>
</template>
