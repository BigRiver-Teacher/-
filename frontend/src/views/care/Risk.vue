<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, useRefresh } from './api'
import {
  grades,
  colors,
  trends,
  scoreText,
  changeText,
  factors,
  rulesText,
  type RiskList,
} from './risk'
import CareList from './CareList.vue'
import StatsCard from '@/components/StatsCard.vue'
import RiskChart from './RiskChart.vue'
import RiskDetailPane from './RiskDetail.vue'
const route = useRoute(),
  router = useRouter()
const name = ref(''),
  caregiver = ref(''),
  grade = ref(''),
  trend = ref(''),
  tab = ref('all'),
  page = ref(1),
  data = ref<RiskList>(),
  rulesOpen = ref(false)
const id = computed(() => Number(route.query.id) || 0)
let version = 0
async function load() {
  if (route.path !== '/care/risk') return
  const n = ++version
  const result = await get<RiskList>('/risk/assessments', {
    pendingReview: tab.value === 'review',
    name: name.value,
    caregiver: caregiver.value,
    grade: grade.value,
    trend: trend.value,
    page: page.value,
    size: 20,
  })
  if (n === version) data.value = result
}
const { refresh, busy, failed } = useRefresh(load)
watch([tab, name, caregiver, grade, trend], () => {
  page.value = 1
  void load()
})
watch(page, load)
function open(elder?: number) {
  router.push({ path: '/care/risk', query: { id: elder } })
}
function reset() {
  page.value = 1
  grade.value = ''
  trend.value = ''
  name.value = ''
  caregiver.value = ''
}
function showReviews() {
  tab.value = 'review'
  reset()
}
function choose(key: string) {
  grade.value = key === grade.value ? '' : key
  tab.value = 'all'
}
</script>
<template>
  <CareList
    title="老人风险管理"
    icon="Warning"
    table-title="风险评估记录"
    :total="data?.total || 0"
    :page-size="20"
    v-model:page="page"
    @reset="reset"
  >
    <template #actions>
      <el-button icon="Document" @click="rulesOpen = true">评分规则</el-button>
      <el-button type="primary" plain :loading="busy" @click="refresh"
        ><el-icon><Refresh /></el-icon>刷新总览</el-button
      >
    </template>
    <template #overview>
      <el-alert v-if="failed" type="error" title="无法读取风险总览，请刷新重试" />
      <el-alert
        type="info"
        show-icon
        :closable="false"
        title="演示规则，供照护管理参考，不用于诊断或决定救助顺序。"
      />
      <template v-if="data">
        <div class="care-kpis risk-stats">
          <button
            v-for="(label, k) in grades"
            :key="k"
            class="kpi"
            :style="{ color: colors[k] }"
            :aria-pressed="grade === k"
            @click="choose(k)"
          >
            <StatsCard
              :label="label"
              :value="data.counts[k] || 0"
              :icon-component="k === 'PENDING' ? 'Clock' : k === 'LOW' ? 'CircleCheck' : 'Warning'"
              :icon-color="colors[k]"
              :icon-bg-color="colors[k] + '15'"
            />
          </button>
          <button class="kpi" :aria-pressed="tab === 'review'" @click="showReviews">
            <StatsCard
              label="待复核"
              :value="data.reviews"
              icon-component="DocumentChecked"
              icon-color="#409eff"
              icon-bg-color="#ecf5ff"
            />
          </button>
          <StatsCard
            label="近 30 天上升"
            :value="data.rising"
            icon-component="TrendCharts"
            icon-color="#e6a23c"
            icon-bg-color="#fdf6ec"
          />
        </div>
        <div class="care-grid">
          <section class="care-panel">
            <h3>风险等级分布</h3>
            <RiskChart :counts="data.counts" />
          </section>
          <section class="care-panel">
            <h3>近 30 天每日评估均分</h3>
            <small>每人每天取最后一次完整评估</small
            ><RiskChart
              v-if="Object.keys(data.series).length"
              :dates="Object.keys(data.series)"
              :scores="Object.values(data.series).map((x) => +x.toFixed(1))"
            /><el-empty v-else description="暂无完整评分" :image-size="85" />
          </section>
        </div>
        <el-tabs v-model="tab"
          ><el-tab-pane name="all" label="老人风险列表" /><el-tab-pane
            name="review"
            label="风险复核管理"
        /></el-tabs>
      </template>
    </template>
    <template #filters>
      <el-form-item label="老人姓名"
        ><el-input placeholder="老人姓名" clearable v-model="name"
      /></el-form-item>
      <el-form-item label="主责护工"
        ><el-input placeholder="主责护工" clearable v-model="caregiver"
      /></el-form-item>
      <el-form-item label="风险等级"
        ><el-select v-model="grade" clearable placeholder="风险等级"
          ><el-option v-for="(v, k) in grades" :key="k" :label="v" :value="k" /></el-select
      ></el-form-item>
      <el-form-item label="风险趋势"
        ><el-select v-model="trend" clearable placeholder="风险趋势"
          ><el-option v-for="(v, k) in trends" :key="k" :label="v" :value="k" /></el-select
      ></el-form-item>
    </template>
    <template #table>
      <el-table
        class="desk"
        :data="data?.list || []"
        stripe
        border
        row-key="id"
        empty-text="暂无匹配记录"
        @row-click="(row) => open(row.id)"
      >
        <el-table-column prop="name" label="姓名" min-width="105" /><el-table-column
          label="主责护工"
          min-width="110"
          ><template #default="{ row }">{{
            row.primaryName || '未指定'
          }}</template></el-table-column
        >
        <el-table-column label="风险评分" min-width="150"
          ><template #default="{ row }"
            ><b :style="{ color: colors[row.grade] }">{{ scoreText(row) }}</b></template
          ></el-table-column
        >
        <el-table-column label="趋势" width="100"
          ><template #default="{ row }">{{ changeText(row.delta) }}</template></el-table-column
        >
        <el-table-column label="主要因素" align="left" min-width="190"
          ><template #default="{ row }">{{ factors(row.basis) }}</template></el-table-column
        >
        <el-table-column label="操作" width="100" fixed="right"
          ><template #default="{ row }"
            ><el-button link type="primary" @click.stop="open(row.id)">{{
              row.reviewId ? '待复核' : '查看详情'
            }}</el-button></template
          ></el-table-column
        ></el-table
      > </template
    ><template #cards>
      <article v-for="r in data?.list" :key="r.id" class="care-panel">
        <h3>{{ r.name }} · {{ r.primaryName || '未指定主责' }}</h3>
        <b :style="{ color: colors[r.grade] }">{{ scoreText(r) }}　{{ changeText(r.delta) }}</b>
        <p>{{ factors(r.basis) }}</p>
        <el-button link type="primary" @click="open(r.id)">{{
          r.reviewId ? '待复核' : '查看详情'
        }}</el-button>
      </article>
    </template>
    <template #dialogs>
      <template v-if="data">
        <el-dialog class="care-overlay" v-model="rulesOpen" title="评分规则" width="min(620px,94vw)"
          ><p>{{ data.rules.version }} · 演示规则，供照护管理参考</p>
          <section v-for="r in rulesText(data.rules)" :key="r.title" class="rule">
            <div class="care-line">
              <b>{{ r.title }}</b
              ><strong>{{ r.points }} 分</strong>
            </div>
            {{ r.reason }}
          </section>
          <p>
            低风险 0–39，中风险 40–69，高风险 70–84，极高风险 85–100。各维按权重等比换算后四舍五入。
          </p>
          <p>
            缺一项即待评估。仅统计确认的跌倒，未采集病史需核实。排除模拟数据及随机评分。核验资料有有效期，原始有效资料优先。
          </p></el-dialog
        >
      </template>
      <el-drawer
        class="care-overlay"
        :model-value="!!id"
        size="min(740px,100vw)"
        title="风险评估详情"
        destroy-on-close
        @close="open()"
        ><RiskDetailPane v-if="id" :key="id" :id="id"
      /></el-drawer>
    </template>
  </CareList>
</template>
<style scoped>
@media (min-width: 769px) {
  .care-page :deep(.care-filters .el-input),
  .care-page :deep(.care-filters .el-select) {
    width: 140px;
  }
}
.risk-stats {
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 12px;
}
.kpi {
  padding: 0;
  font-family: inherit;
  line-height: inherit;
  border: 0;
  background: transparent;
  border-radius: 12px;
  text-align: left;
  color: var(--el-color-primary);
  cursor: pointer;
}
.kpi[aria-pressed='true'],
.kpi:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 1px;
}
.kpi:hover {
  box-shadow: var(--card-shadow-hover);
}
.kpi :deep(.stat-card) {
  cursor: pointer;
}
.risk-stats :deep(.stat-card) {
  padding: 16px 12px;
  height: 100%;
}
.risk-stats :deep(.stat-icon) {
  width: 34px;
  height: 34px;
  margin-right: 8px;
  font-size: 20px;
}
@media (max-width: 1450px) {
  .risk-stats :deep(.stat-icon) {
    display: none;
  }
  .risk-stats :deep(.stat-card) {
    text-align: center;
    justify-content: center;
  }
}
@media (max-width: 1150px) {
  .risk-stats {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}
@media (max-width: 650px) {
  .risk-stats {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .risk-stats > :last-child {
    grid-column: 1 / -1;
  }
  .risk-stats :deep(.stat-card) {
    padding: 12px 4px;
  }
}
.rule {
  margin: 14px 0;
  border-bottom: 1px solid #e2eaf3;
  padding-bottom: 10px;
}
.desk :deep(tr) {
  cursor: pointer;
}
</style>
