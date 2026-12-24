<script setup lang="ts">
import { ref, computed, watch, onActivated, onDeactivated } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import {
  familySelection,
  get,
  residents,
  role,
  manager,
  day,
  stamp,
  clock,
  type Resident,
} from './api'
import { type Visit, states, openVisit } from './visit'
import CareList from './CareList.vue'
import ManagementHeader from '@/components/ManagementHeader.vue'
import Plan from './Plan.vue'
import VisitDetail from './VisitDetail.vue'
const router = useRouter(),
  route = useRoute(),
  family = role() === 'elder',
  worker = role() === 'caregiver'
const people = ref<Resident[]>([]),
  elder = ref<number>(),
  date = ref(''),
  status = ref(''),
  rows = ref<Visit[]>([]),
  seconds = ref(0),
  total = ref(0),
  page = ref(1),
  mode = ref(family || role() === 'caregiver' ? 'today' : 'list'),
  failed = ref(false),
  show = ref(false)
const selected = computed(() => String(route.query.id || '')),
  alertId = computed(() => String(route.query.alertId || ''))
const calendar = ref(new Date())
const title = family ? '家人照护' : manager() ? '陪护服务管理' : '我的上门服务'
watch(() => route.query.view, (view) => {
  if (family && route.path === '/care/visits' && (view === 'history' || view === 'today'))
    mode.value = view === 'history' ? 'list' : 'today'
}, { immediate: true })
const icon = family ? 'FirstAidKit' : 'Calendar'
function reset() {
  if (!family) elder.value = undefined
  status.value = ''
  if (mode.value === 'calendar') calendar.value = new Date()
  else date.value = ''
  page.value = 1
}
let generation = 0,
  initialization = 0
async function load() {
  if (route.path !== '/care/visits' || selected.value || (family && !elder.value)) return
  const n = ++generation
  try {
    const result = await get<{ list: Visit[]; total: number; seconds: number }>(
      family ? '/elder/portal/care' : '/care/visits',
      {
        elderId: elder.value,
        date: mode.value === 'today' ? day() : date.value || undefined,
        status: status.value || undefined,
        page: page.value,
        size: 20,
      },
    )
    if (n === generation) {
      rows.value = result.list
      total.value = result.total
      seconds.value = result.seconds
      failed.value = false
    }
  } catch {
    if (n === generation) {
      rows.value = []
      total.value = 0
      failed.value = true
    }
  }
}
function open(id: number, elderId: number) {
  show.value = false
  router.push({ path: '/care/visits', query: { id, elderId } })
}
async function init() {
  const current = ++initialization
  generation++
  if (route.path !== '/care/visits') return
  const list = await residents()
  if (current !== initialization) return
  people.value = list
  const requested = Number(route.query.elderId) || (family ? familySelection.value : elder.value)
  elder.value = list.find((p) => p.id === requested)?.id ?? (family ? list[0]?.id : undefined)
  if (family && !elder.value) {
    rows.value = []
    total.value = seconds.value = 0
  }
  show.value = manager() && !!alertId.value && !!elder.value
  await load()
}
onActivated(() => {
  window.addEventListener('care-visits-changed', load)
  void init()
})
onDeactivated(() => window.removeEventListener('care-visits-changed', load))
watch(() => route.fullPath, init)
watch(elder, (id) => {
  if (family) familySelection.value = id
})
watch([elder, status, date, mode], () => {
  generation++
  rows.value = []
  total.value = 0
  seconds.value = 0
  page.value = 1
  void load()
})
watch(page, load)
watch(calendar, (d) => {
  date.value = [
    d.getFullYear(),
    String(d.getMonth() + 1).padStart(2, '0'),
    String(d.getDate()).padStart(2, '0'),
  ].join('-')
})
watch(mode, (m) => {
  date.value = m === 'calendar' ? day(calendar.value.getTime()) : ''
})
</script>
<template>
  <main v-if="selected" class="care-page" :class="{ family }">
    <ManagementHeader :title="title" :icon="icon">
      <el-button
        type="primary"
        plain
        icon="Back"
        @click="router.push({ path: '/care/visits', query: { elderId: elder } })"
        >返回服务列表</el-button
      >
    </ManagementHeader>
    <VisitDetail
      :key="selected + ':' + String(route.query.elderId)"
      :id="selected"
      :elder-id="route.query.elderId ? Number(route.query.elderId) : undefined"
    />
  </main>
  <CareList
    v-else
    :class="{ family }"
    :title="title"
    :icon="icon"
    :table-title="family ? '照护记录' : '上门服务列表'"
    :total="total"
    :cards-only="family"
    :page-size="20"
    v-model:page="page"
    @reset="reset"
  >
    <template #actions>
      <el-button v-if="manager()" type="primary" @click="show = true"
        ><el-icon><Plus /></el-icon>新建预约</el-button
      >
      <el-button type="primary" plain @click="load"
        ><el-icon><Refresh /></el-icon>刷新</el-button
      >
    </template>
    <template #overview>
      <el-tabs v-model="mode"
        ><el-tab-pane name="today" :label="family ? '今日照护' : '今日服务'" /><el-tab-pane
          name="list"
          :label="family ? '历史服务' : '服务列表'" /><el-tab-pane
          v-if="manager()"
          name="calendar"
          label="预约日历"
      /></el-tabs>
      <el-alert
        v-if="worker && mode === 'today' && !failed && !rows.length"
        type="info"
        title="今日暂无上门服务。主管派单后，可在这里签到、拍照和上传。"
        :closable="false"
      />
      <el-calendar v-if="mode === 'calendar'" class="care-panel" v-model="calendar" />
      <div v-if="family" class="care-panel">
        <div class="care-line">
          <strong>服务 {{ total }} 次</strong><strong>累计时长 {{ clock(seconds) }}</strong>
        </div>
        <small>仅展示已提交的服务和获授权的照片</small>
      </div>
      <el-alert v-if="failed" type="error" title="读取失败，请刷新" />
    </template>
    <template #filters>
      <el-form-item label="服务对象"
        ><el-select v-model="elder" filterable placeholder="服务对象" :clearable="!family">
          <el-option
            v-for="e in people"
            :key="e.id"
            :value="e.id"
            :label="e.name + ' · #' + e.id"
          /> </el-select
      ></el-form-item>
      <el-form-item v-if="!family" label="服务状态"
        ><el-select v-model="status" clearable placeholder="全部状态">
          <el-option
            v-for="(label, key) in states"
            :key="key"
            :value="key"
            :label="label"
          /> </el-select
      ></el-form-item>
      <el-form-item v-if="mode === 'list'" label="服务日期"
        ><el-date-picker
          type="date"
          placeholder="选择日期"
          value-format="YYYY-MM-DD"
          v-model="date"
      /></el-form-item>
    </template>
    <template #table>
      <el-table :data="rows" row-key="id" stripe border empty-text="暂无服务记录">
        <el-table-column prop="id" label="服务单号" min-width="90" />
        <el-table-column prop="name" label="老人姓名" min-width="120" />
        <el-table-column prop="caregiver" label="主责护工" min-width="110" />
        <el-table-column label="预约时间" min-width="210"
          ><template #default="{ row }"
            >{{ stamp(row.starts).slice(0, 16) }} –
            {{
              stamp(row.ends).slice(row.starts.slice(0, 10) === row.ends.slice(0, 10) ? 11 : 0, 16)
            }}</template
          ></el-table-column
        >
        <el-table-column label="服务状态" min-width="114"
          ><template #default="{ row }"
            ><el-tag
              :type="
                row.status === 'COMPLETED'
                  ? 'success'
                  : row.status === 'TERMINATED'
                    ? 'danger'
                    : row.status === 'CANCELLED'
                      ? 'info'
                      : 'primary'
              "
              >{{ states[row.status] }}</el-tag
            ></template
          ></el-table-column
        >
        <el-table-column label="异常复核" min-width="110"
          ><template #default="{ row }"
            ><el-tag v-if="row.pending" type="warning">{{ row.pending }} 项待复核</el-tag
            ><span v-else>—</span></template
          ></el-table-column
        >
        <el-table-column label="操作" fixed="right" width="105"
          ><template #default="{ row }"
            ><el-button type="primary" link @click="open(row.id, row.elder_id)"
              >服务详情</el-button
            ></template
          ></el-table-column
        >
      </el-table>
    </template>
    <template #cards>
      <article class="care-tile" v-for="v in rows" :key="v.id">
        <div>
          <small>#{{ v.id }} · {{ stamp(v.starts) }} – {{ stamp(v.ends).slice(11, 16) }}</small>
          <h3>{{ v.name }} · {{ v.caregiver }}</h3>
          <span v-if="family"
            >{{ stamp(v.checkin_at) }} 签到 · {{ clock(v.duration_seconds) }}</span
          >
        </div>
        <el-tag v-if="v.pending" type="warning">{{ v.pending }} 项待复核</el-tag
        ><strong>{{ states[v.status] }}</strong
        ><el-button type="primary" @click="open(v.id, v.elder_id)">{{
          family ? '照护小结' : worker && v.status === 'PLANNED' ? '签到与拍照' : worker && openVisit(v.status) ? '继续服务' : '服务详情'
        }}</el-button>
      </article>
    </template>
    <template #dialogs>
      <el-dialog
        class="care-overlay"
        v-model="show"
        title="预约上门服务"
        destroy-on-close
        width="530px"
        top="4vh"
        ><Plan :rows="people" :elder-id="elder" :alert-id="alertId" @created="open"
      /></el-dialog>
    </template>
  </CareList>
</template>
<style scoped>
.family.care-page {
  font-size: 18px;
}
.family :deep(h3) {
  font-size: 20px;
}
.family :deep(small) {
  font-size: 15px;
}
.care-page :deep(.el-calendar-day) {
  height: 46px;
}
@media (max-width: 768px) {
  .care-page :deep(.el-calendar__header) {
    padding: 0 0 12px;
    flex-wrap: wrap;
    gap: 10px;
  }
  .care-page :deep(.el-calendar__body) {
    padding: 0;
  }
  .care-page :deep(.el-calendar-day) {
    padding: 6px;
  }
}
</style>
