<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { post, requestId } from '../care/api'
import type { ResidentVoiceRequest } from '../care/requests'
import request from '@/utils/request'
import pcmUrl from './residentPcm.js?url'
import promptAudio from './xiaoxi-prompt.mp3?url'
import receiptAudio from './xiaoxi-receipt.mp3?url'
import dispatchAudio from './xiaoxi-dispatch.mp3?url'

type Mode = 'off' | 'arming' | 'wake' | 'speech' | 'working'
type Receipt = { id?: string; alertId?: string; taskId?: string; kind: string; linked?: string }
type BrowserRecognition = {
  processLocally: boolean; lang: string; maxAlternatives: number
  onresult: ((event: {results: ArrayLike<ArrayLike<{transcript: string}>>}) => void) | null
  onerror: (() => void) | null; onend: (() => void) | null
  start: () => void; abort: () => void
}
type BrowserCtor = (new () => BrowserRecognition) & {
  available?: (options: {langs:string[];processLocally:boolean}) => Promise<string>
}
const props = defineProps<{ dispatch?: { id?: string; accepted_by?: string; eta?: string; arrived_at?: string }; etaText?: string }>()
const emit = defineEmits<{ saved: [Receipt] }>()
const mode = ref<Mode>('off')
const status = ref('开启守护后，保持页面在前台。')
const heard = ref('')
const pending = ref<ResidentVoiceRequest>()
const pausedAudio = ref(false)
const unavailableAudio = ref('')
const outputActive = ref(false)
const audioFiles = [promptAudio, receiptAudio, dispatchAudio]
type Playback = {
  context: AudioContext
  controller: AbortController
  buffers: Map<string, Promise<AudioBuffer | undefined>>
}
let playback: Playback | undefined
let stream: MediaStream | undefined
let context: AudioContext | undefined
let source: MediaStreamAudioSourceNode | undefined
let worklet: AudioWorkletNode | undefined
let recognition: BrowserRecognition | undefined
let generation = 0
let guard = false
let chunks: Int16Array[] = []
let chunkCount = 0
let checking = false
let recognizedAlert: string | undefined
let lastAnnouncement = ''
let cancelSpeech: (() => void) | undefined
let timer: ReturnType<typeof setTimeout> | undefined
const ctor = () => {
  const w = window as unknown as { SpeechRecognition?: BrowserCtor; webkitSpeechRecognition?: BrowserCtor }
  return w.SpeechRecognition || w.webkitSpeechRecognition
}
function release() {
  if (timer) clearTimeout(timer)
  timer = undefined
  worklet?.disconnect(); source?.disconnect()
  worklet = undefined; source = undefined
  stream?.getTracks().forEach(t => t.stop())
  stream = undefined
  if (context) void context.close().catch(() => {})
  context = undefined
  const session = recognition
  recognition = undefined
  if (session) { session.onend = null; session.onerror = null; session.onresult = null; session.abort() }
  chunks = []
  chunkCount = 0
  checking = false
}
function stop(message = '守护已停止') {
  ++generation
  guard = false
  release()
  cancelSpeech?.()
  playback?.controller.abort()
  if (playback) void playback.context.close().catch(() => {})
  playback = undefined
  outputActive.value = false
  unavailableAudio.value = ''
  recognizedAlert = undefined
  mode.value = 'off'
  status.value = message
}
function unlockPlayback() {
  try {
    const output = new AudioContext()
    const controller = new AbortController()
    playback = { context: output, controller, buffers: new Map() }
    outputActive.value = true
    // Start resume in the click handler, before checking the server or asking for the microphone.
    void output.resume().catch(() => {})
    for (const url of audioFiles) {
      playback.buffers.set(url, fetch(url, { signal: controller.signal })
        .then(response => {
          if (!response.ok) throw new Error('audio unavailable')
          return response.arrayBuffer()
        })
        .then(bytes => output.decodeAudioData(bytes))
        .catch(() => undefined))
    }
  } catch {
    // Keep text and recognition usable if audio output is unsupported.
  }
}
function speak(url: string, manual = false) {
  cancelSpeech?.()
  return new Promise<void>((resolve) => {
    pausedAudio.value = true
    unavailableAudio.value = ''
    stream?.getAudioTracks().forEach(t => { t.enabled = false })
    chunks = []
    chunkCount = 0
    let node: AudioBufferSourceNode | undefined
    let audio: HTMLAudioElement | undefined
    let done = false
    const timeout = setTimeout(() => finish('failed'), 6500)
    function finish(outcome: 'ended' | 'failed' | 'cancelled') {
      if (done) return
      done = true
      clearTimeout(timeout)
      cancelSpeech = undefined
      if (node) {
        node.onended = null
        if (outcome !== 'ended') node.stop()
        node.disconnect()
      }
      if (audio) {
        audio.onended = null
        audio.onerror = null
        audio.pause()
        audio.removeAttribute('src')
      }
      if (outcome === 'failed') unavailableAudio.value = url
      pausedAudio.value = false
      stream?.getAudioTracks().forEach(t => { t.enabled = true })
      resolve()
    }
    cancelSpeech = () => finish('cancelled')
    if (manual) {
      // HTML media playback gets its own explicit click if Web Audio was blocked.
      try {
        audio = new Audio(url)
        audio.onended = () => finish('ended')
        audio.onerror = () => finish('failed')
        void audio.play().catch(() => finish('failed'))
      } catch { finish('failed') }
      return
    }
    const output = playback
    if (!output) { finish('failed'); return }
    void (async () => {
      const buffer = await output.buffers.get(url)
      if (done) return
      if (!buffer || playback !== output || output.context.state !== 'running') {
        finish('failed')
        return
      }
      const next = output.context.createBufferSource()
      next.buffer = buffer
      next.connect(output.context.destination)
      next.onended = () => finish('ended')
      next.start()
      node = next
    })().catch(() => finish('failed'))
  })
}
function pcm() {
  const output = new Int16Array(chunks.reduce((sum, part) => sum + part.length, 0))
  let offset = 0
  for (const part of chunks) { output.set(part, offset); offset += part.length }
  return output.buffer
}
async function recognize<T>(mode: 'wake' | 'speech', audio: ArrayBuffer): Promise<T> {
  return (await request.post('/resident/voice/audio/' + mode, audio, {
    headers: { 'Content-Type': 'application/octet-stream' },
  })).data.data
}
function startCommand() {
  chunks = []
  chunkCount = 0
  mode.value = 'speech'
  status.value = '我在，请您说。录音最多 6 秒。'
  timer = setTimeout(() => { void finishCommand() }, 6000)
}
function resumeGuard(n: number, message: string) {
  if (n !== generation) return
  chunks = []
  chunkCount = 0
  if (guard && stream) { mode.value = 'wake'; status.value = message + ' · 正在等待“小夕小夕”' }
  else { release(); mode.value = 'off'; status.value = message }
}
async function submit(text: string, n: number) {
  const clean = text.trim().slice(0, 240)
  if (!clean || n !== generation) { resumeGuard(n, '没有听清，请重试或点击紧急求助'); return }
  heard.value = clean
  if (!pending.value || pending.value.text !== clean) pending.value = { requestId: requestId(), text: clean }
  await retry(n)
}
async function retry(n = generation) {
  if (!pending.value) return
  mode.value = 'working'
  try {
    const result = await post<Receipt>('/resident/voice', pending.value)
    if (n !== generation) return
    pending.value = undefined
    if (result.kind === 'UNCLEAR') { resumeGuard(n, '没有听清您的需求，请重试或点击紧急求助'); return }
    if (!result.id) throw new Error('missing receipt')
    recognizedAlert = result.alertId || recognizedAlert
    const message = result.kind === 'URGENT'
      ? (result.linked === 'true' ? '语音求助已补充到当前告警。情况紧急，请立即拨打120。' : '平台已收到语音求助，正在联系值班人员。情况紧急，请立即拨打120。')
      : result.kind === 'HEALTH'
        ? '平台已收到不适反馈，已登记人工核实任务。'
        : '平台已收到生活服务请求，等待安排。'
    status.value = message
    emit('saved', result)
    await speak(receiptAudio)
    resumeGuard(n, message)
  } catch {
    if (n === generation) resumeGuard(n, '尚未收到平台回执，请重试提交，或点击紧急求助')
  }
}
function retryFromClick() {
  if (!playback) unlockPlayback()
  void retry()
}
async function finishCommand() {
  if (mode.value !== 'speech' || !stream) return
  if (timer) clearTimeout(timer)
  const n = generation
  const audio = pcm()
  if (audio.byteLength < 3200) { resumeGuard(n,'录音太短，请重试'); return }
  mode.value = 'working'
  status.value = '正在离线识别…'
  try {
    const result = await recognize<{text:string}>('speech', audio)
    await submit(result.text, n)
  } catch {
    if (n === generation) stop('本地识别失败，请重试或点击紧急求助')
  }
}
async function checkWake(n: number) {
  checking = true
  try {
    const result = await recognize<{woke:boolean}>('wake', pcm())
    if (!result.woke || n !== generation || mode.value !== 'wake' || pausedAudio.value) return
    mode.value = 'working'
    status.value = '我在，请您说'
    await speak(promptAudio)
    if (n === generation) startCommand()
  } catch {
    if (n === generation) stop('守护已停止，本地识别不可用')
  } finally {
    if (n === generation) checking = false
  }
}
async function manualBrowser(n: number) {
  const engine = ctor()
  if (!engine?.available || await engine.available({langs:['zh-CN'],processLocally:true}) !== 'available')
    throw new Error('local Chinese pack missing')
  if (n !== generation) return
  const instance = new engine()
  if (!('processLocally' in instance)) throw new Error('offline recognition unavailable')
  recognition = instance
  instance.processLocally = true
  instance.lang = 'zh-CN'
  instance.maxAlternatives = 1
  mode.value = 'speech'
  status.value = '请说话，浏览器正在本地识别'
  timer = setTimeout(() => { if (n === generation && mode.value === 'speech') stop('录音已超时，请重试') }, 7000)
  instance.onresult = event => {
    instance.onend = null
    instance.onerror = null
    recognition = undefined
    instance.abort()
    void submit(event.results[0]?.[0]?.transcript || '', n)
  }
  instance.onerror = () => { if(n === generation) stop('语音识别失败，请检查权限或手动求助') }
  instance.onend = () => { if(n === generation && mode.value === 'speech') stop('没有听清，请重试') }
  instance.start()
}
async function start(wake: boolean) {
  if (mode.value !== 'off') return
  if (!window.isSecureContext) { status.value = '麦克风权限需要 HTTPS 或同机 localhost'; return }
  if (document.hidden) return
  const n = ++generation
  guard = wake
  mode.value = 'arming'
  status.value = '正在检查本地识别…'
  if (!playback) unlockPlayback()
  else void playback.context.resume().catch(() => {})
  try {
    const ready = (await request.get('/resident/voice/status')).data.data
    if (n !== generation) return
    if (!ready) {
      if (wake) { stop('本地守护服务未启动，可尝试按键说话或手动求助'); return }
      await manualBrowser(n)
      return
    }
    const mic = await navigator.mediaDevices.getUserMedia({audio:{echoCancellation:true,noiseSuppression:true},video:false})
    if (n !== generation) { mic.getTracks().forEach(t => t.stop()); return }
    stream = mic
    context = new AudioContext()
    await context.audioWorklet.addModule(pcmUrl)
    if (n !== generation) return
    source = context.createMediaStreamSource(mic)
    const capture = new AudioWorkletNode(context,'resident-pcm',{numberOfOutputs:0})
    worklet = capture
    capture.port.onmessage = ({data}:MessageEvent<Int16Array>) => {
      if (n !== generation || pausedAudio.value || !['wake','speech'].includes(mode.value)) return
      chunks.push(data)
      if (chunks.length > (mode.value === 'wake' ? 28 : 65)) chunks.shift()
      if (mode.value === 'wake' && ++chunkCount >= 12 && chunks.length >= 18 && !checking) {
        chunkCount = 0
        void checkWake(n)
      } else if (mode.value === 'speech' && chunks.length === 60) void finishCommand()
    }
    source.connect(capture)
    await context.resume()
    if (n !== generation) return
    mic.getAudioTracks().forEach(t => t.addEventListener('ended', () => { if(n === generation) stop('麦克风已断开') }))
    if (wake) resumeGuard(n,'前台守护已开启')
    else startCommand()
  } catch {
    if (n === generation) stop('无法开启本地语音，请检查麦克风权限和中文识别服务，或手动求助')
  }
}
function hidden() { if (document.hidden && (mode.value !== 'off' || playback || cancelSpeech)) stop('页面已切到后台，守护已停止') }
function offline() { stop('网络已断开。语音守护停止，紧急情况请直接拨打120') }
watch(() => [props.dispatch?.id, props.dispatch?.accepted_by, props.dispatch?.eta, props.dispatch?.arrived_at, mode.value, pausedAudio.value], () => {
  const a = props.dispatch
  if (document.hidden || !a?.id || a.id !== recognizedAlert || !a.accepted_by
      || (mode.value !== 'off' && mode.value !== 'wake') || pausedAudio.value) return
  const key = [a.id, a.accepted_by, a.eta, a.arrived_at].join('|')
  if (key === lastAnnouncement) return
  lastAnnouncement = key
  void speak(dispatchAudio)
})
onMounted(() => {
  document.addEventListener('visibilitychange',hidden)
  window.addEventListener('offline',offline)
})
onUnmounted(() => {
  stop()
  document.removeEventListener('visibilitychange',hidden)
  window.removeEventListener('offline',offline)
})
</script>

<template>
  <section class="xiaoxi" aria-label="小夕本地语音">
    <h2>小夕</h2>
    <p role="status">{{ status }}</p>
    <p v-if="heard">听到的是「{{ heard }}」</p>
    <p v-if="unavailableAudio" aria-live="polite">提示音暂时无法自动播放，请查看文字或手动播放。</p>
    <div class="voice-actions">
      <template v-if="mode==='off'">
        <el-button type="primary" @click="start(true)">开启前台守护</el-button>
        <el-button @click="start(false)">按键说话</el-button>
      </template>
      <el-button v-if="mode==='speech' && stream" @click="finishCommand">说完了</el-button>
      <el-button v-if="mode!=='off' || outputActive" @click="stop()">停止</el-button>
      <el-button v-if="pending && mode!=='working' && mode!=='speech'" @click="retryFromClick">重试提交</el-button>
      <el-button v-if="unavailableAudio" @click="speak(unavailableAudio, true)">手动播放提示</el-button>
    </div>
  </section>
</template>

<style scoped>
.xiaoxi { padding:14px; margin-top:12px; background:#fff; border:1px solid #dbe4f0; border-radius:14px; }
h2 { font-size:22px; margin:0 0 8px; }
p { margin:8px 0; }
.voice-actions { display:flex; flex-wrap:wrap; gap:8px; }
.el-button { margin:0; min-height:48px; font-size:16px; }

@media (max-width: 768px) {
  .xiaoxi { border-radius: 18px; border-color: #dce9f3; box-shadow: 0 4px 16px rgba(27, 78, 119, 0.045); }
  .voice-actions .el-button { border-radius: 10px; }
}
</style>
