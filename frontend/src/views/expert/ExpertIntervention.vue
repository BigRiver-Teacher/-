<template>
  <ListManagePage
    title="干预方案建议"
    icon="FirstAidKit"
    :stats="stats"
    :total="filteredList.length"
    :show-pagination="false"
    table-title="方案列表"
  >
    <template #header-actions>
      <el-button type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>
        新建方案
      </el-button>
      <el-button plain @click="loadList">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
    </template>

    <template #filters>
      <el-form inline>
        <el-form-item label="方案名称">
          <el-input v-model="filterName" placeholder="输入名称搜索" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filterStatus" placeholder="全部" clearable style="width: 140px">
            <el-option
              v-for="opt in statusOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
      </el-form>
    </template>

    <template #table>
      <el-table :data="filteredList" v-loading="loading" border>
        <el-table-column prop="code" label="编号" width="130" />
        <el-table-column prop="name" label="方案名称" min-width="160" show-overflow-tooltip />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">{{ statusText(row.type, 'interventionType') }}</template>
        </el-table-column>
        <el-table-column prop="leader" label="负责人" width="100" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status, 'interventionStatus') as any" size="small">
              {{ statusText(row.status, 'interventionStatus') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="进度" width="140">
          <template #default="{ row }">
            <el-progress :percentage="row.progress || 0" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #dialogs>
      <!-- 新建方案：专家可自主创建干预方案建议 -->
      <el-dialog v-model="createVisible" title="新建干预方案建议" width="640px" :close-on-click-modal="false">
        <el-form label-width="96px">
          <el-form-item label="方案名称" required>
            <el-input v-model="createForm.name" placeholder="例如：张建国跌倒预防方案" />
          </el-form-item>
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="干预类型">
                <el-select v-model="createForm.type" style="width: 100%">
                  <el-option label="跌倒预防" value="FALL_PREVENTION" />
                  <el-option label="认知训练" value="COGNITIVE_TRAINING" />
                  <el-option label="慢病管理" value="CHRONIC_DISEASE" />
                  <el-option label="康复训练" value="REHABILITATION" />
                  <el-option label="营养干预" value="NUTRITION" />
                  <el-option label="心理干预" value="PSYCHOLOGICAL" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="优先级">
                <el-select v-model="createForm.priority" style="width: 100%">
                  <el-option label="紧急" value="urgent" />
                  <el-option label="重要" value="important" />
                  <el-option label="普通" value="normal" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="总周期">
                <el-input-number v-model="createForm.totalWeeks" :min="1" :max="52" style="width: 100%" />
                <span class="unit-hint">周</span>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="执行频率">
                <el-select v-model="createForm.frequency" style="width: 100%">
                  <el-option label="每日" value="DAILY" />
                  <el-option label="每周三次" value="THREE_TIMES_WEEKLY" />
                  <el-option label="每周一次" value="WEEKLY" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="关联老人">
            <el-select
              v-model="createForm.associatedElders"
              multiple
              filterable
              placeholder="选择方案覆盖的老人"
              style="width: 100%"
            >
              <el-option v-for="e in elders" :key="e.id" :label="e.name" :value="Number(e.id)" />
            </el-select>
          </el-form-item>
          <el-form-item label="干预目标">
            <el-input v-model="createForm.goalsText" type="textarea" :rows="2" placeholder="多条用分号或换行分隔" />
          </el-form-item>
          <el-form-item label="具体措施">
            <el-input v-model="createForm.measuresText" type="textarea" :rows="3" placeholder="多条用分号或换行分隔" />
          </el-form-item>
          <el-form-item label="注意事项">
            <el-input v-model="createForm.notes" type="textarea" :rows="2" placeholder="选填" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="createVisible = false">取消</el-button>
          <el-button type="primary" :loading="submitting" @click="submitCreate">提交方案</el-button>
        </template>
      </el-dialog>

      <el-dialog v-model="detailVisible" :title="detail.name || '干预方案详情'" width="680px">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="方案编号">{{ detail.code }}</el-descriptions-item>
          <el-descriptions-item label="干预类型">{{ statusText(detail.type, 'interventionType') }}</el-descriptions-item>
          <el-descriptions-item label="负责人">{{ detail.leader }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="statusTagType(detail.status, 'interventionStatus') as any" size="small">
              {{ statusText(detail.status, 'interventionStatus') }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="目标人群">{{ detail.targetGroup || '-' }}</el-descriptions-item>
          <el-descriptions-item label="周期">{{ detail.totalWeeks ? `${detail.totalWeeks} 周` : '-' }}</el-descriptions-item>
          <el-descriptions-item label="干预目标" :span="2">{{ join(detail.goals) }}</el-descriptions-item>
          <el-descriptions-item label="具体措施" :span="2">{{ join(detail.measures) }}</el-descriptions-item>
          <el-descriptions-item label="关联老人" :span="2">{{ join(detail.associatedElders) }}</el-descriptions-item>
          <el-descriptions-item label="注意事项" :span="2">{{ detail.notes || '-' }}</el-descriptions-item>
        </el-descriptions>
      </el-dialog>
    </template>
  </ListManagePage>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import ListManagePage from '@/components/ListManagePage.vue'
import { getInterventionList, createIntervention, type InterventionVO } from '@/api/intervention'
import { getElderList } from '@/api/elder'
import { statusText, statusTagType } from '@/utils/statusText'

const list = ref<InterventionVO[]>([])
const elders = ref<Array<{ id: number | string; name: string }>>([])
const loading = ref(false)
const submitting = ref(false)
const filterName = ref('')
const filterStatus = ref('')
const detailVisible = ref(false)
const createVisible = ref(false)
const detail = ref<Partial<InterventionVO>>({})

const createForm = ref({
  name: '',
  type: 'FALL_PREVENTION',
  priority: 'normal',
  totalWeeks: 4,
  frequency: 'THREE_TIMES_WEEKLY',
  associatedElders: [] as number[],
  goalsText: '',
  measuresText: '',
  notes: '',
})

const STATUS_VALUES = ['ONGOING', 'PENDING', 'APPROVED', 'COMPLETED', 'PAUSED', 'TERMINATED', 'DRAFT']
const statusOptions = computed(() => {
  const used = new Set(list.value.map((i) => String(i.status || '').toUpperCase()).filter(Boolean))
  return STATUS_VALUES.filter((v) => used.size === 0 || used.has(v)).map((v) => ({
    value: v,
    label: statusText(v, 'interventionStatus'),
  }))
})

const stats = computed(() => [
  { iconComponent: 'Document', value: list.value.length, label: '方案总数', iconBgColor: '#e6f7ff', iconColor: '#409eff' },
  { iconComponent: 'Loading', value: list.value.filter((i) => i.status?.toLowerCase() === 'ongoing').length, label: '进行中', iconBgColor: '#fdf6ec', iconColor: '#e6a23c' },
  { iconComponent: 'CircleCheck', value: list.value.filter((i) => i.status?.toLowerCase() === 'completed').length, label: '已完成', iconBgColor: '#f0f9eb', iconColor: '#67c23a' },
  { iconComponent: 'Warning', value: list.value.reduce((s, i) => s + (i.abnormalCount || 0), 0), label: '异常记录', iconBgColor: '#fef0f0', iconColor: '#f56c6c' },
])

const filteredList = computed(() => {
  return list.value.filter((i) => {
    if (filterName.value && !i.name.includes(filterName.value)) return false
    if (filterStatus.value && String(i.status || '').toUpperCase() !== filterStatus.value) return false
    return true
  })
})

const join = (v: string[] | string | undefined) => {
  if (Array.isArray(v)) return v.join('；')
  if (typeof v === 'string') {
    try {
      const arr = JSON.parse(v)
      if (Array.isArray(arr)) return arr.join('；')
    } catch {
      return v
    }
  }
  return '-'
}

const splitList = (text: string) =>
  text
    .split(/[;；\n]/)
    .map((s) => s.trim())
    .filter(Boolean)

async function loadList() {
  loading.value = true
  try {
    const res = await getInterventionList({ page: 1, size: 100 })
    if (res.data.code === 200) list.value = res.data.data?.list || []
  } finally {
    loading.value = false
  }
}

async function loadElders() {
  try {
    const res = await getElderList({ page: 1, size: 200 })
    elders.value = res.data.data?.list || []
  } catch {
    elders.value = []
  }
}

function openCreate() {
  createForm.value = {
    name: '',
    type: 'FALL_PREVENTION',
    priority: 'normal',
    totalWeeks: 4,
    frequency: 'THREE_TIMES_WEEKLY',
    associatedElders: [],
    goalsText: '',
    measuresText: '',
    notes: '',
  }
  createVisible.value = true
}

async function submitCreate() {
  const f = createForm.value
  if (!f.name.trim()) {
    ElMessage.warning('请填写方案名称')
    return
  }
  submitting.value = true
  try {
    const elderNames = f.associatedElders
      .map((id) => elders.value.find((e) => Number(e.id) === Number(id))?.name)
      .filter(Boolean)
      .join('、')
    // 后端 LocalDateTime 需要 ISO 格式（yyyy-MM-ddTHH:mm:ss），带空格会反序列化失败
    const start = new Date()
    const end = new Date(start)
    end.setDate(end.getDate() + Math.max(1, f.totalWeeks) * 7 - 1)
    const iso = (d: Date) => `${new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0, 10)}T00:00:00`
    await createIntervention({
      submitForReview: true,
      name: f.name.trim(),
      type: f.type,
      priority: f.priority,
      leader: '本人',
      totalWeeks: f.totalWeeks,
      frequency: f.frequency,
      startDate: iso(start),
      endDate: iso(end),
      associatedElders: f.associatedElders,
      goals: splitList(f.goalsText),
      measures: splitList(f.measuresText),
      notes: f.notes,
      targetGroup: elderNames || undefined,
    })
    ElMessage.success('方案已创建，等待管理端审核')
    createVisible.value = false
    await loadList()
  } catch (e: any) {
    ElMessage.error(e?.message || '创建失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

function showDetail(row: InterventionVO) {
  detail.value = row
  detailVisible.value = true
}

onMounted(() => {
  loadList()
  loadElders()
})
</script>

<style scoped>
.unit-hint {
  margin-left: 8px;
  color: #909399;
}
</style>
