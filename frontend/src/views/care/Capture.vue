<script setup lang="ts">
import { nextTick, onBeforeUnmount, onDeactivated, ref } from 'vue'
import { post } from './api'
const props = defineProps<{ id: number; item: string }>(),
  emit = defineEmits<{ saved: [] }>()
const video = ref<HTMLVideoElement>(),
  visible = ref(false),
  error = ref(''),
  busy = ref(false)
let stream: MediaStream | undefined,
  session = 0
function stop() {
  session++
  stream?.getTracks().forEach((t) => t.stop())
  stream = undefined
  visible.value = false
}
onBeforeUnmount(stop)
onDeactivated(stop)
async function start() {
  const n = ++session
  error.value = ''
  visible.value = true
  try {
    if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) throw Error()
    const media = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: 'environment' } },
      audio: false,
    })
    if (session !== n) {
      media.getTracks().forEach((t) => t.stop())
      return
    }
    stream = media
    await nextTick()
    if (video.value) {
      video.value.srcObject = stream
      await video.value.play()
    }
  } catch {
    if (n === session) {
      stop()
      error.value = '无法使用相机，请检查 HTTPS 和相机权限。仍可继续提交文字。'
    }
  }
}
async function shoot() {
  const v = video.value
  if (!v?.videoWidth || busy.value) return
  const canvas = document.createElement('canvas'),
    scale = Math.min(1, 1600 / Math.max(v.videoWidth, v.videoHeight))
  canvas.width = v.videoWidth * scale
  canvas.height = v.videoHeight * scale
  canvas.getContext('2d')!.drawImage(v, 0, 0, canvas.width, canvas.height)
  busy.value = true
  try {
    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, 'image/jpeg', 0.85),
    )
    if (!blob) return
    const form = new FormData()
    form.append('file', blob, 'care.jpg')
    form.append('item', props.item)
    form.append('visitId', String(props.id))
    await post('/care/photos', form)
    emit('saved')
  } finally {
    busy.value = false
    stop()
  }
}
</script>
<template>
  <el-button type="primary" plain icon="Camera" @click="start">现场拍摄</el-button>
  <p v-if="error" role="status">{{ error }}</p>
  <el-dialog
    v-model="visible"
    class="care-overlay"
    title="仅拍摄服务内容"
    width="420px"
    @close="stop"
    :close-on-click-modal="false"
    ><p>避免拍摄面部、卧室、卫生间等隐私画面。</p>
    <video
      ref="video"
      muted
      playsinline
      autoplay
      style="width: 100%; margin-top: 12px; max-height: 46vh"
    /><template #footer
      ><el-button @click="stop">取消</el-button>
      <el-button type="primary" :loading="busy" @click="shoot">拍照并保存</el-button></template
    ></el-dialog
  >
</template>
