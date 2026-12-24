<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { get, post, stamp, useRefresh } from './api'
type Device = {
  id: string
  device_sn: string
  bind_elder_id: number
  bind_elder_name: string
  location: string
}
type Task = {
  id: string
  serial: string
  source: string
  stopped?: string
  fault?: string
  heartbeat?: string
  captured?: string
  analyzed?: string
  reported?: string
  events: number
  issues: number
  frames: number
  inferences: number
  model?: string
}
type Snapshot = { enabled: boolean; sampleElder: number; tasks: Task[]; devices: Device[] }
const snapshot = ref<Snapshot>()
const deviceId = ref('')
const cameraIndex = ref(0)
const saving = ref(false)
const sample = computed(() => !!snapshot.value?.sampleElder)
const devices = computed(
  () =>
    snapshot.value?.devices.filter(
      (d) => !sample.value || d.bind_elder_id === snapshot.value?.sampleElder,
    ) ?? [],
)
const active = computed(() => snapshot.value?.tasks.find((t) => !t.stopped))
const { refresh, failed, busy } = useRefresh(async () => {
  snapshot.value = await get<Snapshot>('/care/monitors')
})
async function change(task?: Task) {
  if (saving.value) return
  const device = devices.value.find((d) => d.id === deviceId.value)
  if (!task && !device) return
  const body = { deviceId: device?.id, cameraIndex: cameraIndex.value, sample: sample.value }
  if (!task && !body.sample && !Number.isInteger(body.cameraIndex)) return
  saving.value = true
  try {
    const message = task
      ? '停止 ' + task.serial + ' 的监测？停止后将无法发现新的事件。'
      : (body.sample ? '启动离线样例分析' : '确认现场已授权，启动实时监测') +
        ' · ' +
        device?.device_sn +
        ' · ' +
        device?.location +
        ' · ' +
        (device?.bind_elder_name || device?.bind_elder_id)
    if (!(await ElMessageBox.confirm(message, '核对监测任务').catch(() => false))) return
    await post(
      task ? '/care/monitors/' + task.id + '/stop' : '/care/monitors',
      task ? undefined : body,
    )
  } finally {
    saving.value = false
    await refresh()
  }
}
</script>
<template>
  <section v-if="failed || snapshot?.enabled || snapshot?.tasks.length" class="monitor">
    <header>
      <strong>跌倒监测</strong><el-button link :loading="busy" @click="refresh">刷新状态</el-button>
    </header>
    <el-alert v-if="failed" type="error" title="无法获取监测状态，请人工核查" :closable="false" />
    <template v-else-if="snapshot">
      <p>关闭本页不会停止任务。采集端须独立运行，请核对采集和推理时间。</p>
      <div v-if="!active && snapshot.enabled" class="controls">
        <el-select v-model="deviceId" placeholder="选择在线且已绑定的设备">
          <el-option
            v-for="d in devices"
            :key="d.id"
            :value="d.id"
            :label="[d.device_sn, d.location, d.bind_elder_name || d.bind_elder_id].join(' · ')"
          />
        </el-select>
        <label v-if="!sample"
          >摄像头索引 <el-input-number v-model="cameraIndex" :min="0" :max="20" step-strictly
        /></label>
        <el-button type="primary" :disabled="!deviceId || saving" @click="change()">{{
          sample ? '分析离线样例' : '启动实时监测'
        }}</el-button>
      </div>
      <article v-for="t in snapshot.tasks.slice(0, 3)" :key="t.id">
        <strong
          >{{ t.source === 'SAMPLE' ? '样例分析' : '实时监测' }} · {{ t.serial }} ·
          {{ t.fault ? '故障' : t.stopped ? '已停止' : t.analyzed ? '监测中' : '等待推理' }}</strong
        >
        <el-button v-if="!t.stopped" type="danger" plain :disabled="saving" @click="change(t)"
          >停止监测</el-button
        >
        <el-alert v-if="t.fault" type="error" :title="t.fault" :closable="false" />
        <p>
          最近采集 {{ stamp(t.captured) }} · 推理 {{ stamp(t.analyzed) }} · 上报
          {{ stamp(t.reported) }}
        </p>
        <p>
          采集 {{ t.frames }} 帧 · 推理 {{ t.inferences }} 帧 · 告警 {{ t.events }} 条 · 异常
          {{ t.issues }} 条
        </p>
        <small>任务 {{ t.id }} · {{ t.model || '等待模型信息' }}</small>
      </article>
    </template>
  </section>
</template>
<style scoped>
.monitor {
  padding: 16px;
  margin-bottom: 16px;
  background: var(--el-bg-color);
  border-radius: 12px;
  overflow-wrap: anywhere;
}
.controls,
header {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
}
.controls .el-select {
  width: min(100%, 350px);
}
article {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color);
}
</style>
