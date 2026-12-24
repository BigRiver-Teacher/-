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
  nativeInput = ref<HTMLInputElement>(),
  visible = ref(false),
  error = ref(''),
  busy = ref(false),
  videoReady = ref(false)
const streamAvailable = window.isSecureContext && !!navigator.mediaDevices?.getUserMedia
const preferNative = window.matchMedia('(pointer: coarse)').matches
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
  videoReady.value = false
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
  release()
  discard()
  visible.value = true
  busy.value = true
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
    if (streamAvailable && !preferNative) await startPreview(n)
  } finally {
    if (n === session) busy.value = false
  }
}
async function startPreview(n: number) {
  try {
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
      if (n === session) videoReady.value = true
    }
  } catch {
    if (n === session) {
      release()
      error.value = '无法使用相机取景。请打开系统相机，或检查相机权限后重试。'
    }
  }
}
function retryPreview() {
  if (!streamAvailable || busy.value) return
  error.value = ''
  const n = session
  busy.value = true
  void startPreview(n).finally(() => { if (n === session) busy.value = false })
}
function openNativeCamera() {
  if (nativeInput.value && !busy.value) {
    nativeInput.value.value = ''
    nativeInput.value.click()
  }
}
async function nativePhotoSelected(event: Event) {
  const file = (event.currentTarget as HTMLInputElement).files?.[0]
  if (!file || busy.value || !visible.value) return
  const n = session
  const url = URL.createObjectURL(file)
  const img = new Image()
  busy.value = true
  error.value = ''
  try {
    img.src = url
    await img.decode()
    if (n === session) await preparePhoto(img, img.naturalWidth, img.naturalHeight)
  } catch {
    if (n === session) error.value = '无法读取这张照片，请使用手机相机重新拍摄。'
  } finally {
    URL.revokeObjectURL(url)
    if (n === session) busy.value = false
  }
}
function shoot() {
  const v = video.value
  if (v?.videoWidth && !busy.value) void preparePhoto(v, v.videoWidth, v.videoHeight)
}
async function preparePhoto(source: CanvasImageSource, width: number, height: number) {
  const scale = Math.min(1, 1600 / Math.max(width, height))
  const scaledWidth = Math.round(width * scale)
  const scaledHeight = Math.round(height * scale)
  if (props.taskId && (Math.min(scaledWidth, scaledHeight) < 96 || scaledHeight / scaledWidth > 5.12)) {
    error.value = '照片尺寸不符合凭证要求，请使用相机重新拍摄完整画面。'
    return
  }
  const n = session
  busy.value = true
  error.value = ''
  try {
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, scaledWidth)
    canvas.height = Math.max(1, scaledHeight)
    const context = canvas.getContext('2d', { alpha: false })
    if (!context) throw new Error('无法处理照片')
    context.drawImage(source, 0, 0, canvas.width, canvas.height)
    release()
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
      discard()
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
    width="min(460px, 92vw)"
    :before-close="beforeClose"
    :close-on-click-modal="false"
    ><p>请将镜头对准服务区域，避开面部和个人物品。</p>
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
    <template v-else>
      <video v-show="videoReady" ref="video" muted playsinline autoplay style="width: 100%; max-height: 46vh" />
      <input ref="nativeInput" type="file" accept="image/*" capture="environment" hidden @change="nativePhotoSelected" />
      <p v-if="error" role="status">{{ error }}</p>
      <p v-else-if="!videoReady && !busy">打开系统相机拍照，返回后可先预览再上传。</p>
    </template>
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
      <template v-else>
        <el-button v-if="streamAvailable && !videoReady" :disabled="busy" @click="retryPreview">网页取景</el-button>
        <el-button :type="videoReady ? 'default' : 'primary'" :loading="busy" @click="openNativeCamera">打开系统相机</el-button>
        <el-button v-if="videoReady" type="primary" :loading="busy" @click="shoot">拍照</el-button>
      </template>
    </template>
  </el-dialog>
</template>
