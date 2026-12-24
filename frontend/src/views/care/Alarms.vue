<script setup lang="ts">
import CareList from './CareList.vue'
import DispatchPosition from './DispatchPosition.vue'
import DispatchTravel from './DispatchTravel.vue'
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
const reminder = '紧急救助优先，不要等护工或填写表单后才求助。'
const guidance = '如在现场，先确认意识和呼吸，不要贸然扶起或搬动老人。意识不清、呼吸异常或伤情严重时立即拨打 120，并遵循急救人员指导。不要等待陪护抵达。'
const eventGuidance = computed(() => !detail.value?.alert_type || detail.value.alert_type === 'FALL' ? guidance : '紧急救助优先；危及生命或伤情严重时立即拨打120并遵循专业急救人员指导，不要等待陪护。')
const guideUrl = 'https://ncncd.chinacdc.cn/xzzq/202409/t20240923_311832.htm'
const assessment = ref({ consciousness: '', breathing: '', injury: '', emergencyCall: '' })
const needsAssessment = computed(() => actions.value.some(a => a === 'FALL' || a === 'EMERGENCY'))
const familyActive = computed(() => !['已完成', '已处置'].includes(detail.value?.label || ''))
const familyDispatch = computed(() => {
  const d = detail.value
  if (!d) return ''
  if (d.arrived_at) return (d.ownerName || '陪护人员') + ' 已确认到场'
  if (!d.responded_at) return d.ownerName ? '已指派 ' + d.ownerName + '，等待确认接单' : '正在安排响应人员'
  const who = d.ownerName || '陪护人员'
  if (!d.eta) return who + ' 已接单，预计抵达时间待核实，可联系主管跟进'
  const delta = Date.parse(d.eta) - Date.parse(d.serverTime || '')
  if (!Number.isFinite(delta)) return who + ' 已接单，预计到达 ' + stamp(d.eta)
  return delta <= 0 ? who + ' 已接单，预计时间已过，尚未确认到场' :
    who + (d.departed_at ? ' 已出发' : ' 已接单') + '，预计约 ' + Math.ceil(delta / 60000) + ' 分钟抵达（非承诺）'
})
const showDetail = (id: string) => router.push({ path: '/care/alerts', query: { id } })
const { refresh, failed, busy } = useRefresh(load, 5000)
watch(
  () => route.fullPath,
  () => {
    detail.value = undefined
    note.value = ''
    visit.value = undefined
    etaMinutes.value = undefined
    etaMode.value = ''
    assessment.value = { consciousness: '', breathing: '', injury: '', emergencyCall: '' }
    transferOwner.value = undefined
    severity.value = 'PENDING'
    void refresh()
  },
)
watch(page, load)
async function act(action: string) {
  if (!detail.value || saving.value) return
  let submittedNote = note.value.trim()
  let acceptedEta: number | undefined
  if (action === 'ACCEPT') {
    if (!etaMode.value) return ElMessage.warning('请明确预计到场情况')
    if (etaMode.value === 'ETA') {
      if (!etaMinutes.value || etaMinutes.value < 1) return ElMessage.warning('请填写预计到达分钟数')
      acceptedEta = etaMinutes.value
    } else if (etaMode.value === 'ONSITE') {
      acceptedEta = 0
    } else if (!submittedNote) {
      return ElMessage.warning('请填写暂无法确定抵达时间的原因，主管将跟进')
    }
  }
  if (action === 'FALL' || action === 'EMERGENCY') {
    const a = assessment.value
    if (!a.consciousness || !a.breathing || !a.injury || !a.emergencyCall)
      return ElMessage.warning('请记录核实情况；未知可选待核实，紧急时请先求助')
    submittedNote = ['现场核实（人工观察）', '意识：'+a.consciousness, '呼吸：'+a.breathing,
      '伤情：'+a.injury, '120 联络：'+a.emergencyCall, submittedNote && '补充说明：'+submittedNote].filter(Boolean).join('；')
  }
  if (!['ACCEPT', 'LINK'].includes(action) && !submittedNote)
    return ElMessage.warning('请填写本次处理说明')
  if (submittedNote.length > 1000) return ElMessage.warning('完整处理说明最多1000字，请精简补充说明')
  saving.value = true
  try {
    await post('/alert/' + detail.value.id + '/workflow', {
      action,
      note: submittedNote,
      expectedNode: node.value,
      expectedVersion: detail.value.dispatch_version,
      severity: action === 'FALL' ? severity.value : undefined,
      visitId: visit.value,
      ownerUserId: transferOwner.value || undefined,
      depart: action === 'ACCEPT' && etaMode.value !== 'ONSITE' && departOnAccept.value,
      etaMinutes: action === 'ACCEPT' ? acceptedEta : undefined,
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
const etaMode = ref<'' | 'ETA' | 'ONSITE' | 'UNKNOWN'>('')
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
        <p v-if="!family || !familyActive">当前负责人 {{ detail.ownerName || '待指派' }}<span v-if="detail.responded_at"> · 已接单 {{ stamp(detail.responded_at) }}</span><span v-if="detail.departed_at"> · 已出发 {{ stamp(detail.departed_at) }}</span><span v-if="detail.arrived_at"> · 已到场 {{ stamp(detail.arrived_at) }}</span><span v-else-if="detail.eta"> · {{ detail.serverTime && detail.eta <= detail.serverTime ? '尚未确认到场，原预计' : '预计到达' }} {{ stamp(detail.eta) }}</span><span v-else-if="detail.responded_at"> · 预计到达时间待更新</span></p>
        <p v-if="detail.eta && !detail.arrived_at">
          到达时间由陪护填写<span v-if="detail.eta_updated_at"> · 更新于 {{ stamp(detail.eta_updated_at) }}</span>
        </p>
        <DispatchPosition v-if="detail.dispatchLocation && !failed" :position="detail.dispatchLocation" />
        <el-button v-if="['admin','staff'].includes(role()) && ['FOLLOW','CLOSED'].includes(node) && detail.verified_as === 'FALL'" type="primary" link @click="router.push({ path: '/home/elder/fall-record', query: { elderId: detail.elder_id, alertId: detail.id } })">查看对应跌倒记录</el-button>
      </section>
      <section v-if="family && familyActive" class="care-panel urgent-family-card">
        <h3>应急响应</h3>
        <p class="family-response-status">{{ familyDispatch }}</p>
        <p v-if="detail.ownerPhone">联系当前陪护：<a :href="detail.demo ? undefined : 'tel:' + detail.ownerPhone">{{ detail.ownerPhone }}</a></p>
        <el-alert type="warning" :closable="false" show-icon :title="eventGuidance" />
        <p class="guide-actions">
          <el-button v-if="!detail.demo" type="danger" tag="a" href="tel:120">紧急情况拨打 120</el-button>
          <el-tag v-else type="info">演示模式 · 不会拨打真实急救电话</el-tag>
          <a :href="guideUrl" target="_blank" rel="noopener noreferrer">中国疾控中心 · 跌倒救助指引</a>
        </p>
        <small>预计到场时间仅供参考；出现危急情况请立即联系专业急救。</small>
      </section>
      <section v-if="family" class="care-panel">
        <h3>处理进度</h3>
        <el-timeline style="padding: 16px 0 0 6px">
          <el-timeline-item v-for="(step, i) in detail.progress" :key="i" :timestamp="stamp(step.create_time)">
            {{ step.public_text }}
          </el-timeline-item>
        </el-timeline>
      </section>
      <DispatchTravel
        v-if="detail.destination || detail.canShareLocation"
        :key="detail.id"
        :id="detail.id"
        :version="detail.dispatch_version"
        :destination="detail.destination"
        :can-share="detail.canShareLocation"
        :worker="worker"
        :can-configure="role() === 'admin' || role() === 'supervisor'"
        @refresh="refresh"
      />
      <section v-if="detail.case?.id" class="care-panel">
        <h3>后续照护档案</h3>
        <p>{{ detail.case.state === 'ARCHIVED' ? '照护已归档' : '照护进行中' }} · 计划版本 {{ detail.case.plan_version }}</p>
        <el-button type="primary" plain @click="router.push('/care/cases/' + detail.case.id)">查看档案</el-button>
      </section>
      <div v-if="!family" class="care-grid">
        <section class="care-panel" v-if="node !== 'CLOSED' && detail.canAct">
          <h3>记录处置</h3>
          <div v-if="needsAssessment" class="incident-checklist">
            <el-alert type="warning" show-icon :closable="false" :title="eventGuidance" />
            <p class="guide-actions">
              <el-button v-if="!detail.demo" type="danger" tag="a" href="tel:120">紧急情况拨打 120</el-button>
              <el-tag v-else type="info">演示模式 · 不会拨打真实急救电话</el-tag>
              <a :href="guideUrl" target="_blank" rel="noopener noreferrer">急救指导来源</a>
            </p>
            <h4>现场核实清单（记录人工观察，不作医疗诊断）</h4>
            <el-form label-position="top" class="assessment-grid">
              <el-form-item label="意识">
                <el-radio-group v-model="assessment.consciousness">
                  <el-radio value="清醒">清醒</el-radio><el-radio value="意识不清或无反应">意识不清或无反应</el-radio><el-radio value="待核实">待核实</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item label="呼吸">
                <el-radio-group v-model="assessment.breathing">
                  <el-radio value="正常">正常</el-radio><el-radio value="异常或未见正常呼吸">异常或未见正常呼吸</el-radio><el-radio value="待核实">待核实</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item label="伤情观察">
                <el-radio-group v-model="assessment.injury">
                  <el-radio value="未观察到明显伤情">未观察到明显伤情</el-radio><el-radio value="明显或疑似严重伤情">明显或疑似严重伤情</el-radio><el-radio value="待核实">待核实</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item label="120 联络情况">
                <el-radio-group v-model="assessment.emergencyCall">
                  <el-radio value="已拨打">已拨打</el-radio><el-radio value="已请他人拨打">已请他人拨打</el-radio><el-radio value="暂未拨打">暂未拨打</el-radio><el-radio value="待核实">待核实</el-radio>
                </el-radio-group>
              </el-form-item>
            </el-form>
            <el-alert v-if="assessment.consciousness==='意识不清或无反应' || assessment.breathing==='异常或未见正常呼吸' || assessment.injury==='明显或疑似严重伤情'" type="error" :closable="false" title="存在危急征象，请先拨打120并按急救人员指导处理，不要等表单填写完成。" show-icon />
          </div>
          <div v-if="worker && node==='WAIT'" class="response-options">
            <h4>确认到场计划</h4>
            <el-radio-group v-model="etaMode" class="eta-choices">
              <el-radio value="ETA">预计抵达</el-radio>
              <el-radio value="ONSITE">已在现场</el-radio>
              <el-radio value="UNKNOWN">暂无法确定（主管跟进）</el-radio>
            </el-radio-group>
            <div v-if="etaMode==='ETA'" class="care-tools">
              <el-input-number v-model="etaMinutes" :min="1" :max="1440" placeholder="分钟" /><span>分钟（预计）</span>
            </div>
            <el-checkbox v-if="etaMode && etaMode!=='ONSITE'" v-model="departOnAccept">接单并出发</el-checkbox>
            <p v-if="etaMode==='UNKNOWN'">请在下方说明原因，接单后自动提醒主管核实。</p>
          </div>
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
            <el-input-number v-if="node !== 'WAIT'" v-model="etaMinutes" :min="1" :max="1440" placeholder="预计分钟" />
            <el-button v-if="node !== 'WAIT'" :disabled="saving || !etaMinutes" @click="dispatchAction('ETA')">更新预计</el-button>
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
          <div v-if="detail.voiceReports?.length">
            <h3>老人语音转写</h3>
            <p v-for="(report, index) in detail.voiceReports" :key="index">
              {{ stamp(report.created_at) }} · {{ report.transcript }}
            </p>
          </div>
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


<style scoped>
.urgent-family-card { border: 1px solid #f3d19e; background: #fffaf2; }
.family-response-status { color: #24435d; font-size: 1.15rem; font-weight: 700; line-height: 1.6; }
.guide-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin: 12px 0; }
.guide-actions a { color: #2167af; text-decoration: underline; }
.response-options, .incident-checklist { margin: 12px 0; padding: 12px; background: #f5f8fc; border-radius: 8px; }
.eta-choices { display: flex; flex-wrap: wrap; }
.assessment-grid { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 4px 12px; }
.assessment-grid :deep(.el-radio-group) { display: flex; flex-wrap: wrap; align-items: center; }
.assessment-grid :deep(.el-radio) { margin-right: 12px; white-space: normal; height: auto; min-height: 32px; }
@media (max-width: 768px) {
  .assessment-grid { grid-template-columns: minmax(0,1fr); }
  .eta-choices { display: grid; grid-template-columns: 1fr; }
}
</style>
