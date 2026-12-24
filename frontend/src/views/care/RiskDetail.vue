<script setup lang="ts">
import type { RiskNote } from './requests'
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { get, post, manager, stamp, role, changed } from './api'
import { type RiskDetail, scoreText, kinds, options, colors } from './risk'
import RiskChart from './RiskChart.vue'
const props = defineProps<{ id: number }>(),
  detail = ref<RiskDetail>(),
  selected = ref<number>(),
  busy = ref(false),
  failed = ref(false)
const input = ref<Record<string, string>>({}),
  opinion = ref(''),
  measures = ref(''),
  nextDate = ref(''),
  action = ref('')
const history = computed(() => detail.value?.records.slice().reverse() || [])
const snapshot = computed(() => detail.value?.records.find((r) => r.id === selected.value)),
  current = computed(() => selected.value === detail.value?.records[0]?.id)
const missing = computed(() => snapshot.value?.basis.filter((r) => r.points === null) || [])
const canReview = computed(() =>
  detail.value?.reviews.some((r) => r.kind === 'REVIEW' && !r.reviewed_at),
)
const eligible = computed(() =>
  role() === 'expert'
    ? ['ADVICE']
    : manager()
      ? [...(missing.value.length ? ['VERIFY'] : []), ...(canReview.value ? ['REVIEW'] : [])]
      : [],
)
const base = '/risk/assessments/' + props.id
async function load() {
  try {
    detail.value = await get<RiskDetail>(base)
    selected.value = detail.value.records[0]?.id
    action.value = eligible.value[0] || ''
    failed.value = false
  } catch {
    detail.value = undefined
    failed.value = true
  }
}
onMounted(load)
async function submit(recalculate = false) {
  if (busy.value) return
  const data = Object.fromEntries(Object.entries(input.value).filter(([, v]) => v))
  if (!recalculate) {
    if (!opinion.value.trim()) return ElMessage.warning('请填写意见或核验依据')
    if (action.value === 'VERIFY' && !Object.keys(data).length)
      return ElMessage.warning('请至少补充一项资料')
    if (action.value === 'REVIEW' && (!measures.value.trim() || !nextDate.value))
      return ElMessage.warning('请填写建议措施和下次评估时间')
  }
  busy.value = true
  try {
    if (recalculate) await post(base + '/refresh')
    else
      await post('/risk/reviews/' + props.id + '/' + action.value, {
        assessmentId: selected.value,
        opinion: opinion.value,
        measures: measures.value,
        nextDate: nextDate.value || null,
        data,
      } satisfies RiskNote)
    opinion.value = ''
    measures.value = ''
    nextDate.value = ''
    input.value = {}
    await load()
    changed()
    ElMessage.success(recalculate ? '已重新评估' : '已保存')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <el-alert v-if="failed" type="error" title="无法查看该老人资料，请刷新或核对权限" />
  <template v-if="detail"
    ><header class="care-line">
      <h3>{{ detail.person.name }} · {{ detail.person.primaryName || '未指定主责' }}</h3>
      <el-button v-if="manager()" :loading="busy" @click="submit(true)">重新评估</el-button>
    </header>
    <small>演示规则，供照护管理参考。请根据实际情况安排人工照护。</small>
    <el-empty v-if="!snapshot" description="暂无评估记录" />
    <template v-else>
      <div class="care-tools">
        <b :style="{ color: colors[snapshot.grade] }">{{ scoreText(snapshot) }}</b
        ><small>{{ snapshot.version }}</small>
        <el-select v-model="selected" style="width: 260px" aria-label="历史评估"
          ><el-option
            v-for="(r, i) in detail.records"
            :key="r.id"
            :value="r.id"
            :label="(i ? '历史' : '当前') + ' · ' + stamp(r.create_time) + ' #' + r.id"
        /></el-select>
      </div>
      <el-alert
        v-if="missing.length"
        type="warning"
        :closable="false"
        :title="'待补充 · ' + missing.map((f) => f.title).join('、')"
      />
      <el-alert
        v-else-if="snapshot.grade === 'EXTREME' || snapshot.grade === 'HIGH'"
        type="warning"
        :closable="false"
        :title="snapshot.grade === 'EXTREME' ? '建议优先复核并安排专项评估' : '建议复核并加强照护'"
      />
      <el-alert
        v-else
        type="success"
        :closable="false"
        :title="snapshot.grade === 'MEDIUM' ? '建议持续观察并定期回访' : '建议保持日常照护'"
      />
      <div class="dimensions">
        <section v-for="f in snapshot.basis" :key="f.key" class="factor">
          <div class="care-line">
            <strong>{{ f.title }}</strong
            ><span>{{ f.points === null ? '缺资料' : f.points + ' / ' + f.max + ' 分' }}</span>
          </div>
          <el-progress
            v-if="f.points !== null"
            :percentage="(100 * f.points) / f.max"
            :show-text="false"
            :color="colors[snapshot.grade]"
          />
          <p>{{ f.reason }}</p>
          <small v-if="f.ref">{{ f.source }} #{{ f.ref }} {{ f.at ? stamp(f.at) : '' }}</small>
          <el-button
            v-if="f.source === '照护观察' && role() !== 'expert'"
            type="primary"
            link
            @click="$router.push({ path: '/care/visits', query: { id: f.ref, elderId: id } })"
            >查看服务记录</el-button
          >
        </section>
      </div>
      <h3>评估趋势</h3>
      <RiskChart
        v-if="history.some((h) => h.score != null)"
        :dates="history.map((h) => stamp(h.create_time) + ' #' + h.id)"
        :scores="history.map((h) => h.score)"
      />
      <p v-else>尚无完整评分</p>
      <section class="care-panel" v-if="current && eligible.length">
        <el-tabs v-model="action"
          ><el-tab-pane v-for="k in eligible" :key="k" :name="k" :label="kinds[k]"
        /></el-tabs>
        <el-form label-position="top"
          ><template v-if="action === 'VERIFY'"
            ><p>
              只补充已核实的缺项。跌倒史和住所按近 {{ detail.rules.longDays }} 天，健康和步态按近
              {{ detail.rules.shortDays }} 天核实。
            </p>
            <el-form-item v-for="f in missing" :key="f.key" :label="f.title"
              ><el-input
                v-if="f.key === 'age'"
                v-model="input[f.key]"
                inputmode="numeric"
                maxlength="3"
                placeholder="周岁" />
              <el-select v-else v-model="input[f.key]" clearable placeholder="未核实请留空"
                ><el-option
                  v-for="(label, k) in options[f.key]"
                  :key="k"
                  :label="label"
                  :value="k" /></el-select></el-form-item
          ></template>
          <el-form-item :label="action === 'VERIFY' ? '核验依据' : '意见'"
            ><el-input v-model="opinion" maxlength="1000" type="textarea"
          /></el-form-item>
          <template v-if="action === 'REVIEW'"
            ><el-form-item label="建议措施"
              ><el-input v-model="measures" maxlength="1000" type="textarea" /></el-form-item
            ><el-form-item label="下次评估时间"
              ><el-date-picker
                type="date"
                v-model="nextDate"
                value-format="YYYY-MM-DD" /></el-form-item
          ></template>
          <el-button type="primary" :loading="busy" @click="submit()"
            >提交{{ kinds[action] }}</el-button
          ></el-form
        >
      </section>
      <h3>核验与复核记录</h3>
      <p v-if="!detail.reviews.length">暂无记录</p>
      <section v-for="r in detail.reviews" :key="r.id" class="factor">
        <div class="care-line">
          <strong>{{ kinds[r.kind] }} · {{ r.reviewer || '待处理' }}</strong
          ><small>评估 #{{ r.assessment_id }} · {{ stamp(r.reviewed_at || r.create_time) }}</small>
        </div>
        <p>{{ r.opinion }}</p>
        <p v-if="r.measures">建议措施　{{ r.measures }}</p>
        <p v-if="r.next_date">下次评估　{{ r.next_date }}</p>
      </section>
    </template></template
  >
</template>
<style scoped>
.dimensions {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(255px, 100%), 1fr));
  gap: 12px;
  margin: 16px 0;
}
.factor {
  background: var(--el-fill-color-light);
  border-radius: 12px;
  padding: 14px;
  margin-top: 8px;
  overflow-wrap: anywhere;
}
.factor .el-progress {
  margin: 10px 0;
}
.factor p {
  margin: 6px 0;
}
h3 {
  margin: 10px 0;
}
</style>
