<template>
  <ListManagePage
    title="空间巡检"
    icon="House"
    :stats="stats"
    :total="filteredList.length"
    :show-pagination="false"
    table-title="空间列表"
  >
    <template #header-actions>
      <el-button plain @click="loadList">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
    </template>

    <template #filters>
      <el-form inline>
        <el-form-item label="入住状态">
          <el-select v-model="filterStatus" placeholder="全部" clearable style="width: 140px">
            <el-option label="已入住" value="occupied" />
            <el-option label="空闲" value="vacant" />
          </el-select>
        </el-form-item>
      </el-form>
    </template>

    <template #table>
      <el-table :data="filteredList" v-loading="loading" border>
        <template #empty><el-empty description="暂无空间" :image-size="80" /></template>
        <el-table-column prop="code" label="编号" min-width="100" />
        <el-table-column prop="name" label="名称" min-width="130" />
        <el-table-column prop="elderName" label="入住老人" min-width="100">
          <template #default="{ row }">{{ row.elderName || '-' }}</template>
        </el-table-column>
        <el-table-column label="安全评级" min-width="90">
          <template #default="{ row }">
            <el-tag :type="ratingType(row.safetyRating)" size="small">{{ row.safetyRating || '-' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近检查" min-width="120">
          <template #default="{ row }">{{ fmt(row.lastInspection) }}</template>
        </el-table-column>
        <el-table-column label="检查结果" min-width="100">
          <template #default="{ row }">{{ resultText(row.lastInspectionResult) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openInspect(row)">提交检查</el-button>
            <el-button link @click="openHistory(row)">记录</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #dialogs>
      <el-dialog v-model="inspectVisible" title="提交空间检查" width="480px">
        <el-form label-width="90px">
          <el-form-item label="空间">{{ currentSpace?.name || '' }}</el-form-item>
          <el-form-item label="检查结果">
            <el-select v-model="inspectForm.result" style="width: 100%">
              <el-option label="合格" value="PASS" />
              <el-option label="不合格" value="FAIL" />
              <el-option label="需整改" value="NEED_FIX" />
            </el-select>
          </el-form-item>
          <el-form-item label="问题描述">
            <el-input v-model="inspectForm.issue" type="textarea" :rows="3" placeholder="选填" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="inspectVisible = false">取消</el-button>
          <el-button type="primary" @click="confirmInspect">提交</el-button>
        </template>
      </el-dialog>

      <!-- 巡检历史记录 -->
      <el-dialog v-model="historyVisible" :title="`巡检记录 · ${historySpace?.name || ''}`" width="720px">
        <div class="history-summary">
          <span>编号：{{ historySpace?.code || '-' }}</span>
          <span>入住老人：{{ historySpace?.elderName || '未入住' }}</span>
          <span>安全评级：{{ historySpace?.safetyRating || '-' }}</span>
          <span>最近检查：{{ fmt(historySpace?.lastInspection) }}</span>
        </div>
        <el-table :data="records" v-loading="historyLoading" border size="small" max-height="360">
          <template #empty><el-empty description="暂无巡检记录" :image-size="70" /></template>
          <el-table-column label="检查日期" width="120">
            <template #default="{ row }">{{ fmt(row.date) }}</template>
          </el-table-column>
          <el-table-column label="类型" width="100">
            <template #default="{ row }">{{ typeText(row.type) }}</template>
          </el-table-column>
          <el-table-column prop="inspector" label="检查人" width="100" />
          <el-table-column label="结果" width="90">
            <template #default="{ row }">
              <el-tag :type="resultType(row.result)" size="small">{{ resultText(row.result) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="检查附件" min-width="230">
            <template #default="{ row }"><InspectionFiles :record="row" @refresh="loadHistory(row.spaceId)" /></template>
          </el-table-column>
          <el-table-column prop="issue" label="问题描述" min-width="200" show-overflow-tooltip />
          <el-table-column label="整改状态" width="100">
            <template #default="{ row }">{{ repairText(row.repairStatus) }}</template>
          </el-table-column>
          <el-table-column label="整改期限" width="110">
            <template #default="{ row }">{{ fmt(row.deadline) }}</template>
          </el-table-column>
        </el-table>
        <template #footer>
          <el-button @click="historyVisible = false">关闭</el-button>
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
import InspectionFiles from '@/components/InspectionFiles.vue'
import { getSpaceList, getSpaceById, addInspection, type SpaceVO, type InspectionRecordVO } from '@/api/space'
import { getCaregiverMe } from '@/api/caregiverPortal'
import { statusText as dictText } from '@/utils/statusText'

const spaces = ref<SpaceVO[]>([])
const loading = ref(false)
const filterStatus = ref('')
const inspectVisible = ref(false)
const currentSpace = ref<SpaceVO | null>(null)
const inspectForm = ref({ result: 'PASS', issue: '' })
const myName = ref('')

// ===== 巡检历史 =====
const historyVisible = ref(false)
const historyLoading = ref(false)
const historySpace = ref<SpaceVO | null>(null)
const records = ref<InspectionRecordVO[]>([])

const fmt = (t?: string | null) => (t ? String(t).replace('T', ' ').slice(0, 10) : '-')
const ratingType = (r?: string) => ({ A: 'success', B: 'primary', C: 'warning', D: 'danger' }[r as string] || 'info')
const resultText = (r?: string) => dictText(r, 'inspectionResult')
const resultType = (r?: string) => ({ PASS: 'success', QUALIFIED: 'success', FAIL: 'danger', UNQUALIFIED: 'danger', NEED_FIX: 'warning', NEED_RECTIFY: 'warning' }[(r || '').toUpperCase()] as any || 'info')
const typeText = (t?: string) => dictText(t, 'inspectionType')
const repairText = (r?: string) => dictText(r, 'repairStatus')

const stats = computed(() => [
  { iconComponent: 'House', value: spaces.value.length, label: '空间总数', iconBgColor: '#e6f7ff', iconColor: '#409eff' },
  { iconComponent: 'User', value: spaces.value.filter((s) => (s.occupancyStatus || '').toLowerCase() === 'occupied').length, label: '已入住', iconBgColor: '#f0f9eb', iconColor: '#67c23a' },
  { iconComponent: 'Lock', value: spaces.value.filter((s) => (s.occupancyStatus || '').toLowerCase() === 'vacant').length, label: '空闲', iconBgColor: '#fdf6ec', iconColor: '#e6a23c' },
  { iconComponent: 'Warning', value: spaces.value.filter((s) => (s.status || '').toLowerCase() === 'repair').length, label: '待维修', iconBgColor: '#fef0f0', iconColor: '#f56c6c' },
])

const filteredList = computed(() => {
  if (!filterStatus.value) return spaces.value
  return spaces.value.filter((s) => (s.occupancyStatus || '').toLowerCase() === filterStatus.value)
})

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
    const res = await getSpaceList({ page: 1, size: 100 })
    if (res.data.code === 200) spaces.value = res.data.data?.list || []
  } finally {
    loading.value = false
  }
}

function openInspect(row: SpaceVO) {
  currentSpace.value = row
  inspectForm.value = { result: 'PASS', issue: '' }
  inspectVisible.value = true
}

async function confirmInspect() {
  if (!currentSpace.value) return
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  const today = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
  try {
    await addInspection({
      spaceId: currentSpace.value.id,
      // 后端要求检查日期；这里显式传当天（后端也在缺省时兜底为当天）
      date: today,
      type: 'MONTHLY',
      inspector: myName.value || '陪护人员',
      result: inspectForm.value.result,
      issue: inspectForm.value.issue || undefined,
      repairStatus: inspectForm.value.result === 'PASS' ? 'NONE' : 'PENDING',
    })
    ElMessage.success('检查已提交')
    inspectVisible.value = false
    await loadList()
    // 若正在看该空间的记录，提交后同步刷新，保证列表与历史一致
    if (historyVisible.value && historySpace.value?.id === currentSpace.value.id) {
      await loadHistory(currentSpace.value.id)
    }
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.message || e?.message || '提交失败，请稍后重试')
  }
}

async function loadHistory(spaceId: number) {
  historyLoading.value = true
  try {
    const res = await getSpaceById(spaceId)
    const data = res.data.data
    const space = (data?.space as SpaceVO) || historySpace.value
    const list = data?.inspectionHistory || []
    records.value = list
    // 摘要以实际巡检记录为准：空间冗余字段即使没回写成功，也不能出现「有记录但显示 -」
    const latest = list[0]
    historySpace.value = latest && space
      ? {
          ...space,
          lastInspection: latest.date || space.lastInspection,
          lastInspectionResult: latest.result || space.lastInspectionResult,
        }
      : space
  } catch {
    records.value = []
  } finally {
    historyLoading.value = false
  }
}

function openHistory(row: SpaceVO) {
  historySpace.value = row
  records.value = []
  historyVisible.value = true
  loadHistory(row.id)
}

onMounted(() => {
  loadMe()
  loadList()
})
</script>

<style scoped>
.history-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  padding: 8px 12px;
  margin-bottom: 10px;
  background: #f5f7fa;
  border-radius: 6px;
  font-size: 12px;
  color: #606266;
}
</style>
