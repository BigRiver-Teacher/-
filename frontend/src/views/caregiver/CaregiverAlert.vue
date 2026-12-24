<template>
  <ListManagePage
    title="告警处置"
    icon="Bell"
    :stats="stats"
    :total="filteredList.length"
    :show-pagination="false"
    table-title="告警列表"
  >
    <template #header-actions>
      <el-button plain :loading="loading" @click="loadList">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
    </template>

    <template #filters>
      <el-form inline @submit.prevent>
        <el-form-item label="级别">
          <el-select v-model="filterPriority" placeholder="全部" clearable style="width: 130px">
            <el-option label="高" value="high" />
            <el-option label="中" value="medium" />
            <el-option label="低" value="low" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select
            v-model="filterStatus"
            placeholder="全部"
            clearable
            style="width: 130px"
            @change="pendingFirst = false"
          >
            <el-option label="待处理" value="pending" />
            <el-option label="处理中" value="processing" />
            <el-option label="已处理" value="resolved" />
            <el-option label="已忽略" value="ignored" />
          </el-select>
        </el-form-item>
        <el-form-item label="位置">
          <el-select
            v-model="filterLocation"
            placeholder="全部"
            clearable
            filterable
            style="width: 200px"
          >
            <el-option
              v-for="location in locations"
              :key="location"
              :label="location"
              :value="location"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button @click="resetFilters">重置</el-button>
        </el-form-item>
      </el-form>
    </template>

    <template #table>
      <el-table :data="filteredList" v-loading="loading" border row-key="id" :row-class-name="rowClass">
        <template #empty>
          <el-empty description="暂无告警" :image-size="80" />
        </template>
        <el-table-column label="告警时间" width="150">
          <template #default="{ row }">{{ fmt(row.time) }}</template>
        </el-table-column>
        <el-table-column prop="elderlyName" label="老人" width="100" />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <span v-if="row.warningType === 'EMERGENCY'" class="sos-text">紧急呼救</span>
            <span v-else>{{ typeText(row.warningType) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="级别" width="80">
          <template #default="{ row }">
            <el-tag :type="priorityType(row.priority)" size="small">{{ priorityText(row.priority) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="描述" min-width="160" show-overflow-tooltip />
        <el-table-column prop="location" label="位置" width="130" show-overflow-tooltip />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.workflowNode" type="danger" link @click="$router.push({path:'/care/alerts',query:{id:row.id}})">处置流程</el-button>
            <el-button v-if="!row.workflowNode && row.status === 'pending'" link type="primary" @click="openProcess(row)">处理</el-button>
            <el-button v-if="!row.workflowNode && row.status === 'pending'" link type="info" @click="doIgnore(row)">忽略</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #dialogs>
      <el-dialog v-model="processVisible" title="处理告警" width="480px">
        <el-form label-width="80px">
          <el-form-item label="处理结果">
            <el-input v-model="processForm.handleNote" type="textarea" :rows="3" placeholder="请填写处理结果" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="processVisible = false">取消</el-button>
          <el-button type="primary" @click="confirmProcess">确认处理</el-button>
        </template>
      </el-dialog>
    </template>
  </ListManagePage>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import ListManagePage from '@/components/ListManagePage.vue'
import { fetchAlertPages, processAlert, ignoreAlert, type AlertVO } from '@/api/alert'
import { getCaregiverMe } from '@/api/caregiverPortal'
import { statusText as dictText, statusTagType } from '@/utils/statusText'

const list = ref<AlertVO[]>([])
const loading = ref(false)
const filterPriority = ref('')
const filterStatus = ref('')
const filterLocation = ref('')
const pendingFirst = ref(false)
const locationsSelected = ref(false)
const processVisible = ref(false)
const processForm = ref({ handleNote: '' })
const currentAlert = ref<AlertVO | null>(null)
const myName = ref('')

const typeText = (t: string) => dictText(t, 'alertType')
const priorityText = (p: string) => dictText(p, 'alertLevel')
const priorityType = (p: string) => statusTagType(p, 'alertLevel') as any
const statusText = (s: string) => dictText(s, 'alertStatus')
const statusType = (s: string) => ({ PENDING: 'warning', PROCESSING: 'primary', RESOLVED: 'success', IGNORED: 'info' }[(s || '').toUpperCase()] as any || 'info')
const fmt = (t?: string) => (t ? String(t).replace('T', ' ').slice(0, 16) : '-')
const isPending = (alert: AlertVO) => alert.status === 'pending'

const locations = computed(() =>
  [...new Set(list.value.map((alert) => alert.location?.trim()).filter(Boolean))],
)

const stats = computed(() => [
  {
    iconComponent: 'Bell',
    value: list.value.filter(isPending).length,
    label: '待处理',
    iconBgColor: '#fdf6ec',
    iconColor: '#e6a23c',
    pressed: pendingFirst.value,
    cardBgColor: pendingFirst.value ? '#fdf0d9' : undefined,
    onClick: togglePending,
  },
  {
    iconComponent: 'Warning',
    value: list.value.filter((alert) => alert.priority === 'high').length,
    label: '高级别',
    iconBgColor: '#fef0f0',
    iconColor: '#f56c6c',
    pressed: filterPriority.value === 'high',
    cardBgColor: filterPriority.value === 'high' ? '#fce8e8' : undefined,
    onClick: toggleHighPriority,
  },
  {
    iconComponent: 'Phone',
    value: list.value.filter((alert) => alert.warningType === 'EMERGENCY').length,
    label: '紧急呼救',
    iconBgColor: '#fef0f0',
    iconColor: '#f56c6c',
  },
  {
    iconComponent: 'Location',
    value: locations.value.length,
    label: '涉及位置',
    iconBgColor: '#e6f7ff',
    iconColor: '#409eff',
    pressed: locationsSelected.value,
    cardBgColor: locationsSelected.value ? '#dceeff' : undefined,
    onClick: toggleLocations,
  },
])

const filteredList = computed(() => {
  const matches = list.value.filter((a) => {
    if (filterPriority.value && a.priority !== filterPriority.value) return false
    if (filterStatus.value && a.status !== filterStatus.value) return false
    return !filterLocation.value || a.location?.trim() === filterLocation.value
  })
  if (!pendingFirst.value) return matches
  return matches.sort((a, b) => Number(isPending(b)) - Number(isPending(a)))
})

function togglePending() {
  pendingFirst.value = !pendingFirst.value
  if (pendingFirst.value && filterStatus.value !== 'pending') filterStatus.value = ''
}

function toggleHighPriority() {
  filterPriority.value = filterPriority.value === 'high' ? '' : 'high'
}

function toggleLocations() {
  locationsSelected.value = !locationsSelected.value
}

function resetFilters() {
  filterPriority.value = ''
  filterStatus.value = ''
  filterLocation.value = ''
  pendingFirst.value = false
  locationsSelected.value = false
}

function rowClass({ row }: { row: AlertVO }) {
  return pendingFirst.value && isPending(row) ? 'pending-row' : ''
}

async function loadMe() {
  try {
    const res = await getCaregiverMe()
    if (res.data.code === 200) myName.value = res.data.data?.name || ''
  } catch {
    /* 忽略 */
  }
}

async function loadList() {
  loading.value = true
  try {
    list.value = await fetchAlertPages()
  } catch {
    // 请求层已显示错误，保留上次成功加载的告警。
  } finally {
    loading.value = false
  }
}

function openProcess(row: AlertVO) {
  currentAlert.value = row
  processForm.value = { handleNote: '' }
  processVisible.value = true
}

async function confirmProcess() {
  if (!currentAlert.value) return
  try {
    await processAlert(currentAlert.value.id, { handler: myName.value, handleNote: processForm.value.handleNote })
    ElMessage.success('告警已处理')
    processVisible.value = false
    loadList()
  } catch {
    /* 忽略 */
  }
}

async function doIgnore(row: AlertVO) {
  try {
    await ignoreAlert(row.id)
    ElMessage.success('已忽略')
    loadList()
  } catch {
    /* 忽略 */
  }
}

onMounted(() => {
  loadMe()
  loadList()
})
</script>

<style scoped>
.sos-text {
  color: var(--el-color-danger-dark-2);
}
:deep(.el-table .pending-row .el-table__cell) {
  background-color: #fff9ef;
  animation: pending-pulse 0.8s ease-in-out 3;
}
@keyframes pending-pulse {
  0%,
  100% {
    background-color: #fff9ef;
  }
  50% {
    background-color: #ffe7bc;
  }
}
@media (prefers-reduced-motion: reduce) {
  :deep(.el-table .pending-row .el-table__cell) {
    animation: none;
  }
}
</style>
