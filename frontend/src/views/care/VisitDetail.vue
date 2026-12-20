<script setup lang="ts">
import type { VisitItem, VisitClock, Feedback, VisitNote, Observation } from './requests'
import { ref, computed, onMounted, onBeforeUnmount, onDeactivated, onActivated } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { get, post, role, manager, epoch, stamp, clock, changed } from './api'
import {
  type Visit,
  type Item,
  openVisit,
  validItem,
  validObservation,
  canPhotograph,
  items,
  states,
  results,
  fields,
  severity,
  issues,
} from './visit'
import Capture from './Capture.vue'
import PrivateImage from './PrivateImage.vue'
const props = defineProps<{ id: string; elderId?: number }>(),
  router = useRouter(),
  family = role() === 'elder'
const v = ref<Visit>(),
  busy = ref(false),
  failed = ref(false),
  reason = ref(''),
  rating = ref(0),
  feedback = ref(''),
  elapsed = ref(0),
  obs = ref<Record<string, string>>({})
const base = '/care/visits/' + props.id,
  familyPath = '/elder/portal/care/' + props.id
const editing = computed(
  () => v.value?.canExecute && (openVisit(v.value.status) || v.value.status === 'CHECKED_OUT'),
)
const active = computed(() => !!v.value && openVisit(v.value.status)),
  late = computed(
    () => v.value && epoch(v.value.serverTime) + elapsed.value >= epoch(v.value.late_due),
  )
const seconds = computed(() =>
  !v.value
    ? 0
    : (v.value.duration_seconds ??
      (v.value.checkin_at
        ? Math.max(
            0,
            Math.floor(
              (epoch(v.value.serverTime) + elapsed.value - epoch(v.value.checkin_at)) / 1000,
            ),
          )
        : 0)),
)
const plan = computed(() => (v.value ? (epoch(v.value.ends) - epoch(v.value.starts)) / 60000 : 0))
const short = computed(() => seconds.value < plan.value * 48)
const done = computed(() => v.value?.status === 'COMPLETED')
let timer: ReturnType<typeof setInterval>
let start = Date.now()
let savedItems: Item[] = []
let savedObservation: Record<string, string> = {}
const modified = (i: Item) =>
  !savedItems.some(
    (x) => x.item === i.item && x.status === i.status && (x.note || '') === (i.note || ''),
  )
const observationChanged = () =>
  [...Object.keys(fields), 'severity', 'note'].some(
    (k) => (savedObservation[k] || '') !== (obs.value[k] || ''),
  )
async function load(keep = false) {
  try {
    const data = await get<Visit>(family ? familyPath : base, { elderId: props.elderId })
    savedItems = data.items.map((i) => ({ ...i }))
    savedObservation = { ...data.observation }
    if (keep && v.value) {
      for (const item of data.items) {
        const old = v.value.items.find((i) => i.item === item.item)
        if (old) {
          item.status = old.status
          item.note = old.note
        }
      }
    } else obs.value = { ...data.observation }
    v.value = data
    failed.value = false
    elapsed.value = 0
    start = Date.now()
  } catch {
    failed.value = true
    v.value = undefined
  }
}
function tick() {
  clearInterval(timer)
  timer = setInterval(() => (elapsed.value = Date.now() - start), 1000)
}
onMounted(() => {
  tick()
  void load()
})
onActivated(tick)
onBeforeUnmount(() => clearInterval(timer))
onDeactivated(() => clearInterval(timer))
async function save(
  path: string,
  body?: VisitItem | VisitClock | Feedback | VisitNote | Partial<Observation>,
  keep = true,
) {
  if (busy.value) return
  busy.value = true
  try {
    await post(path, body)
    if (path.endsWith('/checkins')) reason.value = ''
    await load(keep)
    changed()
    ElMessage.success('已保存')
  } finally {
    busy.value = false
  }
}
async function prompt(path: string, title: string) {
  const answer = await ElMessageBox.prompt(title, '处理说明', {
    inputType: 'textarea',
    inputPattern: /\S/,
    inputErrorMessage: '请填写说明',
  }).catch(() => null)
  if (answer) await save(path, { note: answer.value })
}
async function alarm() {
  const ok = await ElMessageBox.confirm(
    '立即上报并通知主责护工及相关人员？救助无需等待系统确认。',
    '紧急上报',
    { confirmButtonText: '立即上报' },
  ).catch(() => false)
  if (!ok) return
  const id = await post<string>(base + '/emergency', { note: obs.value.note })
  changed()
  router.push({ path: '/care/alerts', query: { id } })
}
const record = (i: Item) => save(base + '/items', { item: i.item, status: i.status, note: i.note })
async function submit() {
  if (busy.value) return
  if (!v.value || !validObservation(obs.value) || !v.value.items.every(validItem))
    return ElMessage.warning('请补全各项结果、必要原因和生活观察')
  busy.value = true
  try {
    for (const i of v.value.items.filter(modified))
      await post(base + '/items', {
        item: i.item,
        status: i.status,
        note: i.note,
      } satisfies VisitItem)
    if (observationChanged()) await post(base + '/observation', obs.value)
    await post(base + '/submit')
    await load()
    changed()
    ElMessage.success('服务日志已提交')
  } finally {
    busy.value = false
  }
}
const timeline = computed(() =>
  v.value
    ? [
        { at: v.value.checkin_at, label: '护工签到' },
        ...v.value.items.map((i) => ({
          at: i.recorded_at,
          label: items[i.item] + ' · ' + results[i.status],
        })),
        { at: v.value.observation.create_time, label: '记录生活观察' },
        { at: v.value.checkout_at, label: '护工签退' },
        { at: v.value.submitted_at, label: '提交照护小结' },
      ]
        .filter((e) => e.at)
        .sort((a, b) => epoch(a.at) - epoch(b.at))
    : [],
)
const grade: Record<string, string> = {
  EXTREME: '极高风险',
  HIGH: '高风险',
  MEDIUM: '中风险',
  LOW: '低风险',
  PENDING: '待评估',
}
</script>
<template>
  <el-alert v-if="failed" title="当前服务不可访问，请核对服务对象和权限" type="error" />
  <template v-if="v">
    <section class="care-panel">
      <div class="care-line">
        <h3>{{ v.name }} · {{ states[v.status] }}</h3>
        <el-button
          v-if="v.risk?.grade"
          link
          :type="['HIGH', 'EXTREME'].includes(v.risk.grade) ? 'danger' : 'primary'"
          @click="$router.push({ path: '/care/risk', query: { id: v.elder_id } })"
          >{{ grade[v.risk.grade] }} · 查看照护参考</el-button
        >
      </div>
      <p>
        主责护工　{{ v.caregiver }}
        <a v-if="v.caregiverPhone" :href="'tel:' + v.caregiverPhone">联系护工</a>
      </p>
      <p>预约　{{ stamp(v.starts) }} 至 {{ stamp(v.ends) }} · {{ plan }} 分钟</p>
      <p v-if="!family">{{ v.address }}　{{ v.precautions }}</p>
      <p v-if="v.cancelled_reason">终止说明　{{ v.cancelled_reason }}</p>
      <div v-if="v.checkin_at" class="care-tools">
        <el-tag type="success">签到 {{ stamp(v.checkin_at) }}</el-tag
        ><el-tag v-if="v.checkout_at">签退 {{ stamp(v.checkout_at) }}</el-tag
        ><strong>服务时长 {{ clock(seconds) }}</strong>
      </div>
      <small>时间签到仅记录服务器时间，不验证实际位置。</small>
      <div
        v-if="!family && !done && !['CANCELLED', 'TERMINATED'].includes(v.status)"
        class="care-tools"
      >
        <el-button v-if="manager() || v.canExecute" type="danger" size="large" @click="alarm"
          >紧急上报</el-button
        ><a href="tel:120">拨打 120</a>
        <el-button v-if="manager()" @click="prompt(base + '/cancel', '请填写取消或终止原因')">{{
          v.status === 'PLANNED' ? '取消预约' : '异常终止'
        }}</el-button>
      </div>
      <el-button
        v-if="v.alert_id"
        link
        type="primary"
        @click="router.push({ path: '/care/alerts', query: { id: v.alert_id } })"
        >查看关联告警 #{{ v.alert_id }}</el-button
      >
    </section>
    <section v-if="v.canExecute && v.status === 'PLANNED'" class="care-panel">
      <el-input
        v-if="late"
        v-model="reason"
        placeholder="已超过签到期限，请填写迟到原因"
        maxlength="500"
      /><el-button
        type="primary"
        size="large"
        :loading="busy"
        @click="save(base + '/checkins', { kind: 'IN', reason })"
        >到达 · 时间签到</el-button
      >
    </section>
    <section v-if="family" class="care-panel">
      <h3>照护时间线</h3>
      <ol v-if="timeline.length" class="events">
        <li v-for="event in timeline" :key="event.label">
          <time>{{ stamp(event.at).slice(11) }}</time
          >{{ event.label }}
        </li>
      </ol>
      <el-empty v-else description="暂无照护记录" :image-size="72" />
    </section>
    <h3 style="margin-bottom: 12px">服务项目</h3>
    <div class="care-grid">
      <section v-for="i in v.items" :key="i.item" class="care-panel">
        <div class="care-line">
          <h3>{{ items[i.item] }}</h3>
          <small>{{ stamp(i.recorded_at) }}</small>
        </div>
        <template v-if="editing"
          ><el-radio-group v-model="i.status"
            ><el-radio v-for="(value, k) in results" :key="k" :value="k">{{
              value
            }}</el-radio></el-radio-group
          >
          <el-input
            v-model="i.note"
            type="textarea"
            :placeholder="i.status === 'DONE' ? '服务内容、反馈或建议' : '请说明原因'"
            maxlength="1000" />
          <div class="care-tools">
            <el-button type="primary" :disabled="busy || !validItem(i)" @click="record(i)"
              >保存项目</el-button
            >
            <Capture
              v-if="canPhotograph(v.status, i)"
              :id="v.id"
              :item="i.item"
              @saved="load(true)"
            /></div
        ></template>
        <p v-else>{{ results[i.status] || '待记录' }}　{{ i.note }}</p>
        <div v-if="i.photos?.length" class="care-tools">
          <PrivateImage v-for="p in i.photos" :id="p.id" :key="p.id" />
        </div>
      </section>
    </div>
    <section class="care-panel" v-if="editing || v.observation.mental">
      <h3>生活观察</h3>
      <small>记录日常表现，仅供照护参考。</small>
      <template v-if="editing"
        ><el-form label-position="top" style="margin-top: 16px"
          ><div class="care-grid">
            <el-form-item v-for="(options, key) in fields" :label="options[0]" :key="key"
              ><el-radio-group v-model="obs[key]"
                ><el-radio v-for="x in options.slice(1)" :key="x" :value="x">{{
                  x
                }}</el-radio></el-radio-group
              ></el-form-item
            >
            <el-form-item label="异常程度"
              ><el-radio-group v-model="obs.severity"
                ><el-radio v-for="(s, k) in severity" :key="k" :value="k">{{
                  s
                }}</el-radio></el-radio-group
              ></el-form-item
            >
          </div>
          <el-input
            v-model="obs.note"
            type="textarea"
            maxlength="1000"
            placeholder="异常时必填，内部说明不向家属展示"
          />
          <div class="care-tools">
            <el-button
              :disabled="!validObservation(obs) || busy"
              @click="save(base + '/observation', obs)"
              >保存观察</el-button
            ><el-button v-if="obs.severity === 'URGENT'" type="danger" @click="alarm"
              >立即紧急上报</el-button
            >
          </div></el-form
        ></template
      >
      <template v-else
        ><div class="care-tools">
          <template v-for="(options, key) in fields" :key="key"
            ><span v-if="v.observation[key]"
              >{{ options[0] }} · {{ v.observation[key] }}</span
            ></template
          >
        </div>
        <p v-if="!family">
          {{ severity[v.observation.severity] }}　{{ v.observation.note }}
        </p></template
      >
    </section>
    <section v-if="editing" class="care-panel">
      <template v-if="active"
        ><el-input
          v-if="short"
          v-model="reason"
          maxlength="500"
          placeholder="服务不足计划时长的 80%，请填写原因"
        /><el-button
          type="primary"
          size="large"
          :loading="busy"
          @click="save(base + '/checkins', { kind: 'OUT', reason })"
          >离开 · 时间签退</el-button
        ></template
      >
      <el-button v-else type="primary" size="large" :loading="busy" @click="submit"
        >保存并提交服务日志</el-button
      >
    </section>
    <section v-if="v.exceptions?.length" class="care-panel">
      <h3>服务异常</h3>
      <div v-for="x in v.exceptions" :key="x.id" class="care-tools">
        <strong>{{ issues[x.kind] || items[x.kind.slice(5)] + '未完成' }}</strong
        >{{ stamp(x.create_time) }}　{{ x.reason }}
        <span v-if="x.reviewed_at">复核意见 · {{ x.conclusion }}</span
        ><el-button
          v-else-if="manager()"
          @click="prompt('/care/exceptions/' + x.id + '/review', '填写异常处理结果')"
          >复核异常</el-button
        >
      </div>
    </section>
    <section v-if="family && done" class="care-panel">
      <h3>{{ v.feedback?.confirmed_at ? '服务已确认' : '确认服务' }}</h3>
      <p v-if="v.feedback?.rating">已评价 {{ v.feedback.rating }} 星 · {{ v.feedback.feedback }}</p>
      <template v-else
        ><el-rate v-model="rating" size="large" /><el-input
          v-model="feedback"
          type="textarea"
          maxlength="1000"
          placeholder="反馈意见（可选）"
        />
        <div class="care-tools">
          <el-button
            v-if="!v.feedback?.confirmed_at"
            :disabled="busy"
            @click="save(familyPath + '/feedback', {})"
            >确认服务</el-button
          ><el-button
            type="primary"
            :disabled="!rating || busy"
            @click="save(familyPath + '/feedback', { rating, feedback })"
            >提交评价</el-button
          >
        </div></template
      >
    </section>
    <section v-if="v.feedbacks?.length" class="care-panel">
      <h3>家属反馈</h3>
      <p v-for="(f, n) in v.feedbacks" :key="n">
        {{ f.rating ? f.rating + ' 星' : '已确认' }}　{{ f.feedback }}
      </p>
    </section>
  </template>
</template>
<style scoped>
.events {
  padding: 0;
  margin: 18px 0 0 8px;
  list-style: none;
}
.events li {
  border-left: 2px solid var(--el-border-color-light);
  position: relative;
  padding: 0 0 14px 18px;
}
.events li:last-child {
  border-left-color: transparent;
  padding-bottom: 0;
}
.events li::before {
  content: '';
  position: absolute;
  left: -6px;
  top: 7px;
  background: var(--el-color-primary);
  width: 10px;
  height: 10px;
  border-radius: 50%;
}
.events time {
  font-variant-numeric: tabular-nums;
  margin-right: 12px;
  color: var(--el-text-color-regular);
  font-size: 15px;
}
.care-panel p {
  margin: 10px 0;
  overflow-wrap: anywhere;
}
.care-panel > .el-input {
  margin-bottom: 12px;
}
a {
  color: var(--el-color-primary);
  text-decoration: underline;
  font-weight: 600;
}
</style>
