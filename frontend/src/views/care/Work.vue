<script setup lang="ts">
import { ref, watch, onBeforeUnmount, onDeactivated, onActivated, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import ManagementHeader from '@/components/ManagementHeader.vue'
import WorkSummary from './WorkSummary.vue'
const props = defineProps<{ embedded?: boolean }>()
import {
  type Items,
  type WorkItem,
  get,
  put,
  role,
  changed,
  epoch,
  countdown,
  useRefresh,
} from './api'
const router = useRouter(),
  tab = ref('todo'),
  page = ref(1),
  type = ref(''),
  rows = ref<WorkItem[]>([]),
  total = ref(0),
  now = ref(Date.now())
const current = ref<WorkItem>(),
  visible = ref(false),
  note = ref(''),
  saving = ref(false)
const filters: Record<string, string> = {
  NOTICE: '站内通知',
  RISK: '风险评估',
  VISIT: '上门服务',
  ALERT: '紧急告警与回访',
  ...(['admin','staff'].includes(role()) ? {GENERAL_ALERT:'实时告警'} : {}),
  PRIMARY: '主责关系',
  TASK: '调度任务',
  EXPERT_APPLY: '专家排班',
  LEAVE: '护工申请',
  CONSULT: '专家咨询',
  CASE: '后续照护档案',
}
const tabs = { todo: '待我处理', mine: '我发起的', related: '关于我的', done: '已处理的' }
let offset = 0
function sync(server: string) {
  offset = epoch(server) - Date.now()
  now.value = Date.now() + offset
}
let ticker: ReturnType<typeof setInterval>
function startClock() {
  clearInterval(ticker)
  ticker = setInterval(() => (now.value = Date.now() + offset), 1000)
}
onMounted(startClock)
onActivated(startClock)
onDeactivated(() => clearInterval(ticker))
onBeforeUnmount(() => clearInterval(ticker))
let version = 0
async function load() {
  const n = ++version
  const result = await get<Items>('/work-center/items', {
    tab: tab.value,
    page: page.value,
    type: type.value,
    size: 16,
  })
  if (n === version) {
    rows.value = result.list
    total.value = result.total
  }
}
const { failed, refresh, busy } = useRefresh(load)
watch([tab, type], () => {
  page.value = 1
  void load()
})
watch(page, load)
function open(row: WorkItem) {
  if (row.type === 'CASE') return router.push('/care/cases/' + row.id)
  const paths: Record<string, string> = {
    VISIT: '/care/visits',
    ALERT: '/care/alerts',
    GENERAL_ALERT: '/home/alert/list',
    PRIMARY: '/care/primary',
    CONSULT: role() === 'expert' ? '/expert/consult' : '/elder/consult',
  }
  if (row.type === 'RISK') return router.push({ path: '/care/risk', query: { id: row.elderId } })
  if (paths[row.type])
    return router.push({ path: paths[row.type], query: { id: row.id, elderId: row.elderId } })
  current.value = row
  note.value = ''
  visible.value = true
}
async function decide(status: string) {
  const row = current.value
  if (!row || saving.value) return
  saving.value = true
  try {
    if (row.type === 'TASK')
      await put('/schedule/task/' + row.id + '/process', {
        taskStatus: 'completed',
        handleResult: note.value,
      })
    else
      await put(
        '/' +
          (row.type === 'EXPERT_APPLY' ? 'expert' : 'caregiver') +
          '/schedule/apply/' +
          row.id +
          '/review',
        { status, comment: note.value },
      )
    visible.value = false
    ElMessage.success('已处理')
    changed()
  } finally {
    saving.value = false
    void refresh()
  }
}
</script>
<template>
  <section :class="props.embedded ? 'work-embedded' : 'care-page'">
    <ManagementHeader :title="props.embedded ? '今日事务与待办' : '我的工作中心'" icon="List">
      <el-button type="primary" plain :loading="busy" @click="refresh"
        ><el-icon><Refresh /></el-icon>刷新</el-button
      >
    </ManagementHeader>
    <WorkSummary compact @time="sync" />
    <section class="care-panel">
      <el-tabs v-model="tab"
        ><el-tab-pane v-for="(label, key) in tabs" :key="key" :name="key" :label="label"
      /></el-tabs>
      <div class="care-tools">
        <el-select v-model="type" placeholder="全部事项" aria-label="事项类型" clearable>
          <el-option v-for="(label, key) in filters" :key="key" :value="key" :label="label" />
        </el-select>
        <el-tag type="info" size="small">共 {{ total }} 项</el-tag>
        <small>紧急事项优先 · 每 15 秒刷新</small>
      </div>
    </section>
    <el-alert v-if="failed" type="error" title="待办加载失败，请重试" />
    <article
      v-for="r in rows"
      :key="[r.type, r.id, r.node].join(':')"
      class="care-tile"
      :class="{ emergency: r.urgent && !props.embedded, 'work-urgent': r.urgent }"
    >
      <div>
        <small>{{ filters[r.type] }} · #{{ r.id }}</small>
        <h3>
          {{ r.name || '通用任务' }}　<strong>{{ r.label }}</strong>
        </h3>
      </div>
      <span :class="countdown(r, now).tone">{{ countdown(r, now).label }}</span
      ><el-button :type="r.urgent ? 'danger' : 'primary'" @click="open(r)">{{
        r.tabs.includes('todo') ? '去处理' : '查看'
      }}</el-button>
    </article>
    <el-empty v-if="!rows.length && !busy && !failed" description="暂无相关事项" />
    <el-pagination
      v-if="total > 16"
      background
      v-model:current-page="page"
      layout="prev,pager,next"
      :pager-count="5"
      :page-size="16"
      :total="total"
    />
    <el-dialog class="care-overlay" v-model="visible" :title="current?.label" width="480px"
      ><template v-if="current"
        ><h3>{{ current.name }} · #{{ current.id }}</h3>
        <p>{{ current.detail }}</p>
        <template v-if="current.tabs.includes('todo')"
          ><el-input
            type="textarea"
            style="margin: 18px 0"
            placeholder="处理结果或审批意见"
            maxlength="500"
            v-model="note"
          />
          <div class="care-tools">
            <el-button
              v-if="current.type === 'TASK'"
              type="primary"
              :loading="saving"
              @click="decide('completed')"
              >完成任务</el-button
            >
            <template v-else
              ><el-button type="primary" :loading="saving" @click="decide('APPROVED')"
                >通过</el-button
              ><el-button :disabled="saving" @click="decide('REJECTED')">驳回</el-button></template
            >
          </div></template
        ></template
      ></el-dialog
    >
  </section>
</template>

<style scoped>
.work-embedded { min-width: 0; }
.work-embedded :deep(.care-panel), .work-embedded .care-tile {
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  box-shadow: none;
  margin-bottom: 6px;
}
.work-embedded .work-urgent strong { color: #a12831; }
.work-embedded .care-tile h3 { font-size: 15px; margin: 4px 0; }
.work-embedded :deep(.stat-card) { border: 1px solid #e2e8f0; border-radius: 6px; box-shadow: none; padding: 10px; }
.work-embedded :deep(.stat-icon) { display: none; }
@media (min-width: 1051px) {
  .work-embedded :deep(.care-kpis) { grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; }
}
</style>
