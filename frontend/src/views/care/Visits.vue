<script setup lang="ts">
import { ref, computed, watch, onActivated } from 'vue'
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
import { type Visit, states } from './visit'
import Plan from './Plan.vue'
import VisitDetail from './VisitDetail.vue'
const router = useRouter(),
  route = useRoute(),
  family = role() === 'elder'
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
onActivated(init)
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
  <main class="care-page" :class="{ family }">
    <header class="care-head">
      <div>
        <h2>{{ family ? '家人照护' : manager() ? '陪护服务管理' : '我的上门服务' }}</h2>
        <p v-if="!selected">
          {{ family ? '仅展示已提交的服务和获授权的照片' : '按次预约 · 时间签到 · 护理记录' }}
        </p>
      </div>
      <el-button
        v-if="selected"
        @click="router.push({ path: '/care/visits', query: { elderId: elder } })"
        >返回服务列表</el-button
      >
      <template v-else
        ><el-button v-if="manager()" type="primary" @click="show = true">＋ 新建预约</el-button
        ><el-button @click="load">刷新</el-button></template
      >
    </header>
    <VisitDetail
      v-if="selected"
      :key="selected + String(route.query.elderId)"
      :id="selected"
      :elder-id="route.query.elderId ? Number(route.query.elderId) : undefined"
    />
    <template v-else>
      <el-tabs v-model="mode"
        ><el-tab-pane name="today" :label="family ? '今日照护' : '今日服务'" /><el-tab-pane
          name="list"
          :label="family ? '历史服务' : '服务列表'" /><el-tab-pane
          v-if="manager()"
          name="calendar"
          label="预约日历"
      /></el-tabs>
      <div class="care-tools">
        <el-select v-model="elder" filterable placeholder="服务对象" :clearable="!family"
          ><el-option v-for="e in people" :key="e.id" :value="e.id" :label="e.name + ' · #' + e.id"
        /></el-select>
        <el-select v-if="!family" v-model="status" clearable placeholder="全部状态"
          ><el-option v-for="(label, key) in states" :key="key" :value="key" :label="label"
        /></el-select>
        <el-date-picker
          v-if="mode === 'list'"
          type="date"
          placeholder="选择日期"
          value-format="YYYY-MM-DD"
          v-model="date"
        />
      </div>
      <el-calendar v-if="mode === 'calendar'" v-model="calendar" />
      <div v-if="family" class="care-panel care-line">
        <strong>服务 {{ total }} 次</strong><strong>累计时长 {{ clock(seconds) }}</strong>
      </div>
      <el-alert v-if="failed" type="error" title="读取失败，请刷新" />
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
          family ? '照护小结' : '服务详情'
        }}</el-button>
      </article>
      <el-empty v-if="!total && !failed" description="暂无服务记录" /><el-pagination
        v-if="total > 20"
        v-model:current-page="page"
        :total="total"
        :page-size="20"
        layout="prev,pager,next"
        :pager-count="5"
      />
      <el-dialog v-model="show" title="预约上门服务" destroy-on-close width="530px" top="4vh"
        ><Plan :rows="people" :elder-id="elder" :alert-id="alertId" @created="open"
      /></el-dialog>
    </template>
  </main>
</template>
<style scoped>
.family {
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
</style>
