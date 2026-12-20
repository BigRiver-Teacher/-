<script setup lang="ts">
import StatsCard from '@/components/StatsCard.vue'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, useRefresh, type Summary } from './api'

const emit = defineEmits<{ time: [string] }>()
const props = defineProps<{ compact?: boolean }>()
const info = ref<Summary>(),
  router = useRouter()
const { failed } = useRefresh(async () => {
  info.value = await get<Summary>('/work-center/summary')
  emit('time', info.value.serverTime)
})
const metrics = [
  { key: 'urgent', label: '紧急待办', icon: 'Bell', tone: 'danger' },
  { key: 'overdue', label: '已超时', icon: 'AlarmClock', tone: 'danger' },
  { key: 'soon', label: '即将超时', icon: 'Timer', tone: 'warning' },
  { key: 'today', label: '今日任务', icon: 'Calendar', tone: 'primary' },
  { key: 'done', label: '已处理', icon: 'CircleCheck', tone: 'success' },
] as const
</script>
<template>
  <aside class="work-summary" :class="{ 'summary-home': !props.compact }" aria-label="待办摘要">
    <div v-if="info" class="care-kpis">
      <StatsCard
        v-for="m in metrics"
        :key="m.key"
        :icon-component="m.icon"
        :value="info[m.key]"
        :label="m.label"
        :icon-bg-color="'var(--el-color-' + m.tone + '-light-9)'"
        :icon-color="'var(--el-color-' + m.tone + ')'"
        :class="{
          late: info[m.key] && m.tone === 'danger',
          soon: info[m.key] && m.tone === 'warning',
        }"
      />
    </div>
    <el-alert v-if="failed" type="error" title="待办数据暂不可用" />
    <el-button v-if="!props.compact" type="primary" plain @click="router.push('/care/work')"
      >全部待办 {{ info?.total ?? '' }}<el-icon class="el-icon--right"><ArrowRight /></el-icon
    ></el-button>
  </aside>
</template>
<style scoped>
.summary-home {
  display: flex;
  gap: 16px;
  align-items: center;
  margin: 20px 20px 0;
  flex-wrap: wrap;
  background: white;
  border-radius: 12px;
  padding: 16px 20px;
  box-shadow: var(--card-shadow);
}
.summary-home .care-kpis {
  flex: 1;
  margin: 0;
  grid-template-columns: repeat(5, minmax(0, 1fr));
}
.summary-home :deep(.stat-card) {
  padding: 0;
  box-shadow: none;
}
.summary-home :deep(.stat-icon) {
  height: 36px;
  width: 36px;
  margin-right: 10px;
  font-size: 20px;
}
.work-summary :deep(.stat-number) {
  color: inherit;
}
.work-summary {
  color: #1a1a1a;
}
@media (max-width: 1200px) {
  .summary-home :deep(.stat-icon) {
    display: none;
  }
  .summary-home .care-kpis {
    gap: 8px;
  }
}
@media (max-width: 900px) {
  .summary-home {
    padding: 14px;
  }
  .summary-home .care-kpis {
    flex-basis: 100%;
    grid-template-columns: repeat(auto-fit, minmax(82px, 1fr));
  }
  .summary-home :deep(.stat-card) {
    text-align: center;
  }
  .summary-home .el-button {
    width: 100%;
  }
}
@media (max-width: 768px) {
  .summary-home {
    margin: 12px 12px 0;
  }
}
@media (max-width: 480px) {
  .work-summary .care-kpis {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }
  .work-summary :deep(.stat-card) {
    padding-inline: 4px;
  }
}
</style>
