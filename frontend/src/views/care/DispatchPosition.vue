<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { stamp } from './api'
import type { DispatchPosition } from './alarm'

const props = defineProps<{ position: DispatchPosition }>()
const now = ref(Date.now())
let timer: ReturnType<typeof setInterval>
onMounted(() => { timer = setInterval(() => { now.value = Date.now() }, 1000) })
onUnmounted(() => clearInterval(timer))
const status = computed(() => {
  if (props.position.status === 'LIVE' && Date.parse(props.position.expiresAt || '') <= now.value)
    return 'EXPIRED'
  return props.position.status
})
const labels = {
  LIVE: '陪护正在共享位置',
  OFF: '陪护尚未共享位置或已关闭',
  LOCATING: '正在获取陪护位置',
  EXPIRED: '定位已过期，请等待陪护重新共享',
  ENDED: '本次位置共享已结束',
}
</script>

<template>
  <div class="dispatch-position">
    <strong>{{ labels[status] }}</strong>
    <template v-if="status === 'LIVE'">
      <p>经度 {{ position.longitude?.toFixed(5) }}，纬度 {{ position.latitude?.toFixed(5) }}</p>
      <small>手机定位（WGS84） · 精度约 {{ Math.ceil(position.accuracyM || 0) }} 米 · 更新于 {{ stamp(position.updatedAt ? new Date(Date.parse(position.updatedAt) + 28800000).toISOString() : undefined) }}（北京时间）</small>
    </template>
  </div>
</template>

<style scoped>
.dispatch-position { display: grid; gap: 4px; margin-top: 12px; overflow-wrap: anywhere; }
.dispatch-position p { margin: 0; }
</style>
