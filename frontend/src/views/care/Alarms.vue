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
  requestId,
  familySelection,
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
  severity = ref('PENDING'),
  saving = ref(false),
  visit = ref<number>(),
  node = computed(() => detail.value?.workflow_node)
const worker = role() === 'caregiver'
const actions = computed(() => {
  if (node.value === 'WAIT' && !worker) return []
  if (node.value === 'HANDLE' && detail.value?.verified_as === 'UNREACHABLE')
    return ['FALL', 'EMERGENCY', 'FALSE_ALARM']
  return available(node.value, detail.value?.canReview)
})
let sequence = 0
async function load() {
  if (route.path !== '/care/alerts') return
  const current = ++sequence
  const id = route.query.id
  if (id) {
    try {
      const item = await get<Alarm>('/alert/' + id + '/timeline')
      if (current !== sequence || id !== route.query.id) return
      detail.value = item
      if (family) familySelection.value = item.elderId
    } catch (error) {
      if (current === sequence) detail.value = undefined
      throw error
    }
  } else {
    const list = await get<Items>('/work-center/items', {
      type: 'ALERT',
      tab: 'related',
      elderId: route.query.elderId,
      page: page.value,
    })
    if (current !== sequence) return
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
    etaMinutes.value = undefined
    transferOwner.value = undefined
    severity.value = 'PENDING'
    void refresh()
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
      expectedVersion: detail.value.dispatch_version,
      severity: action === 'FALL' ? severity.value : undefined,
      visitId: visit.value,
      ownerUserId: transferOwner.value || undefined,
      depart: action === 'ACCEPT' && departOnAccept.value,
      etaMinutes: action === 'ACCEPT' ? etaMinutes.value : undefined,
      requestId: requestId(),
    } satisfies WorkflowCommand)
    note.value = ''
    ElMessage.success('已记录' + labels[action])
    changed()
  } finally {
    saving.value = false
    await refresh()
  }
}
const transferOwner = ref<number>()
const etaMinutes = ref<number>()
const departOnAccept = ref(true)
async function dispatchAction(action: 'DEPART' | 'ETA' | 'ARRIVE' | 'TRANSFER' | 'HANDOVER') {
  if (!detail.value || saving.value) return
  if (action === 'TRANSFER' && !transferOwner.value) return ElMessage.warning('请选择改派护工')
  if (action === 'ETA' && (!etaMinutes.value || etaMinutes.value < 1)) return ElMessage.warning('请填写预计分钟数')
  if (action === 'HANDOVER' && !note.value.trim()) return ElMessage.warning('请填写交接或安全结论')
  saving.value = true
  try {
    await post('/alert/' + detail.value.id + '/workflow', {
      action, note: note.value, expectedNode: node.value, expectedVersion: detail.value.dispatch_version,
      ownerUserId: transferOwner.value, etaMinutes: etaMinutes.value, requestId: requestId(),
    })
    note.value = ''
    changed()
  } finally {
    saving.value = false
    await refresh()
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
              :href="detail.demo ? undefined : 'tel:' + detail.contact_phone"
              >联系老人 {{ detail.contact_phone }}</a
            >
          </p>
          <p v-for="(contact, i) in detail.contacts" :key="i">
            紧急联系人 {{ contact.name }} {{ contact.relationship }}
            <a :href="detail.demo ? undefined : 'tel:' + contact.phone">{{ contact.phone }}</a>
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
        <p>当前负责人 {{ detail.ownerName || '待指派' }}<span v-if="detail.responded_at"> · 已接单 {{ stamp(detail.responded_at) }}</span><span v-if="detail.departed_at"> · 已出发 {{ stamp(detail.departed_at) }}</span><span v-if="detail.arrived_at"> · 已到场 {{ stamp(detail.arrived_at) }}</span><span v-else-if="detail.eta"> · {{ detail.serverTime && detail.eta <= detail.serverTime ? '尚未确认到场，原预计' : '预计到达' }} {{ stamp(detail.eta) }}</span><span v-else-if="detail.responded_at"> · 预计到达时间待更新</span></p>
        <el-button v-if="['admin','staff'].includes(role()) && ['FOLLOW','CLOSED'].includes(node) && detail.verified_as === 'FALL'" type="primary" link @click="router.push({ path: '/home/elder/fall-record', query: { elderId: detail.elder_id, alertId: detail.id } })">查看对应跌倒记录</el-button>
      </section>
      <section v-if="family" class="care-panel">
        <h3>处理进度</h3>
        <el-timeline style="padding: 16px 0 0 6px">
          <el-timeline-item v-for="(step, i) in detail.progress" :key="i" :timestamp="stamp(step.create_time)">
            {{ step.public_text }}
          </el-timeline-item>
        </el-timeline>
      </section>
      <section v-if="detail.case?.id" class="care-panel">
        <h3>后续照护档案</h3>
        <p>{{ detail.case.state === 'ARCHIVED' ? '照护已归档' : '照护进行中' }} · 计划版本 {{ detail.case.plan_version }}</p>
        <el-button type="primary" plain @click="router.push('/care/cases/' + detail.case.id)">查看档案</el-button>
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
          <el-radio-group v-if="actions.includes('FALL')" v-model="severity"
            ><el-radio value="PENDING">程度待评估</el-radio><el-radio value="MILD">轻度跌倒</el-radio><el-radio value="MODERATE">中度</el-radio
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
        </section>
        <section v-if="!family && detail.canAct && node !== 'CLOSED'" class="care-panel">
          <div v-if="worker && !detail.arrived_at && ['WAIT', 'VERIFY', 'HANDLE'].includes(node || '')" class="care-tools">
            <el-input-number v-model="etaMinutes" :min="node === 'WAIT' ? 0 : 1" :max="1440" placeholder="预计分钟" />
            <el-checkbox v-if="node === 'WAIT'" v-model="departOnAccept">接单并出发</el-checkbox>
            <small v-if="node === 'WAIT'">填 0 表示已在现场，留空表示时间待定</small>
            <el-button v-else :disabled="saving || !etaMinutes" @click="dispatchAction('ETA')">更新预计</el-button>
            <el-button v-if="node !== 'WAIT' && !detail.departed_at" :disabled="saving" @click="dispatchAction('DEPART')">记录出发</el-button>
            <el-button v-if="node !== 'WAIT'" :disabled="saving" @click="dispatchAction('ARRIVE')">确认到场</el-button>
          </div>
          <div v-if="detail.canDispatch && ['WAIT','VERIFY','HANDLE'].includes(node || '')" class="care-tools">
            <el-select v-model="transferOwner" clearable placeholder="选择改派护工"><el-option v-for="person in detail.candidates || []" :key="person.user_id" :label="person.name" :value="person.user_id" /></el-select>
            <el-button :disabled="saving || !note.trim()" @click="act('TAKEOVER')">主管介入</el-button>
            <el-button :disabled="saving || !transferOwner || !note.trim()" @click="dispatchAction('TRANSFER')">改派</el-button>
          </div>
          <div v-if="node === 'HANDLE' && detail.arrived_at" class="care-tools">
            <el-button :disabled="saving || !note.trim()" @click="dispatchAction('HANDOVER')">记录交接结论</el-button>
          </div>
          <p v-if="node === 'REVIEW' && !detail.canReview">等待其他主管或管理员复核</p>
          <div class="care-tools">
            <el-button
              :disabled="saving"
              v-for="a in worker && ['WAIT', 'VERIFY', 'HANDLE'].includes(node || '') ? ['CONTACT', 'ASSIST', 'DECLINE'] : ['CONTACT', 'ASSIST']"
              :key="a"
              @click="act(a)"
              >{{ labels[a] }}</el-button
            >
          </div>
          <div class="care-tools" v-if="manager() && !detail.visit_id">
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
