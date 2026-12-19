import { effectScope, ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ElMessage, ElMessageBox } from 'element-plus'
import { addExpert, deleteExpert, updateExpert, updateExpertSchedule } from '@/api/expert'
import { addConsult, assignConsult, completeConsult, deleteConsult } from '@/api/consult'
import { useExpertInteractions } from './useExpertInteractions'

vi.mock('@/api/expert', () => ({
  addExpert: vi.fn(),
  deleteExpert: vi.fn(),
  getExpertById: vi.fn(),
  updateExpert: vi.fn(),
  updateExpertSchedule: vi.fn(),
}))
vi.mock('@/api/consult', () => ({
  addConsult: vi.fn(),
  assignConsult: vi.fn(),
  completeConsult: vi.fn(),
  deleteConsult: vi.fn(),
}))
vi.mock('element-plus', async (importOriginal) => {
  const original = await importOriginal<typeof import('element-plus')>()
  return {
    ...original,
    ElMessage: { success: vi.fn(), warning: vi.fn() },
    ElMessageBox: { confirm: vi.fn() },
  }
})

const mockAddExpert = vi.mocked(addExpert)
const mockUpdateExpert = vi.mocked(updateExpert)
const mockDeleteExpert = vi.mocked(deleteExpert)
const mockUpdateExpertSchedule = vi.mocked(updateExpertSchedule)
const mockAddConsult = vi.mocked(addConsult)
const mockAssignConsult = vi.mocked(assignConsult)
const mockCompleteConsult = vi.mocked(completeConsult)
const mockDeleteConsult = vi.mocked(deleteConsult)

function setup() {
  const expertList = ref<any[]>([
    { id: 1, name: '王医生', title: '主任医师', status: 'online', rating: 4.5 },
    { id: 2, name: '李医生', title: '康复师', status: 'offline' },
  ])
  const consultList = ref<any[]>([
    { id: 10, elderName: '赵阿姨', content: '睡眠问题', status: 'ongoing' },
  ])
  const loadData = vi.fn().mockResolvedValue(undefined)
  const loadConsultList = vi.fn().mockResolvedValue(undefined)
  const updateStats = vi.fn()
  const scope = effectScope()
  const interactions = scope.run(() =>
    useExpertInteractions({
      expertList,
      consultList,
      loadData,
      loadConsultList,
      updateStats,
    }),
  )!
  return { ...interactions, expertList, consultList, loadData, loadConsultList, updateStats, scope }
}

afterEach(() => {
  vi.resetAllMocks()
})

describe('useExpertInteractions expert dialogs', () => {
  it('initializes add defaults and copies the selected row for editing', () => {
    const page = setup()
    page.expertFormData.name = '旧值'
    page.handleAddExpert()
    expect(page.expertDialogTitle.value).toBe('添加专家')
    expect(page.expertFormData).toMatchObject({ name: '', status: 'online' })
    page.expertFormRef.value = { resetFields: vi.fn() }
    page.handleEditExpert(page.expertList.value[0])
    expect(page.expertDialogTitle.value).toBe('编辑专家')
    expect(page.expertFormData).toMatchObject({ name: '王医生', rating: 4.5 })
    page.expertFormData.name = '未保存'
    page.handleAddExpert()
    expect(page.expertFormData.name).toBe('')
    expect(page.expertFormRef.value.resetFields).toHaveBeenCalledOnce()
    page.scope.stop()
  })

  it('maps add and edit payloads and refreshes only after success', async () => {
    const page = setup()
    page.expertFormRef.value = { validate: (callback: (valid: boolean) => void) => callback(true) }
    page.expertFormData.name = '新专家'
    page.expertFormData.title = '康复师'
    page.expertFormData.specialty = '康复'
    page.expertFormData.institution = '社区中心'
    page.expertFormData.phone = '13800000000'
    page.expertFormData.status = 'busy'
    mockAddExpert.mockResolvedValue({} as any)
    await page.submitExpert()
    expect(mockAddExpert).toHaveBeenCalledWith({
      name: '新专家',
      title: '康复师',
      specialty: '康复',
      institution: '社区中心',
      phone: '13800000000',
      status: 'BUSY',
    })
    expect(page.expertDialogVisible.value).toBe(false)
    expect(page.loadData).toHaveBeenCalledOnce()
    await Promise.resolve()
    await Promise.resolve()

    page.handleEditExpert(page.expertList.value[0])
    mockUpdateExpert.mockResolvedValue({} as any)
    await page.submitExpert()
    expect(mockUpdateExpert).toHaveBeenCalledWith(
      1,
      expect.objectContaining({
        status: 'ACTIVE',
        rating: 4.5,
      }),
    )
    expect(page.loadData).toHaveBeenCalledTimes(2)
    page.scope.stop()
  })

  it('keeps the edit dialog and data after a failed update', async () => {
    const page = setup()
    page.expertFormRef.value = { validate: (callback: (valid: boolean) => void) => callback(true) }
    page.handleEditExpert(page.expertList.value[0])
    mockUpdateExpert.mockRejectedValue(new Error('failed'))
    await page.submitExpert()
    expect(page.expertDialogVisible.value).toBe(true)
    expect(page.expertFormData.name).toBe('王医生')
    expect(page.loadData).not.toHaveBeenCalled()
    page.scope.stop()
  })

  it('resets schedule defaults and updates the local row after a successful save', async () => {
    const page = setup()
    page.scheduleData.remark = '临时'
    page.handleSchedule(page.expertList.value[0])
    expect(page.scheduleData).toMatchObject({
      dates: [],
      startTime: '08:00',
      endTime: '17:00',
      shift: 'full',
      remark: '',
    })
    page.scheduleData.dates = [new Date(2026, 11, 18)]
    mockUpdateExpertSchedule.mockResolvedValue({} as any)
    await page.submitSchedule()
    expect(mockUpdateExpertSchedule).toHaveBeenCalledWith(1, {
      schedule: '12月18日 全天班 (08:00-17:00)',
    })
    expect(page.expertList.value[0].schedule).toBe('12月18日 全天班 (08:00-17:00)')
    expect(page.scheduleDialogVisible.value).toBe(false)
    page.scope.stop()
  })
})

describe('useExpertInteractions consultation dialogs', () => {
  it('resets creation fields and filters assignment candidates to online and busy experts', () => {
    const page = setup()
    page.consultFormData.elderName = '旧名字'
    page.handleAddConsult()
    expect(page.consultFormData).toEqual({
      elderName: '',
      type: '',
      urgency: 'normal',
      content: '',
    })
    expect(page.availableExperts.value).toEqual([{ label: '王医生 (主任医师)', value: 1 }])
    page.handleAssignExpert(page.consultList.value[0])
    expect(page.assignExpertId.value).toBeNull()
    expect(page.assignConsult.value.id).toBe(10)
    page.scope.stop()
  })

  it('maps consultation requests, refreshes lists and statistics, and retains failed forms', async () => {
    const page = setup()
    let submitAction: Promise<void> | undefined
    page.consultFormRef.value = {
      validate: (callback: (valid: boolean) => Promise<void>) => {
        submitAction = callback(true)
      },
    }
    Object.assign(page.consultFormData, {
      elderName: '赵阿姨',
      type: '健康咨询',
      urgency: 'urgent',
      content: '睡眠问题',
    })
    mockAddConsult.mockResolvedValue({} as any)
    page.submitConsult()
    await submitAction
    expect(mockAddConsult).toHaveBeenCalledWith({
      elderName: '赵阿姨',
      type: '健康咨询',
      urgency: 'urgent',
      content: '睡眠问题',
    })
    expect(page.loadConsultList).toHaveBeenCalledOnce()
    expect(page.updateStats).toHaveBeenCalledOnce()

    page.handleAssignExpert(page.consultList.value[0])
    page.assignExpertId.value = 1
    mockAssignConsult.mockResolvedValue({} as any)
    await page.submitAssign()
    expect(mockAssignConsult).toHaveBeenCalledWith(10, 1)

    page.handleCompleteConsult(page.consultList.value[0])
    page.completeForm.reply = '请注意休息'
    page.completeForm.rating = 0
    mockCompleteConsult.mockRejectedValueOnce(new Error('failed'))
    await page.submitComplete()
    expect(mockCompleteConsult).toHaveBeenCalledWith(10, {
      reply: '请注意休息',
      rating: 5,
      feedback: '',
    })
    expect(page.completeDialogVisible.value).toBe(true)
    expect(page.completeForm.reply).toBe('请注意休息')
    page.scope.stop()
  })

  it('prevents duplicate submissions and supports canceling delete confirmation', async () => {
    const page = setup()
    let resolveCreate!: (value: unknown) => void
    mockAddConsult.mockReturnValue(
      new Promise((resolve) => {
        resolveCreate = resolve
      }) as any,
    )
    page.consultFormRef.value = { validate: (callback: (valid: boolean) => void) => callback(true) }
    Object.assign(page.consultFormData, {
      elderName: '赵阿姨',
      type: '健康咨询',
      urgency: 'normal',
      content: '睡眠问题',
    })
    page.submitConsult()
    page.submitConsult()
    expect(mockAddConsult).toHaveBeenCalledOnce()
    resolveCreate({})
    await Promise.resolve()
    await Promise.resolve()

    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce(new Error('cancelled'))
    page.handleDeleteConsult(page.consultList.value[0])
    await Promise.resolve()
    await Promise.resolve()
    expect(mockDeleteConsult).not.toHaveBeenCalled()
    page.scope.stop()
  })
})
