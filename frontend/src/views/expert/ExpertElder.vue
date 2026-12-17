<template>
  <ListManagePage
    title="老人健康档案"
    icon="User"
    :stats="stats"
    :total="filteredList.length"
    :show-pagination="false"
    table-title="服务对象列表"
  >
    <template #header-actions>
      <el-button type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>
        新建档案
      </el-button>
      <el-button plain @click="loadList">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
    </template>

    <template #filters>
      <el-form inline>
        <el-form-item label="姓名">
          <el-input v-model="filterName" placeholder="请输入姓名" clearable prefix-icon="Search" style="width: 180px" />
        </el-form-item>
        <el-form-item label="电话">
          <el-input v-model="filterPhone" placeholder="请输入电话" clearable prefix-icon="Phone" style="width: 180px" />
        </el-form-item>
      </el-form>
    </template>

    <template #table>
      <el-table :data="filteredList" v-loading="loading" border>
        <el-table-column prop="name" label="姓名" width="120" />
        <el-table-column label="性别" width="80">
          <template #default="{ row }">{{ genderText(row.gender) }}</template>
        </el-table-column>
        <el-table-column prop="age" label="年龄" width="80" />
        <el-table-column prop="phone" label="电话" width="130" />
        <el-table-column prop="address" label="地址" min-width="180" show-overflow-tooltip />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #dialogs>
      <!-- 新建健康档案：专家可自主为服务对象建档 -->
      <el-dialog v-model="createVisible" title="新建老人健康档案" width="620px" :close-on-click-modal="false">
        <el-form label-width="90px">
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="姓名" required>
                <el-input v-model="createForm.name" placeholder="请输入老人姓名" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="性别">
                <el-select v-model="createForm.gender" style="width: 100%">
                  <el-option label="男" value="MALE" />
                  <el-option label="女" value="FEMALE" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="年龄">
                <el-input-number v-model="createForm.age" :min="50" :max="120" style="width: 100%" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="手机号">
                <el-input v-model="createForm.phone" placeholder="选填" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="民族">
                <el-input v-model="createForm.ethnicity" placeholder="选填" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="居住类型">
                <el-select v-model="createForm.residenceType" style="width: 100%">
                  <el-option label="长期居住" value="PERMANENT" />
                  <el-option label="临时居住" value="TEMPORARY" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="身份证号">
            <el-input v-model="createForm.idCard" placeholder="选填" />
          </el-form-item>
          <el-form-item label="家庭住址">
            <AddressInput v-model="createForm.address" placeholder="选填，或点击右侧地图选址" />
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="createForm.remark" type="textarea" :rows="2" placeholder="既往病史、过敏史等" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="createVisible = false">取消</el-button>
          <el-button type="primary" :loading="submitting" @click="submitCreate">保存档案</el-button>
        </template>
      </el-dialog>

      <el-dialog v-model="detailVisible" title="老人详情" width="720px">
        <el-tabs v-model="activeTab">
          <el-tab-pane label="基本信息" name="base">
            <el-descriptions :column="2" border>
              <el-descriptions-item label="姓名">{{ detail.name }}</el-descriptions-item>
              <el-descriptions-item label="性别">{{ genderText(detail.gender) }}</el-descriptions-item>
              <el-descriptions-item label="年龄">{{ detail.age }} 岁</el-descriptions-item>
              <el-descriptions-item label="民族">{{ detail.ethnicity || '-' }}</el-descriptions-item>
              <el-descriptions-item label="身份证号">{{ detail.idCard || '-' }}</el-descriptions-item>
              <el-descriptions-item label="出生日期">{{ fmtDate(detail.birthDate) }}</el-descriptions-item>
              <el-descriptions-item label="电话">{{ detail.phone || '-' }}</el-descriptions-item>
              <el-descriptions-item label="居住类型">{{ residenceText(detail.residenceType) }}</el-descriptions-item>
              <el-descriptions-item label="地址" :span="2">{{ detail.address || '-' }}</el-descriptions-item>
              <el-descriptions-item label="备注" :span="2">{{ detail.remark || '-' }}</el-descriptions-item>
            </el-descriptions>
          </el-tab-pane>
          <el-tab-pane label="健康备注" name="note">
            <el-table :data="healthNotes" size="small" border max-height="320">
              <el-table-column prop="recordTime" label="时间" width="150">
                <template #default="{ row }">{{ fmt(row.recordTime) }}</template>
              </el-table-column>
              <el-table-column label="类型" width="100">
                <template #default="{ row }">{{ statusText(row.noteType, 'healthNoteType') }}</template>
              </el-table-column>
              <el-table-column prop="recorder" label="记录人" width="100" />
              <el-table-column prop="content" label="内容" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>
          <el-tab-pane label="跌倒记录" name="fall">
            <el-table :data="fallRecords" size="small" border max-height="320">
              <el-table-column prop="date" label="时间" width="150">
                <template #default="{ row }">{{ fmt(row.date) }}</template>
              </el-table-column>
              <el-table-column prop="location" label="位置" width="140" />
              <el-table-column prop="severity" label="严重程度" width="100" />
              <el-table-column prop="cause" label="原因" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>
          <el-tab-pane label="用药与日程" name="plan">
            <ElderPlanBoard :elder-id="detail.id ? Number(detail.id) : null" :elder-name="detail.name" />
          </el-tab-pane>
        </el-tabs>
      </el-dialog>
    </template>
  </ListManagePage>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import ListManagePage from '@/components/ListManagePage.vue'
import ElderPlanBoard from '@/components/ElderPlanBoard.vue'
import AddressInput from '@/components/AddressInput.vue'
import { getElderList, addElder, type ElderVO } from '@/api/elder'
import { getHealthNoteList, type HealthNote } from '@/api/healthNote'
import { getFallList, type FallVO } from '@/api/fall'
import { statusText as dictText } from '@/utils/statusText'
import { statusText } from '@/utils/statusText'

const elderList = ref<ElderVO[]>([])
const loading = ref(false)
const filterName = ref('')
const filterPhone = ref('')
const detailVisible = ref(false)
const detail = ref<Partial<ElderVO>>({})
const activeTab = ref('base')
const healthNotes = ref<HealthNote[]>([])
const fallRecords = ref<FallVO[]>([])

const createVisible = ref(false)
const submitting = ref(false)
const createForm = ref({
  name: '',
  gender: 'MALE',
  age: 70,
  phone: '',
  ethnicity: '汉族',
  residenceType: 'PERMANENT',
  idCard: '',
  address: '',
  remark: '',
})

function openCreate() {
  createForm.value = {
    name: '',
    gender: 'MALE',
    age: 70,
    phone: '',
    ethnicity: '汉族',
    residenceType: 'PERMANENT',
    idCard: '',
    address: '',
    remark: '',
  }
  createVisible.value = true
}

async function submitCreate() {
  const f = createForm.value
  if (!f.name.trim()) {
    ElMessage.warning('请填写老人姓名')
    return
  }
  submitting.value = true
  try {
    await addElder({
      name: f.name.trim(),
      gender: f.gender,
      age: f.age,
      phone: f.phone,
      ethnicity: f.ethnicity,
      residenceType: f.residenceType,
      idCard: f.idCard,
      address: f.address,
      remark: f.remark,
    })
    ElMessage.success('档案已创建')
    createVisible.value = false
    await loadList()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

const genderText = (g?: string) => dictText(g, 'gender')
const residenceText = (r?: string) => dictText(r, 'residenceType')
const fmt = (t?: string) => (t ? String(t).replace('T', ' ').slice(0, 16) : '-')
const fmtDate = (t?: string) => (t ? String(t).slice(0, 10) : '-')

const stats = computed(() => [
  { iconComponent: 'User', value: elderList.value.length, label: '服务对象', iconBgColor: '#e6f7ff', iconColor: '#409eff' },
  { iconComponent: 'Male', value: elderList.value.filter((e) => e.gender === 'MALE').length, label: '男性', iconBgColor: '#e6f7ff', iconColor: '#409eff' },
  { iconComponent: 'Female', value: elderList.value.filter((e) => e.gender === 'FEMALE').length, label: '女性', iconBgColor: '#fef0f0', iconColor: '#f56c6c' },
  { iconComponent: 'House', value: elderList.value.filter((e) => e.residenceType === 'TEMPORARY').length, label: '临时居住', iconBgColor: '#fdf6ec', iconColor: '#e6a23c' },
])

const filteredList = computed(() => {
  return elderList.value.filter((e) => {
    if (filterName.value && !e.name.includes(filterName.value)) return false
    if (filterPhone.value && !(e.phone || '').includes(filterPhone.value)) return false
    return true
  })
})

async function loadList() {
  loading.value = true
  try {
    const res = await getElderList({ page: 1, size: 100 })
    if (res.data.code === 200) elderList.value = res.data.data?.list || []
  } finally {
    loading.value = false
  }
}

async function showDetail(row: ElderVO) {
  detail.value = row
  detailVisible.value = true
  activeTab.value = 'base'
  healthNotes.value = []
  fallRecords.value = []
  // 并行加载健康备注与跌倒记录
  try {
    const [noteRes, fallRes] = await Promise.all([
      getHealthNoteList({ elderName: row.name, page: 1, size: 50 }),
      getFallList({ elderName: row.name, page: 1, size: 50 }),
    ])
    healthNotes.value = noteRes.data.data?.list || []
    fallRecords.value = fallRes.data.data?.list || []
  } catch {
    /* 忽略 */
  }
}

onMounted(loadList)
</script>
