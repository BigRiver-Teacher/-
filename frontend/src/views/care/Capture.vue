<script setup lang="ts">
import { nextTick, onBeforeUnmount, onDeactivated, ref } from 'vue'
import { post, requestId } from './api'
const props = defineProps<{
    id: number
    item: string
    taskId?: number
    replaces?: string
    phase?: 'BEFORE' | 'AFTER'
  }>(),
  emit = defineEmits<{ saved: [] }>()
const video = ref<HTMLVideoElement>(),
  visible = ref(false),
  error = ref(''),
  busy = ref(false)
let stream: MediaStream | undefined,
  session = 0
type Ticket = { photoId: string; line: string; caption: string }
const preview = ref(''),
  ticket = ref<Ticket>(),
  reason = ref('')
let upload: FormData | undefined
function release() {
  stream?.getTracks().forEach((t) => t.stop())
  stream = undefined
  if (video.value) video.value.srcObject = null
}
function discard() {
  if (preview.value) URL.revokeObjectURL(preview.value)
  preview.value = ''
  upload = undefined
  ticket.value = undefined
  error.value = ''
}
function stop() {
  ++session
  release()
  discard()
  reason.value = ''
  busy.value = false
  visible.value = false
}
function beforeClose(done: () => void) {
  stop()
  done()
}
onBeforeUnmount(stop)
onDeactivated(stop)
async function start() {
  const n = ++session
  discard()
  visible.value = true
  try {
    if (props.taskId) {
      try {
        await post('/care/photos/prepare', {
          visitId: props.id,
          taskId: props.taskId,
          phase: props.phase,
        })
      } catch {
        if (n === session) {
          stop()
          error.value = '拍摄授权或任务状态已变化，请刷新核实。'
        }
        return
      }
      if (n !== session) return
    }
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
  const n = session
  release()
  busy.value = true
  try {
    const key = requestId()
    const proof = props.taskId
      ? await post<Ticket>('/care/photos/tickets', {
          visitId: props.id,
          taskId: props.taskId,
          phase: props.phase,
          requestId: key,
        })
      : undefined
    if (n !== session) return
    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, 'image/jpeg', 0.85),
    )
    if (n !== session) return
    if (!blob) throw Error()
    upload = new FormData()
    upload.append('file', blob, 'care.jpg')
    upload.append('item', props.item)
    upload.append('visitId', String(props.id))
    if (proof) {
      upload.append('photoId', proof.photoId)
      upload.append('requestId', key)
      ticket.value = proof
    }
    preview.value = URL.createObjectURL(blob)
  } catch {
    if (n === session) {
      stop()
      error.value = '未能生成凭证，请核实授权后重新拍摄。'
    }
  } finally {
    if (n === session) busy.value = false
  }
}
async function confirmUpload() {
  if (!upload || busy.value || (props.replaces && !reason.value.trim())) return
  const n = session
  busy.value = true
  try {
    if (props.replaces) {
      upload.set('replaces', props.replaces)
      upload.set('reason', reason.value.trim())
    }
    await post('/care/photos', upload)
    if (n === session) {
      stop()
      emit('saved')
    }
  } catch {
    if (n === session) error.value = '待上传，尚未确认保存。网络恢复后可重试，凭据过期请重拍。'
  } finally {
    if (n === session) busy.value = false
  }
}
</script>
<template>
  <el-button type="primary" plain icon="Camera" @click="start">
    {{
      replaces
        ? '替换照片'
        : phase === 'BEFORE'
          ? '拍劳动前照'
          : phase === 'AFTER'
            ? '拍劳动后照'
            : '现场拍摄'
    }}
  </el-button>
  <p v-if="error && !visible" role="status">{{ error }}</p>
  <el-dialog
    v-model="visible"
    class="care-overlay"
    title="仅拍摄服务内容"
    width="420px"
    :before-close="beforeClose"
    :close-on-click-modal="false"
    ><p>避免拍摄面部、卧室、卫生间等隐私画面。</p>
    <template v-if="preview">
      <img
        :src="preview"
        alt="待上传照片"
        style="display: block; width: 100%; max-height: 40vh; object-fit: contain"
      />
      <div
        v-if="ticket"
        style="background: #0f2c37; color: white; padding: 8px; overflow-wrap: anywhere"
      >
        {{ ticket.line }}<br />{{ ticket.caption }}
      </div>
      <el-input v-if="replaces" v-model="reason" maxlength="500" placeholder="填写替换原因" />
      <p role="status">{{ error || '待上传，请核对内容和拍摄范围。' }}</p>
    </template>
    <video v-else ref="video" muted playsinline autoplay style="width: 100%; max-height: 46vh" />
    <template #footer>
      <el-button @click="stop">取消</el-button>
      <el-button v-if="preview" :disabled="busy" @click="start">重拍</el-button>
      <el-button
        v-if="preview"
        type="primary"
        :loading="busy"
        :disabled="!!replaces && !reason.trim()"
        @click="confirmUpload"
        >{{ error ? '重试上传' : '确认上传' }}</el-button
      >
      <el-button v-else type="primary" :loading="busy" @click="shoot">拍照</el-button>
    </template>
  </el-dialog>
</template>
