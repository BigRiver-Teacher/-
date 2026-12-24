<template>
  <div class="alert-list-page">
    <!-- ===== 页面标题 ===== -->
    <div class="page-header">
      <h2 class="page-title">
        <el-icon><Bell /></el-icon>
        实时告警列表
        <el-tag v-if="newAlertCount > 0" type="danger" size="large" class="new-alert-tag">
          新告警 {{ newAlertCount }}
        </el-tag>
      </h2>
      <div class="header-actions">
        <ReportAlert @created="loadAlerts" />
        <el-switch v-model="archived" active-text="历史归档" @change="switchArchive"/>
        <el-button v-if="!archived" type="primary" @click="batch('处理')">
          <el-icon><Operation /></el-icon>
          批量处理
        </el-button>
        <el-button type="primary" plain @click="batch('标记已读')">
          <el-icon><View /></el-icon>
          批量标记已读
        </el-button>
        <el-button v-if="!archived" type="danger" plain @click="batch('忽略')">
          <el-icon><CircleClose /></el-icon>
          批量忽略
        </el-button>
        <el-button type="primary" plain @click="refreshData">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
        <el-select v-model="refreshInterval" size="small" style="width: 100px; margin-left: 8px">
          <el-option label="5秒" :value="5" />
          <el-option label="10秒" :value="10" />
          <el-option label="30秒" :value="30" />
        </el-select>
      </div>
    </div>

    <!-- ===== 统计卡片 ===== -->
    <div class="stats-grid">
      <div class="stat-card total">
        <div class="stat-icon">
          <el-icon><Bell /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.total }}</div>
          <div class="stat-label">总告警数</div>
        </div>
      </div>
      <div class="stat-card pending">
        <div class="stat-icon">
          <el-icon><Warning /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.pending }}</div>
          <div class="stat-label">未处理</div>
        </div>
      </div>
      <div class="stat-card processing">
        <div class="stat-icon">
          <el-icon><Timer /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.processing }}</div>
          <div class="stat-label">处理中</div>
        </div>
      </div>
      <div class="stat-card today">
        <div class="stat-icon">
          <el-icon><Clock /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.todayNew }}</div>
          <div class="stat-label">今日新增</div>
        </div>
      </div>
    </div>

    <!-- ===== 筛选区域 ===== -->
    <div class="filter-section">
      <div class="filter-header">
        <div class="filter-title">
          <el-icon><Filter /></el-icon>
          <span>筛选条件</span>
        </div>
        <div class="filter-actions">
          <el-button type="primary" plain @click="resetFilter">
            <el-icon><Refresh /></el-icon>
            重置
          </el-button>
        </div>
      </div>
      <div class="filter-body">
        <el-form :model="filterForm" label-width="80px" inline>
          <el-form-item label="老人姓名">
            <el-input
              v-model="filterForm.elderName"
              placeholder="请输入姓名"
              clearable
              style="width: 150px"
              prefix-icon="Search"
            />
          </el-form-item>
          <el-form-item label="告警类型">
            <el-select
              v-model="filterForm.alertType"
              placeholder="全部"
              clearable
              style="width: 140px"
            >
              <el-option
                v-for="item in alertTypeOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="告警级别">
            <el-select v-model="filterForm.level" placeholder="全部" clearable style="width: 120px">
              <el-option
                v-for="item in levelOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="处理状态">
            <el-select
              v-model="filterForm.status"
              placeholder="全部"
              clearable
              style="width: 120px"
            >
              <el-option
                v-for="item in statusOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="时间范围">
            <el-date-picker
              v-model="filterForm.dateRange"
              type="daterange"
              range-separator="至"
              start-placeholder="开始"
              end-placeholder="结束"
              value-format="YYYY-MM-DD"
              style="width: 260px"
            />
          </el-form-item>
        </el-form>
      </div>
    </div>

    <!-- ===== 表格区域 ===== -->
    <div class="table-section">
      <div class="table-header">
        <div class="table-title">
          <el-icon><List /></el-icon>
          <span>告警列表</span>
          <el-tag size="small" type="info">共 {{ total }} 条</el-tag>
          <el-tag v-if="unreadCount > 0" size="small" type="danger">
            未读 {{ unreadCount }}
          </el-tag>
        </div>
        <div class="table-actions">
          <el-button size="small" @click="toggleSound">
            <el-icon><Microphone /></el-icon>
            {{ soundEnabled ? '声音开启' : '声音关闭' }}
          </el-button>
        </div>
      </div>

      <el-table
        :data="paginatedList"
        stripe
        style="width: 100%"
        row-key="id"
        border
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" :selectable="row=>!row.workflowNode" width="45" align="center" />
        <el-table-column label="序号" width="60" align="center">
          <template #default="{ $index }">
            <span style="font-size: 12px; color: #999">
              {{ (currentPage - 1) * pageSize + $index + 1 }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="elderName" label="老人姓名" width="90" align="center" />
        <el-table-column prop="alertType" label="告警类型" width="120" align="center">
          <template #default="{ row }">
            <el-tag :type="getAlertTypeColor(row.alertType)" size="small">
              {{ getAlertTypeText(row.alertType) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="level" label="告警级别" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="getLevelType(row.level)" size="small" effect="dark">
              {{ getLevelText(row.level) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="告警描述" min-width="180">
          <template #default="{ row }">
            <el-tooltip :content="row.description" placement="top">
              <span class="desc-text">{{ row.description }}</span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column prop="time" label="告警时间" width="160" align="center" />
        <el-table-column prop="location" label="位置" width="120" align="center" />
        <el-table-column prop="status" label="处理状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="getStatusType(row.status)" size="small">
              {{ getStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="300" fixed="right" align="center">
          <template #default="{ row }">
            <div class="action-buttons">
              <el-button v-if="user.userInfo?.role==='admin' && !row.archivedAt && ['resolved','ignored'].includes(row.status) && (!row.workflowNode || row.workflowNode==='CLOSED')" link @click="archive(row)" type="primary">归档</el-button>
              <el-button v-if="row.workflowNode" type="danger" link @click="$router.push({path:'/care/alerts',query:{id:row.id}})">处置流程</el-button>
              <el-button size="small" type="primary" link @click="handleView(row)">
                <el-icon><View /></el-icon>
                详情
              </el-button>
              <el-button
                v-if="!row.workflowNode && (row.status === 'pending' || row.status === 'processing')"
                size="small"
                type="success"
                link
                @click="handleProcess(row)"
              >
                <el-icon><Edit /></el-icon>
                处理
              </el-button>
              <el-button
                v-if="!row.workflowNode && row.status === 'pending'"
                size="small"
                type="info"
                link
                @click="handleIgnore(row)"
              >
                <el-icon><CircleClose /></el-icon>
                忽略
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <!-- 分页 -->
      <div class="pagination-wrapper">
        <el-pagination
          background
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[5, 10, 20, 50]"
          :total="total"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="currentPage = 1"
        >
          <template #total="{ total }">
            <span style="font-weight: 500">共 {{ total }} 条</span>
          </template>
          <template #jumper="{ go }">
            <span style="margin-left: 8px; font-size: 14px; color: #666">前往</span>
            <el-input-number
              :min="1"
              :max="Math.ceil(total / pageSize) || 1"
              :model-value="currentPage"
              @update:model-value="
                (val) => {
                  if (val >= 1 && val <= Math.ceil(total / pageSize)) go(val)
                }
              "
              size="small"
              controls-position="right"
              style="width: 60px; margin: 0 4px"
            />
            <span style="font-size: 14px; color: #666">页</span>
          </template>
        </el-pagination>
      </div>
    </div>

    <!-- ===== 查看详情弹框 ===== -->
    <el-dialog v-model="detailVisible" title="告警详情" width="560px">
      <div v-if="detailData" class="detail-content">
        <div class="detail-grid">
          <div class="detail-item">
            <span class="detail-label">老人姓名</span>
            <span class="detail-value">{{ detailData.elderName }}</span>
          </div>
          <div class="detail-item">
            <span class="detail-label">告警类型</span>
            <el-tag :type="getAlertTypeColor(detailData.alertType)" size="small">
              {{ getAlertTypeText(detailData.alertType) }}
            </el-tag>
          </div>
          <div class="detail-item">
            <span class="detail-label">告警级别</span>
            <el-tag :type="getLevelType(detailData.level)" size="small" effect="dark">
              {{ getLevelText(detailData.level) }}
            </el-tag>
          </div>
          <div class="detail-item">
            <span v-if="detailData.detectionTaskId" style="overflow-wrap:anywhere">
              检测任务 {{ detailData.detectionTaskId }} · 事件 #{{ detailData.eventId }}<br>
              第 {{ detailData.startFrame }}–{{ detailData.endFrame }} 帧 · 置信度 {{ (detailData.confidence * 100).toFixed(1) }}%
              · 模型 {{ detailData.modelVersion || '未记录' }}
            </span>
            <span class="detail-label">告警描述</span>
            <span class="detail-value">{{ detailData.description }}</span>
          </div>
          <div class="detail-item">
            <span class="detail-label">告警时间</span>
            <span class="detail-value">{{ detailData.time }}</span>
          </div>
          <div class="detail-item">
            <span class="detail-label">位置</span>
            <span class="detail-value">{{ detailData.location }}</span>
          </div>
          <div class="detail-item">
            <span class="detail-label">处理状态</span>
            <el-tag :type="getStatusType(detailData.status)" size="small">
              {{ getStatusText(detailData.status) }}
            </el-tag>
          </div>
          <div v-if="detailData.archivedAt" class="detail-item">归档人 #{{detailData.archivedBy}} · {{detailData.archivedAt}} · {{detailData.archiveReason}}</div>
          <div v-if="detailData.handler" class="detail-item">
            <span class="detail-label">处理人</span>
            <span class="detail-value">{{ detailData.handler }}</span>
          </div>
          <div v-if="detailData.handleTime" class="detail-item">
            <span class="detail-label">处理时间</span>
            <span class="detail-value">{{ detailData.handleTime }}</span>
          </div>
          <div v-if="detailData.handleNote" class="detail-item">
            <span class="detail-label">处理备注</span>
            <span class="detail-value">{{ detailData.handleNote }}</span>
          </div>
        </div>
        <DetectionReview v-if="detailData.detectionTaskId && !detailData.workflowNode" :id="detailData.id" />
      </div>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button
          v-if="!detailData?.workflowNode && ['pending','processing'].includes(detailData?.status)"
          type="primary"
          @click="
            () => {
              detailVisible = false
              handleProcess(detailData)
            }
          "
        >
          处理告警
        </el-button>
      </template>
    </el-dialog>

    <!-- ===== 处理告警弹框 ===== -->
    <el-dialog
      v-model="processDialogVisible"
      title="处理告警"
      width="500px"
      :close-on-click-modal="false"
    >
      <el-form label-width="100px">
        <el-form-item label="老人姓名">
          <span>{{ processData?.elderName }}</span>
        </el-form-item>
        <el-form-item label="告警类型">
          <span>{{ getAlertTypeText(processData?.alertType) }}</span>
        </el-form-item>
        <el-form-item label="处理措施" required>
          <el-select v-model="processForm.action" placeholder="请选择处理措施" style="width: 100%">
            <el-option label="上门查看" value="上门查看" />
            <el-option label="联系家属" value="联系家属" />
            <el-option label="送医就诊" value="送医就诊" />
            <el-option label="设备检查" value="设备检查" />
            <el-option label="电话回访" value="电话回访" />
            <el-option label="其他" value="其他" />
          </el-select>
        </el-form-item>
        <el-form-item label="处理备注">
          <el-input
            v-model="processForm.note"
            type="textarea"
            :rows="3"
            placeholder="请输入处理备注..."
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="processDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitProcess">确认处理</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, watchEffect, onActivated, onDeactivated, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Bell,
  Warning,
  Timer,
  Clock,
  Refresh,
  View,
  Edit,
  Filter,
  List,
  Operation,
  CircleClose,
  Search,
  Microphone,
} from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import DetectionReview from '@/components/DetectionReview.vue'
import ReportAlert from '@/components/ReportAlert.vue'
import { alertTypes, archiveAlert, fetchAlertPages, processAlert, ignoreAlert, markAlertRead, batchReadAlerts, batchProcessAlerts, batchIgnoreAlerts } from '@/api/alert'
import { statusText } from '@/utils/statusText'

// ===== 统计数据 =====
const stats = reactive({
  total: 0,
  pending: 0,
  processing: 0,
  todayNew: 0,
})

import {useRoute,useRouter} from 'vue-router'
const route=useRoute(), router=useRouter()
const user = useUserStore()
const archived=ref(false)
function switchArchive(){
  initialized=false
  alertList.value=[]
  selectedAlerts.value=[]
  currentPage.value=1
  loadAlerts()
}
async function archive(row){
  try{
    const {value}=await ElMessageBox.prompt('归档后可从历史归档查询，原处置记录将保留。','归档告警 #'+row.id,{
      inputPlaceholder:'归档原因',inputValidator:v=>!!v?.trim() && v.trim().length<=300 || '请输入1至300字原因'
    })
    await archiveAlert(row.id,value.trim())
    await synchronize()
    ElMessage.success('已归档')
  }catch{/* 取消或请求错误 */}
}
let requestId = 0

// ===== 数据列表 =====
const alertList = ref([])
const selectedAlerts = ref([])

// ===== 刷新定时器 =====
let refreshTimer = null
const refreshInterval = ref(5)
const soundEnabled = ref(false)
let initialized=false
let sound:AudioContext|undefined
const newAlertCount = ref(0)

// ===== 筛选条件 =====
const filterForm = reactive({
  elderName: '',
  alertType: '',
  level: '',
  status: '',
  dateRange: [],
})
let presetSos = false
function applyAlertPreset() {
  if (route.path !== '/home/alert/list') return
  const sos = route.query.type === 'SOS'
  if (sos || presetSos) {
    filterForm.alertType = sos ? 'SOS' : ''
    archived.value = false
    currentPage.value = 1
  }
  presetSos = sos
}

const alertTypeOptions = computed(() => [
  { label: '全部', value: '' },
  ...Array.from(new Set([...alertTypes,...alertList.value.map(item => item.alertType).filter(Boolean)]), value => ({
    label: getAlertTypeText(value), value,
  })),
])

const levelOptions = [
  { label: '全部', value: '' },
  // 取值必须与库内 alert.level 一致（high/medium/low），否则筛选永远 0 条
  { label: '紧急', value: 'high' },
  { label: '重要', value: 'medium' },
  { label: '普通', value: 'low' },
]

const statusOptions = [
  { label: '全部', value: '' },
  { label: '待处理', value: 'pending' },
  { label: '处理中', value: 'processing' },
  { label: '已解决', value: 'resolved' },
  { label: '已忽略', value: 'ignored' },
]

// ===== 分页 =====
const currentPage = ref(1)
const pageSize = ref(5)

// ===== 详情弹框 =====
const detailVisible = ref(false)
const detailData = ref(null)

// ===== 处理弹框 =====
const processDialogVisible = ref(false)
const processData = ref(null)
const processForm = reactive({
  action: '',
  note: '',
})

// ===== 加载告警数据（分页+筛选） =====
async function loadAlerts() {
  try {
    const current = ++requestId
    const list = await fetchAlertPages({archived:archived.value})
    if (current !== requestId) return
    const prevIds = new Set(alertList.value.map((i: any) => i.id))
    alertList.value = list.map((item) => ({
      ...item,
      elderName: item.elderlyName,
      alertType: item.warningType,
      level: item.priority,
      description: item.description,
      time: item.time ? String(item.time).replace('T', ' ') : item.time,
      location: item.location,
      status: item.status ? String(item.status).toLowerCase() : item.status,
      handler: item.handler || '',
      handleTime: item.handleTime ? String(item.handleTime).replace('T', ' ') : item.handleTime,
      handleNote: item.handleNote || '',
      read: item.read ?? !['pending', 'processing'].includes(item.status),
    }))
    currentPage.value = Math.min(currentPage.value, Math.max(1, Math.ceil(total.value / pageSize.value)))
    const newIds = alertList.value.filter((i: any) => !prevIds.has(i.id))
    if (initialized && !archived.value && newIds.length) {
      if (soundEnabled.value) playTone()
      ElMessage.info('有新告警到达')
    }
    initialized=true
    if (route.path==='/home/alert/list' && route.query.id) {
      const row=alertList.value.find(item=>String(item.id)===String(route.query.id))
      await router.replace({path:route.path})
      if (row) {
        resetFilter()
        currentPage.value=Math.floor(filteredList.value.indexOf(row)/pageSize.value)+1
        await handleView(row)
      } else ElMessage.warning('该告警已变更，请检查历史归档')
    }
  } catch {
    // 请求失败时由响应拦截器统一提示
  }
}

// ===== 初始化数据 =====
function initData() {
  loadAlerts()
}

watch(filterForm, () => { currentPage.value = 1 })
// ===== 筛选数据 =====
const filteredList = computed(() => {
  let list = [...alertList.value]

  if (filterForm.elderName) {
    list = list.filter((item) => String(item.elderName || '').includes(filterForm.elderName))
  }
  if (filterForm.alertType) {
    list = list.filter((item) => item.alertType === filterForm.alertType)
  }
  if (filterForm.level) {
    list = list.filter((item) => item.level === filterForm.level)
  }
  if (filterForm.status) {
    list = list.filter((item) => item.status === filterForm.status)
  }
  if (filterForm.dateRange && filterForm.dateRange.length === 2) {
    list = list.filter((item) => {
      const date = String(item.time || '').split(' ')[0]
      return date >= filterForm.dateRange[0] && date <= filterForm.dateRange[1]
    })
  }

  // 按重要程度降序排列（筛选后重新排序）
  const levelOrder: Record<string, number> = { high: 0, medium: 1, low: 2, urgent: 0, important: 1, normal: 2 }
  list.sort((a, b) => (levelOrder[a.level] ?? 9) - (levelOrder[b.level] ?? 9))

  return list
})

const total = computed(() => filteredList.value.length)
const unreadCount = computed(() => {
  return filteredList.value.filter((item) => !item.read).length
})

const paginatedList = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  const end = start + pageSize.value
  return filteredList.value.slice(start, end)
})

watchEffect(() => {
  const rows = filteredList.value
  const today = new Date().toLocaleDateString('sv-SE')
  stats.total = rows.length
  stats.pending = rows.filter(row => row.status === 'pending').length
  stats.processing = rows.filter(row => row.status === 'processing').length
  stats.todayNew = rows.filter(row => row.time?.startsWith(today)).length
  newAlertCount.value = rows.filter(row => !row.read).length
})

// ===== 工具函数 =====
function getAlertTypeText(type) {
  return statusText(type, 'alertType')
}

function getAlertTypeColor(type) {
  const map = {
    FALL: 'danger',
    EMERGENCY: 'danger',
    SOS: 'danger',
    HEART_RATE_ABNORMAL: 'warning',
    BP_ABNORMAL: 'warning',
    ABNORMAL_GAIT: 'warning',
    DEVICE_OFFLINE: 'info',
  }
  return map[type] || 'info'
}

function getLevelType(level) {
  const map = {
    high: 'danger',
    medium: 'warning',
    low: 'info',
    urgent: 'danger',
    important: 'warning',
    normal: 'info',
  }
  return map[level] || 'info'
}

function getLevelText(level) {
  return statusText(level, 'alertLevel')
}

function getStatusType(status) {
  const map = {
    pending: 'danger',
    processing: 'warning',
    resolved: 'success',
    ignored: 'info',
  }
  return map[status] || 'info'
}

function getStatusText(status) {
  return statusText(status, 'alertStatus')
}

// ===== 操作函数 =====
async function synchronize() {
  selectedAlerts.value = []
  window.dispatchEvent(new Event('care-changed'))
  await loadAlerts()
}

async function handleView(row) {
  detailData.value = row
  detailVisible.value = true
  if (row.read) return
  try {
    await markAlertRead(row.id)
    await loadAlerts()
  } catch { /* 请求失败时保留原状态 */ }
}

function handleProcess(row) {
  if (row.workflowNode) return ElMessage.warning('请进入告警处置流程')
  processData.value = row
  processForm.action = ''
  processForm.note = ''
  processDialogVisible.value = true
}

async function handleIgnore(row) {
  if (row.workflowNode) return ElMessage.warning('请进入告警处置流程')
  const id = row.id
  try {
    await ElMessageBox.confirm('确认忽略 ' + row.elderName + ' 的告警 #' + id + '？', '忽略确认', { type: 'warning' })
    await ignoreAlert(id)
    ElMessage.success('已忽略该告警')
    await synchronize()
  } catch { /* 取消不改变数据，接口错误由拦截器提示 */ }
}

function handleSelectionChange(selection) {
  selectedAlerts.value = selection
}

async function batch(action: '处理' | '忽略' | '标记已读') {
  const rows = selectedAlerts.value
  if (!rows.length) return ElMessage.warning('请先选择告警')
  if (action !== '标记已读' && rows.some(row => row.workflowNode || !['pending', 'processing'].includes(row.status))) {
    return ElMessage.warning('仅能操作未进入处置流程的待处理或处理中告警')
  }
  const ids = rows.map(row => row.id)
  try {
    if (action !== '标记已读') await ElMessageBox.confirm('确定批量' + action + '选中的 ' + ids.length + ' 条告警？', '操作确认', {type: 'warning'})
    if (action === '处理') await batchProcessAlerts(ids, user.userInfo?.realName)
    else if (action === '忽略') await batchIgnoreAlerts(ids)
    else await batchReadAlerts(ids)
    ElMessage.success(ids.length + ' 条告警已' + action)
    await synchronize()
  } catch { /* 取消不改变数据，接口错误由拦截器提示 */ }
}

async function submitProcess() {
  if (!processForm.action) return ElMessage.warning('请选择处理措施')
  const row = processData.value
  if (!row || row.workflowNode) return
  try {
    await processAlert(row.id, {
      handler: user.userInfo?.realName || user.userInfo?.username,
      handleNote: '处理措施：' + processForm.action + '，备注：' + (processForm.note || '无'),
    })
    ElMessage.success('告警处理完成')
    processDialogVisible.value = false
    await synchronize()
  } catch { /* 请求失败时保留表单 */ }
}

// ===== 筛选重置 =====
function resetFilter() {
  filterForm.elderName = ''
  filterForm.alertType = ''
  filterForm.level = ''
  filterForm.status = ''
  filterForm.dateRange = []
  currentPage.value = 1
}

// ===== 刷新数据 =====
function refreshData() {
  loadAlerts()
}

// ===== 声音控制 =====
function playTone() {
  if(!sound || sound.state!=='running') return
  const tone=sound.createOscillator(), volume=sound.createGain(), now=sound.currentTime
  tone.frequency.value=720
  volume.gain.setValueAtTime(0.08,now)
  volume.gain.exponentialRampToValueAtTime(0.001,now+0.3)
  tone.connect(volume).connect(sound.destination)
  tone.start(now)
  tone.stop(now+0.32)
}
async function toggleSound() {
  if(soundEnabled.value){soundEnabled.value=false;return}
  try {
    sound??=new AudioContext()
    await sound.resume()
    soundEnabled.value=sound.state==='running'
    playTone()
  } catch { ElMessage.error('当前浏览器无法播放提示音') }
}
onUnmounted(()=>{void sound?.close()})

// ===== 自动刷新 =====
function startAutoRefresh() {
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
  refreshTimer = setInterval(() => {
    if (!selectedAlerts.value.length && !processDialogVisible.value && !detailVisible.value) refreshData()
  }, refreshInterval.value * 1000)
}

// ===== 监听刷新间隔变化 =====
watch(refreshInterval, () => {
  startAutoRefresh()
})

// ===== 生命周期 =====
onActivated(() => {
  if(route.query.id) archived.value=false
  applyAlertPreset()
  initData()
  startAutoRefresh()
})
watch(() => route.query.type, applyAlertPreset)

onDeactivated(() => {
  ++requestId
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
})
</script>

<style scoped>
.alert-list-page {
  padding: 20px;
  background-color: #f0f2f5;
  min-height: 100%;
}

/* ===== 页面标题 ===== */
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.page-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 22px;
  font-weight: 700;
  color: #1a1a1a;
  margin: 0;
}

.page-title .el-icon {
  font-size: 26px;
  color: #f56c6c;
}

.new-alert-tag {
  animation: blink 1s infinite;
}

@keyframes blink {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.5;
  }
}

.header-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}

/* ===== 统计卡片 ===== */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
  margin-bottom: 20px;
}

.stat-card {
  display: flex;
  align-items: center;
  background: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
  transition: all 0.3s;
  cursor: pointer;
}

.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
}

.stat-icon {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24px;
  margin-right: 16px;
  flex-shrink: 0;
}

.stat-card.total .stat-icon {
  background: #e6f7ff;
  color: #409eff;
}
.stat-card.pending .stat-icon {
  background: #fef0f0;
  color: #f56c6c;
}
.stat-card.processing .stat-icon {
  background: #fdf6ec;
  color: #e6a23c;
}
.stat-card.today .stat-icon {
  background: #f0f9eb;
  color: #67c23a;
}

.stat-info {
  flex: 1;
}

.stat-number {
  font-size: 28px;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.2;
}

.stat-label {
  font-size: 14px;
  color: #999;
  margin-top: 2px;
}

/* ===== 筛选区域 ===== */
.filter-section {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  margin-bottom: 16px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.filter-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 12px;
}

.filter-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.filter-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.filter-body :deep(.el-form-item) {
  margin-bottom: 8px;
}

/* ===== 表格区域 ===== */
.table-section {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
  overflow-x: auto;
}

.table-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 16px;
}

.table-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.table-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.desc-text {
  display: block;
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #666;
}

.action-buttons {
  display: flex;
  gap: 2px;
  flex-wrap: nowrap;
  justify-content: center;
  align-items: center;
}

.action-buttons .el-button {
  padding: 4px 6px;
  font-size: 12px;
}

.action-buttons .el-button .el-icon {
  font-size: 14px;
  margin-right: 2px;
}

/* ===== 分页 ===== */
.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
  margin-top: 16px;
}

/* ===== 详情弹框 ===== */
.detail-content {
  padding: 4px 0;
}

.detail-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px 20px;
}

.detail-item {
  display: flex;
  flex-direction: column;
  padding: 6px 0;
  border-bottom: 1px solid #f5f5f5;
}

.detail-item .detail-label {
  font-size: 12px;
  color: #999;
  margin-bottom: 2px;
}

.detail-item .detail-value {
  font-size: 14px;
  color: #333;
  word-break: break-all;
}

/* ===== 响应式 ===== */
@media (max-width: 1200px) {
  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }

  .stats-grid {
    grid-template-columns: 1fr;
  }

  .filter-body :deep(.el-form-item) {
    display: block;
    width: 100%;
  }

  .filter-body :deep(.el-select) {
    width: 100% !important;
  }
  .filter-body :deep(.el-input) {
    width: 100% !important;
  }

  .action-buttons {
    flex-wrap: wrap;
  }

  .detail-grid {
    grid-template-columns: 1fr;
  }

  .alert-list-page {
    padding: 12px;
  }

  .header-actions {
    flex-wrap: wrap;
  }
}

@media (max-width: 480px) {
  .page-title {
    font-size: 18px;
  }

  .stat-number {
    font-size: 22px;
  }

  .stat-card {
    padding: 16px;
  }

  :deep(.el-table .el-table__cell) {
    padding: 6px 0;
  }

  .action-buttons .el-button {
    padding: 2px 4px;
    font-size: 11px;
  }
}
</style>
