<template>
  <el-dialog v-model="visible" title="执行记录" width="min(1060px, 96vw)">
    <template v-if="plan">
      <strong>{{ plan.name }}</strong>
      <div class="summary">
        <span>计划 {{ plan.totalCount }} 次</span><span>已执行 {{ plan.executedCount }} 次</span>
        <span>完成率 {{ plan.progress }}%</span><span>异常 {{ plan.abnormalCount }} 次</span>
        <span>平均评分 {{ plan.avgExecRating ?? '—' }}</span>
      </div>
      <el-table :data="records" border max-height="460" empty-text="暂无执行记录">
        <el-table-column label="执行时间" width="166"
          ><template #default="{ row }">{{
            formatDateTime(row.executeDate) || '未记录'
          }}</template></el-table-column
        >
        <el-table-column label="老人档案" width="126"
          ><template #default="{ row }"
            >{{ row.elderName }} <span v-if="row.elderId">#{{ row.elderId }}</span></template
          ></el-table-column
        >
        <el-table-column prop="executor" label="执行人" width="90" />
        <el-table-column label="执行状态" width="95"
          ><template #default="{ row }">{{
            statusText(row.status, 'executeStatus')
          }}</template></el-table-column
        >
        <el-table-column prop="rating" label="评分" width="60" />
        <el-table-column label="备注" min-width="110"
          ><template #default="{ row }">{{
            row.note ?? row.remark ?? '—'
          }}</template></el-table-column
        >
        <el-table-column label="附件" min-width="144"
          ><template #default="{ row }">
            <div v-for="entry in row.attachments" :key="entry">
              <el-link v-if="stored(entry)" type="primary" @click="download(row.id, entry)">{{
                entry.slice(65)
              }}</el-link>
              <span v-else>{{ entry }}（历史名称）</span>
            </div>
            <span v-if="!row.attachments?.length">—</span>
          </template></el-table-column
        >
        <el-table-column v-if="plan.status === 'ongoing'" label="操作" width="72"
          ><template #default="{ row }">
            <el-button v-if="row.elderId" link type="primary" @click="edit(row)">编辑</el-button>
          </template></el-table-column
        >
      </el-table>
    </template>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button v-if="plan?.status === 'ongoing'" type="primary" @click="edit()"
        >添加执行记录</el-button
      >
    </template>
  </el-dialog>
  <el-dialog
    v-model="editing"
    :title="recordId ? '编辑执行记录' : '添加执行记录'"
    width="min(540px, 96vw)"
    :close-on-click-modal="false"
    :show-close="!saving"
    :close-on-press-escape="!saving"
    destroy-on-close
  >
    <el-form label-width="100px" :disabled="saving">
      <el-form-item label="方案名称">{{ plan?.name }}</el-form-item>
      <el-form-item label="执行时间" required>
        <el-date-picker
          type="datetime"
          v-model="form.executeDate"
          value-format="YYYY-MM-DDTHH:mm:ss"
          placeholder="选择实际执行时间"
        />
      </el-form-item>
      <el-form-item label="老人档案" required>
        <el-select v-model="form.elderId" :disabled="!!recordId" placeholder="请选择老人">
          <el-option
            v-for="id in plan?.associatedElders"
            :key="id"
            :label="elderNameOf(id) + ' #' + id"
            :value="id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="执行人" required
        ><el-input v-model.trim="form.executor" maxlength="100" placeholder="请输入执行人"
      /></el-form-item>
      <el-form-item label="执行状态" required>
        <el-select v-model="form.status">
          <el-option
            v-for="v in ['NORMAL', 'PARTIAL', 'SKIPPED', 'ABNORMAL']"
            :key="v"
            :label="statusText(v, 'executeStatus')"
            :value="v"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="评分" required
        ><el-rate v-model="form.rating" show-score
      /></el-form-item>
      <el-form-item label="备注"
        ><el-input
          v-model="form.note"
          type="textarea"
          maxlength="1000"
          :rows="2"
          placeholder="请输入备注"
      /></el-form-item>
      <el-form-item label="附件">
        <el-upload
          action="#"
          v-model:file-list="files"
          :auto-upload="false"
          :limit="5"
          multiple
          accept=".jpg,.jpeg,.png,.mp4,.pdf"
          :on-exceed="tooMany"
        >
          <el-button size="small">选择附件</el-button>
          <template #tip
            ><div class="el-upload__tip">
              JPEG、PNG、PDF 或 MP4，每个不超过 10 MB，最多 5 个。保存时上传。
            </div></template
          >
        </el-upload>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="editing = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{
        recordId ? '保存修改' : '确认添加'
      }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, type UploadUserFile } from 'element-plus'
import {
  getInterventionById,
  getInterventionRecords,
  saveInterventionRecord,
  downloadRecordAttachment,
  type InterventionRecordVO,
  type ExecRecordSaveDTO,
} from '@/api/intervention'
import { collectPages } from '@/utils/reportRows'
import { statusText } from '@/utils/statusText'
import { formatDateTime } from '@/utils/serializedFields'
import { mapIntervention } from '@/composables/useInterventionData'

defineProps<{ elderNameOf: (id: unknown) => string }>()
const emit = defineEmits<{ saved: [] }>()
const plan = ref<ReturnType<typeof mapIntervention>>()
const records = ref<InterventionRecordVO[]>([])
const visible = ref(false),
  editing = ref(false),
  saving = ref(false)
const recordId = ref<number>()
const form = ref<ExecRecordSaveDTO>({} as ExecRecordSaveDTO)
type Attachment = UploadUserFile & { entry?: string }
const files = ref<Attachment[]>([])
const stored = (entry: string) => /^[a-f0-9]{64}:/.test(entry)
const tooMany = () => ElMessage.warning('最多 5 个附件，请减少文件后重试')

async function open(id: number, add = false) {
  const { data } = await getInterventionById(id)
  const next = mapIntervention(data.data)
  if (add) {
    plan.value = next
    if (next.status === 'ongoing') edit()
    else ElMessage.warning('方案状态已变化，当前无法添加记录')
    return
  }
  records.value = await collectPages((params) => getInterventionRecords(id, params), { size: 100 })
  plan.value = next
  visible.value = true
}
function edit(row?: InterventionRecordVO) {
  const now = new Date()
  recordId.value = row?.id
  form.value = {
    interventionId: plan.value.id,
    elderId:
      row?.elderId ??
      (plan.value.associatedElders.length === 1 ? plan.value.associatedElders[0] : undefined),
    executeDate: row
      ? row.executeDate?.replace(' ', 'T') || ''
      : new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 19),
    executor: row?.executor ?? '',
    status: row ? row.status?.toUpperCase() || '' : 'NORMAL',
    rating: row ? (row.rating ?? 0) : 4,
    note: row?.note ?? row?.remark ?? '',
  }
  files.value = (row?.attachments ?? []).map((entry) => ({
    entry,
    name: stored(entry) ? entry.slice(65) : entry,
    status: 'success',
  }))
  editing.value = true
}
async function save() {
  if (saving.value) return
  if (
    !form.value.elderId ||
    !form.value.executor ||
    !form.value.executeDate ||
    !form.value.status ||
    !form.value.rating
  ) {
    ElMessage.warning('请填写执行时间、老人档案、执行人、状态和评分')
    return
  }
  const raw = files.value.flatMap((f) => (f.raw ? [f.raw] : []))
  if (
    raw.some((f) => !f.size || f.size > 10 * 1024 * 1024 || !/\.(jpe?g|png|mp4|pdf)$/i.test(f.name))
  ) {
    ElMessage.warning('附件格式不支持、文件为空或超过 10 MB')
    return
  }
  saving.value = true
  try {
    await saveInterventionRecord(
      { ...form.value, attachments: files.value.flatMap((f) => (f.entry ? [f.entry] : [])) },
      raw,
      recordId.value,
    )
    editing.value = false
    ElMessage.success('执行记录已保存')
    emit('saved')
    await open(form.value.interventionId)
  } catch {
    /* 请求拦截器显示错误，保存失败时保留表单和文件。 */
  } finally {
    saving.value = false
  }
}
async function download(id: number, entry: string) {
  try {
    const { data } = await downloadRecordAttachment(id, entry.slice(0, 64))
    const url = URL.createObjectURL(data)
    const link = document.createElement('a')
    link.href = url
    link.download = entry.slice(65)
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch {
    /* 请求拦截器显示错误。 */
  }
}
defineExpose({ open })
</script>

<style scoped>
.summary {
  display: flex;
  gap: 12px 16px;
  flex-wrap: wrap;
  margin: 14px 0;
}
</style>
