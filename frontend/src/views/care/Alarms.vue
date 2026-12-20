<script setup lang="ts">
import CareList from './CareList.vue'
import ManagementHeader from '@/components/ManagementHeader.vue'
import type { WorkflowCommand } from './requests'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  get,
  post,
  useRefresh,
  role,
  manager,
  changed,
  stamp,
  type Items,
  type WorkItem,
} from './api'
import { type Alarm, labels, alarmNodes, sources, available } from './alarm'
const route = useRoute(),
  router = useRouter(),
  family = role() === 'elder',
  rows = ref<WorkItem[]>([]),
  detail = ref<Alarm>(),
  page = ref(1),
  total = ref(0)
const note = ref(''),
  severity = ref('MILD'),
  saving = ref(false),
  visit = ref<number>(),
  node = computed(() => detail.value?.workflow_node)
const actions = computed(() => available(node.value, detail.value?.canReview))
async function load() {
  if (route.path !== '/care/alerts') return
  const id = route.query.id
  if (id) {
    const item = await get<Alarm>('/alert/' + id + '/timeline')
    if (id === route.query.id) detail.value = item
  } else {
    const list = await get<Items>('/work-center/items', {
      type: 'ALERT',
      tab: 'related',
      elderId: route.query.elderId,
      page: page.value,
    })
    rows.value = list.list
    total.value = list.total
  }
}
const title = family ? '求助进度' : '告警处置'
const reminder = '遇到紧急情况，请先救助并及时联络。任何环节均可拨打 120。'
const showDetail = (id: string) => router.push({ path: '/care/alerts', query: { id } })
const { refresh, failed, busy } = useRefresh(load)
watch(
  () => route.fullPath,
  () => {
    detail.value = undefined
    note.value = ''
    visit.value = undefined
    void load()
  },
)
watch(page, load)
async function act(action: string) {
  if (!detail.value || saving.value) return
  if (!['ACCEPT', 'LINK'].includes(action) && !note.value.trim())
    return ElMessage.warning('请填写本次处理说明')
  saving.value = true
  try {
    await post('/alert/' + detail.value.id + '/workflow', {
      action,
      note: note.value,
      expectedNode: node.value,
      severity: severity.value,
      visitId: visit.value,
    } satisfies WorkflowCommand)
    note.value = ''
    ElMessage.success('已记录' + labels[action])
    changed()
  } finally {
    saving.value = false
    await load()
  }
}
</script>
<template>
  <CareList
    v-if="!route.query.id"
    :title="title"
    icon="Bell"
    :table-title="family ? '求助记录' : '告警事件列表'"
    :cards-only="family"
    :total="total"
    :page-size="20"
    v-model:page="page"
  >
    <template #actions
      ><el-button type="primary" plain :loading="busy" @click="refresh"
        ><el-icon><Refresh /></el-icon>刷新</el-button
      ></template
    >
    <template #overview>
      <el-alert show-icon type="warning" :closable="false" :title="reminder" />
      <el-alert v-if="failed" type="error" title="读取失败，请刷新" />
    </template>
    <template #table>
      <el-table :data="rows" row-key="id" stripe border empty-text="暂无业务告警">
        <el-table-column prop="id" label="告警编号" min-width="192" />
        <el-table-column prop="name" label="老人姓名" min-width="125" />
        <el-table-column label="事项时间" min-width="170"
          ><template #default="{ row }">{{ stamp(row.created) }}</template></el-table-column
        >
        <el-table-column label="处置进度" min-width="135"
          ><template #default="{ row }"
            ><el-tag
              :type="row.urgent ? 'danger' : row.node === 'CLOSED' ? 'success' : 'warning'"
              >{{ row.label }}</el-tag
            ></template
          ></el-table-column
        >
        <el-table-column label="操作" fixed="right" width="110"
          ><template #default="{ row }"
            ><el-button link type="primary" @click="showDetail(row.id)"
              >查看进度</el-button
            ></template
          ></el-table-column
        >
      </el-table>
    </template>
    <template #cards>
      <article class="care-tile" :class="{ emergency: r.urgent }" v-for="r in rows" :key="r.id">
        <div>
          <small>{{ stamp(r.created) }} · #{{ r.id }}</small>
          <h3>
            {{ r.name }}　<strong>{{ r.label }}</strong>
          </h3>
        </div>
        <el-button type="primary" @click="showDetail(r.id)">查看进度</el-button>
      </article>
    </template>
  </CareList>
  <main v-else class="care-page">
    <ManagementHeader :title="title" icon="Bell"
      ><el-button type="primary" plain icon="Back" @click="router.push('/care/alerts')"
        >全部事件</el-button
      ></ManagementHeader
    >
    <el-alert type="warning" :closable="false" show-icon :title="reminder" />
    <el-alert v-if="failed" type="error" title="记录不存在或无权查看，请刷新" />
    <template v-if="detail">
      <section class="care-panel">
        <div class="care-line">
          <h3>
            {{ detail.elder_name || detail.name }} ·
            {{ detail.label || alarmNodes[detail.workflow_node!] }}
          </h3>
          <el-tag type="danger" v-if="detail.escalated_at"
            >已升级 {{ stamp(detail.escalated_at) }}</el-tag
          >
        </div>
        <p v-if="family">受理于 {{ stamp(detail.created) }}</p>
        <template v-else
          ><p>{{ sources[detail.business_source!] }} · {{ detail.description }}</p>
          <p>
            {{ detail.location }}　<a
              v-if="detail.contact_phone"
              :href="'tel:' + detail.contact_phone"
              >联系老人 {{ detail.contact_phone }}</a
            >
          </p>
          <p v-for="(contact, i) in detail.contacts" :key="i">
            紧急联系人 {{ contact.name }} {{ contact.relationship }}
            <a :href="'tel:' + contact.phone">{{ contact.phone }}</a>
          </p>
          <el-button
            v-if="detail.visit_id"
            link
            type="primary"
            @click="
              router.push({
                path: '/care/visits',
                query: { id: detail.visit_id, elderId: detail.elder_id },
              })
            "
            >关联服务 #{{ detail.visit_id }}</el-button
          >
          <p v-if="detail.detection_task_id" style="overflow-wrap: anywhere">
            任务 {{ detail.detection_task_id }} · 事件 #{{ detail.event_id }} · 第
            {{ detail.start_frame }} 至 {{ detail.end_frame }} 帧 · 置信度
            {{ ((detail.confidence || 0) * 100).toFixed(1) }}% ·
            {{ detail.model_version || '模型版本未记录' }}
          </p>
          <small
            >接单期限 {{ stamp(detail.response_due) }}　<span v-if="detail.follow_due"
              >回访期限 {{ stamp(detail.follow_due) }}</span
            ></small
          ></template
        >
      </section>
      <div v-if="!family" class="care-grid">
        <section class="care-panel" v-if="node !== 'CLOSED' && detail.canAct">
          <h3>记录处置</h3>
          <el-input
            v-model="note"
            style="margin: 14px 0"
            type="textarea"
            :rows="4"
            :maxlength="node === 'FOLLOW' ? 500 : 1000"
            placeholder="填写核实依据、误报原因、应急措施、复核意见或回访建议"
          />
          <el-radio-group v-if="node === 'VERIFY'" v-model="severity"
            ><el-radio value="MILD">轻度跌倒</el-radio><el-radio value="MODERATE">中度</el-radio
            ><el-radio value="SEVERE">重度</el-radio></el-radio-group
          >
          <div class="care-tools">
            <el-button
              :disabled="saving"
              v-for="a in actions"
              :key="a"
              :type="a === 'RETURN' || a === 'FALSE_ALARM' ? 'warning' : 'primary'"
              @click="act(a)"
              >{{ labels[a] }}</el-button
            >
          </div>
          <p v-if="node === 'REVIEW' && !detail.canReview">等待其他主管或管理员复核</p>
          <div class="care-tools">
            <el-button
              :disabled="saving"
              v-for="a in ['CONTACT', 'ARRIVE', 'ASSIST']"
              :key="a"
              @click="act(a)"
              >{{ labels[a] }}</el-button
            >
          </div>
          <div class="care-tools" v-if="!detail.visit_id">
            <el-input-number v-model="visit" :min="1" placeholder="服务单号" /><el-button
              :disabled="!visit || saving"
              @click="act('LINK')"
              >关联上门单</el-button
            >
          </div>
          <el-button
            v-if="manager() && !detail.visit_id"
            @click="
              router.push({
                path: '/care/visits',
                query: { alertId: detail.id, elderId: detail.elder_id },
              })
            "
            >创建应急上门</el-button
          >
        </section>
        <section class="care-panel">
          <h3>处置时间轴</h3>
          <el-timeline style="padding: 20px 0 0 6px"
            ><el-timeline-item
              v-for="(l, i) in detail.timeline"
              :key="i"
              :timestamp="stamp(l.create_time)"
              placement="top"
              ><strong>{{ labels[l.action] || l.action }} · {{ l.actor_name }}</strong>
              <p>{{ sources[l.note] || l.note }}</p></el-timeline-item
            ></el-timeline
          >
        </section>
      </div></template
    >
  </main>
</template>
