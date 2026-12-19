import { computed, reactive, ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  addExpert,
  deleteExpert,
  getExpertById,
  updateExpert,
  updateExpertSchedule,
} from '@/api/expert'
import { addConsult, assignConsult, completeConsult, deleteConsult } from '@/api/consult'
import { formatSchedule, STATUS_CODE_MAP, STATUS_TEXT_MAP, TITLE_TEXT_MAP } from './useExpertData'

type ExpertRecord = Record<string, any>
type ConsultRecord = Record<string, any>

interface InteractionOptions {
  expertList: Ref<ExpertRecord[]>
  consultList: Ref<ConsultRecord[]>
  loadData: () => Promise<void>
  loadConsultList: () => Promise<void>
  updateStats: () => void
}

const defaultExpertForm = () => ({
  name: '',
  title: '',
  specialty: '',
  institution: '',
  phone: '',
  status: 'online',
})
const defaultConsultForm = () => ({ elderName: '', type: '', urgency: 'normal', content: '' })

export const expertFormRules = {
  name: [{ required: true, message: '请输入专家姓名', trigger: 'blur' }],
  title: [{ required: true, message: '请选择职称', trigger: 'change' }],
  specialty: [{ required: true, message: '请输入专业领域', trigger: 'blur' }],
  phone: [{ required: true, message: '请输入联系电话', trigger: 'blur' }],
}

export const consultFormRules = {
  elderName: [{ required: true, message: '请输入老人姓名', trigger: 'blur' }],
  type: [{ required: true, message: '请选择咨询类型', trigger: 'change' }],
  content: [{ required: true, message: '请输入咨询内容', trigger: 'blur' }],
}

export function useExpertInteractions({
  expertList,
  consultList,
  loadData,
  loadConsultList,
  updateStats,
}: InteractionOptions) {
  const expertDialogVisible = ref(false)
  const expertDialogTitle = ref('添加专家')
  const isEditExpert = ref(false)
  const editExpertId = ref<number | null>(null)
  const expertFormData = reactive<Record<string, any>>(defaultExpertForm())
  const expertFormRef = ref<any>(null)
  const expertSubmitting = ref(false)

  function handleAddExpert() {
    isEditExpert.value = false
    editExpertId.value = null
    expertDialogTitle.value = '添加专家'
    Object.assign(expertFormData, defaultExpertForm())
    expertFormRef.value?.resetFields()
    expertDialogVisible.value = true
  }

  function handleEditExpert(row: ExpertRecord) {
    isEditExpert.value = true
    editExpertId.value = row.id
    expertDialogTitle.value = '编辑专家'
    Object.assign(expertFormData, row)
    expertDialogVisible.value = true
  }

  async function submitExpert() {
    if (expertSubmitting.value) return
    expertSubmitting.value = true
    expertFormRef.value?.validate(async (valid: boolean) => {
      if (!valid) {
        expertSubmitting.value = false
        return
      }
      const payload = {
        name: expertFormData.name,
        title: expertFormData.title,
        specialty: expertFormData.specialty,
        institution: expertFormData.institution,
        phone: expertFormData.phone,
        status: STATUS_CODE_MAP[expertFormData.status] || expertFormData.status,
      }
      try {
        if (isEditExpert.value) {
          await updateExpert(editExpertId.value!, {
            ...payload,
            rating: expertFormData.rating ?? 0,
          })
          ElMessage.success('更新成功')
        } else {
          await addExpert(payload)
          ElMessage.success('添加成功')
        }
        expertDialogVisible.value = false
        await loadData()
      } catch {
        // 错误提示由响应拦截器处理，失败时保留弹窗和表单。
      } finally {
        expertSubmitting.value = false
      }
    })
  }

  function handleDeleteExpert(row: ExpertRecord) {
    ElMessageBox.confirm('确定要删除专家 "' + row.name + '" 吗？', '删除确认', {
      confirmButtonText: '确定删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
      .then(async () => {
        await deleteExpert(row.id)
        ElMessage.success('删除成功')
        await loadData()
      })
      .catch(() => {})
  }

  const scheduleDialogVisible = ref(false)
  const scheduleExpert = ref<ExpertRecord | null>(null)
  const scheduleSubmitting = ref(false)
  const scheduleData = reactive({
    dates: [] as Date[],
    startTime: '08:00',
    endTime: '17:00',
    shift: 'full',
    remark: '',
  })

  function handleSchedule(row: ExpertRecord) {
    scheduleExpert.value = row
    scheduleData.dates = []
    scheduleData.startTime = '08:00'
    scheduleData.endTime = '17:00'
    scheduleData.shift = 'full'
    scheduleData.remark = ''
    scheduleDialogVisible.value = true
  }

  async function submitSchedule() {
    if (scheduleSubmitting.value) return
    if (!scheduleData.dates || scheduleData.dates.length === 0) {
      ElMessage.warning('请选择排班日期')
      return
    }
    const expert = expertList.value.find((item) => item.id === scheduleExpert.value?.id)
    if (!expert) return
    scheduleSubmitting.value = true
    const dateStr = scheduleData.dates
      .map((value) => {
        const date = new Date(value)
        return date.getMonth() + 1 + '月' + date.getDate() + '日'
      })
      .join('、')
    const shiftMap: Record<string, string> = {
      morning: '上午班',
      afternoon: '下午班',
      full: '全天班',
    }
    const schedule =
      dateStr +
      ' ' +
      shiftMap[scheduleData.shift] +
      ' (' +
      scheduleData.startTime +
      '-' +
      scheduleData.endTime +
      ')'
    try {
      await updateExpertSchedule(expert.id, { schedule })
      expert.schedule = schedule
      ElMessage.success('排班保存成功')
      scheduleDialogVisible.value = false
    } catch {
      // 错误提示由响应拦截器处理，失败时保留弹窗。
    } finally {
      scheduleSubmitting.value = false
    }
  }

  const expertDetailVisible = ref(false)
  const expertDetailData = ref<ExpertRecord | null>(null)
  async function handleViewExpert(row: ExpertRecord) {
    try {
      const res = await getExpertById(row.id)
      const detail = res.data.data
      expertDetailData.value = detail
        ? {
            ...detail,
            title:
              TITLE_TEXT_MAP[detail.titleText || detail.title] || detail.titleText || detail.title,
            status: STATUS_TEXT_MAP[detail.status] || detail.status,
            schedule: formatSchedule(detail.schedule),
          }
        : row
    } catch {
      expertDetailData.value = row
    }
    expertDetailVisible.value = true
  }

  const consultDetailVisible = ref(false)
  const consultDetailData = ref<ConsultRecord | null>(null)
  const assignDialogVisible = ref(false)
  const assignConsultRow = ref<ConsultRecord | null>(null)
  const assignExpertId = ref<number | null>(null)
  const completeDialogVisible = ref(false)
  const completeForm = reactive({ reply: '', rating: 0, feedback: '' })
  const addConsultDialogVisible = ref(false)
  const consultFormData = reactive<Record<string, any>>(defaultConsultForm())
  const consultFormRef = ref<any>(null)
  const consultSubmitting = ref(false)
  const assignSubmitting = ref(false)
  const completeSubmitting = ref(false)

  function handleViewConsult(row: ConsultRecord) {
    consultDetailData.value = row
    consultDetailVisible.value = true
  }
  function handleAddConsult() {
    Object.assign(consultFormData, defaultConsultForm())
    consultFormRef.value?.resetFields()
    addConsultDialogVisible.value = true
  }
  function handleAssignExpert(row: ConsultRecord) {
    assignConsultRow.value = row
    assignExpertId.value = null
    assignDialogVisible.value = true
  }
  function handleCompleteConsult(row: ConsultRecord) {
    assignConsultRow.value = row
    completeForm.reply = ''
    completeForm.rating = 0
    completeForm.feedback = ''
    completeDialogVisible.value = true
  }
  function handleDeleteConsult(row: ConsultRecord) {
    ElMessageBox.confirm('确定要删除 "' + row.elderName + '" 的咨询记录吗？', '删除确认', {
      confirmButtonText: '确定删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
      .then(async () => {
        try {
          await deleteConsult(row.id)
          ElMessage.success('删除成功')
          await loadConsultList()
          updateStats()
        } catch {
          // 错误提示由响应拦截器处理。
        }
      })
      .catch(() => {})
  }

  const availableExperts = computed(() =>
    expertList.value
      .filter((item) => item.status === 'online' || item.status === 'busy')
      .map((item) => ({ label: item.name + ' (' + item.title + ')', value: item.id })),
  )

  async function submitAssign() {
    if (assignSubmitting.value) return
    if (!assignExpertId.value) {
      ElMessage.warning('请选择专家')
      return
    }
    const expert = expertList.value.find((item) => item.id === assignExpertId.value)
    const consult = consultList.value.find((item) => item.id === assignConsultRow.value?.id)
    if (!consult || !expert) return
    assignSubmitting.value = true
    try {
      await assignConsult(consult.id, expert.id)
      ElMessage.success('已分配给专家 ' + expert.name)
      assignDialogVisible.value = false
      await loadConsultList()
      updateStats()
    } catch {
      // 错误提示由响应拦截器处理，失败时保留弹窗和选择。
    } finally {
      assignSubmitting.value = false
    }
  }

  async function submitComplete() {
    if (completeSubmitting.value) return
    if (!completeForm.reply) {
      ElMessage.warning('请输入专家回复')
      return
    }
    const consult = consultList.value.find((item) => item.id === assignConsultRow.value?.id)
    if (!consult) return
    completeSubmitting.value = true
    try {
      await completeConsult(consult.id, {
        reply: completeForm.reply,
        rating: Math.round(completeForm.rating) || 5,
        feedback: completeForm.feedback || '',
      })
      ElMessage.success('咨询已完成')
      completeDialogVisible.value = false
      await loadConsultList()
      updateStats()
    } catch {
      // 错误提示由响应拦截器处理，失败时保留弹窗和表单。
    } finally {
      completeSubmitting.value = false
    }
  }

  function submitConsult() {
    if (consultSubmitting.value) return
    consultSubmitting.value = true
    consultFormRef.value?.validate(async (valid: boolean) => {
      if (!valid) {
        consultSubmitting.value = false
        return
      }
      try {
        await addConsult({
          elderName: consultFormData.elderName,
          type: consultFormData.type,
          urgency: consultFormData.urgency,
          content: consultFormData.content,
        })
        ElMessage.success('咨询创建成功')
        addConsultDialogVisible.value = false
        await loadConsultList()
        updateStats()
      } catch {
        // 错误提示由响应拦截器处理，失败时保留弹窗和表单。
      } finally {
        consultSubmitting.value = false
      }
    })
  }

  return {
    expertDialogVisible,
    expertDialogTitle,
    isEditExpert,
    editExpertId,
    expertFormData,
    expertFormRules,
    expertFormRef,
    expertSubmitting,
    handleAddExpert,
    handleEditExpert,
    submitExpert,
    handleDeleteExpert,
    scheduleDialogVisible,
    scheduleExpert,
    scheduleData,
    scheduleSubmitting,
    handleSchedule,
    submitSchedule,
    expertDetailVisible,
    expertDetailData,
    handleViewExpert,
    consultDetailVisible,
    consultDetailData,
    assignDialogVisible,
    assignConsult: assignConsultRow,
    assignExpertId,
    completeDialogVisible,
    completeForm,
    addConsultDialogVisible,
    consultFormData,
    consultFormRules,
    consultFormRef,
    consultSubmitting,
    assignSubmitting,
    completeSubmitting,
    handleViewConsult,
    handleAddConsult,
    handleAssignExpert,
    handleCompleteConsult,
    handleDeleteConsult,
    availableExperts,
    submitAssign,
    submitComplete,
    submitConsult,
  }
}
