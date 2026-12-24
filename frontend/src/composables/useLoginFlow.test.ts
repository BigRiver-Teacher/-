import { effectScope } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { register, sendRegisterCode, sendResetCode, resetPassword } from '@/api/auth'
import { useLoginFlow } from './useLoginFlow'

vi.mock('@/api/auth', () => ({
  register: vi.fn(),
  sendRegisterCode: vi.fn(),
  sendResetCode: vi.fn(),
  resetPassword: vi.fn(),
}))
vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ login: vi.fn().mockResolvedValue(false), lastLoginError: null }),
}))
vi.mock('@/router', () => ({ default: { push: vi.fn() } }))
vi.mock('element-plus', () => ({ ElMessage: { warning: vi.fn(), success: vi.fn(), error: vi.fn() } }))

afterEach(() => vi.resetAllMocks())

describe('useLoginFlow', () => {
  it('validates login and registration fields before calling APIs', async () => {
    const scope = effectScope()
    const flow = scope.run(() => useLoginFlow())!
    await flow.Login()
    expect(flow.isLoading.value).toBe(false)

    flow.registerForm.phone = '13800000000'
    flow.registerForm.verifyCode = '123456'
    flow.registerForm.password = '123456'
    flow.registerForm.passwordAgain = '654321'
    await flow.handleRegister()
    expect(register).not.toHaveBeenCalled()
    scope.stop()
  })

  it('submits registration and sends reset or registration codes', async () => {
    vi.mocked(register).mockResolvedValue({} as any)
    vi.mocked(sendRegisterCode).mockResolvedValue({} as any)
    vi.mocked(sendResetCode).mockResolvedValue({} as any)
    const scope = effectScope()
    const flow = scope.run(() => useLoginFlow())!

    flow.registerForm.phone = '13800000000'
    flow.registerForm.verifyCode = '123456'
    flow.registerForm.password = '123456'
    flow.registerForm.passwordAgain = '123456'
    await flow.handleRegister()
    expect(register).toHaveBeenCalledWith({ phone: '13800000000', verifyCode: '123456', password: '123456' })

    flow.registerForm.phone = '13800000000'
    await flow.sendVerifyCodeRegister()
    expect(sendRegisterCode).toHaveBeenCalledWith('13800000000')
    flow.closeForgotDialog()

    flow.forgotForm.email = 'user@example.com'
    await flow.sendVerifyCode()
    expect(sendResetCode).toHaveBeenCalledWith('user@example.com')
    expect(flow.countdown.value).toBe(60)
    flow.closeForgotDialog()
    expect(flow.countdown.value).toBe(0)
    scope.stop()
  })

  it('fills demo credentials without submitting', () => {
    const scope = effectScope()
    const flow = scope.run(() => useLoginFlow())!
    flow.fillDemo(flow.demoAccounts[0])
    expect(flow.username.value).toBe('13800000000')
    expect(flow.password.value).toBe('123456')
    expect(flow.demoFilled.value).toBe('管理员')
    scope.stop()
  })

  it('resets password after form validation and closes the dialog', async () => {
    vi.mocked(resetPassword).mockResolvedValue({} as any)
    const scope = effectScope()
    const flow = scope.run(() => useLoginFlow())!
    flow.forgotForm.email = 'user@example.com'
    flow.forgotForm.verifyCode = '123456'
    flow.forgotForm.newPassword = 'newpass1'
    flow.forgotForm.confirmPassword = 'newpass1'
    flow.forgotFormRef.value = { resetFields: vi.fn(), validate: vi.fn().mockResolvedValue(true) }

    flow.openForgotDialog()
    flow.forgotForm.email = 'user@example.com'
    flow.forgotForm.verifyCode = '123456'
    flow.forgotForm.newPassword = 'newpass1'
    flow.forgotForm.confirmPassword = 'newpass1'
    flow.forgotFormRef.value = { resetFields: vi.fn(), validate: vi.fn().mockResolvedValue(true) }
    await flow.submitForgotPassword()

    expect(resetPassword).toHaveBeenCalledWith({
      email: 'user@example.com',
      verifyCode: '123456',
      newPassword: 'newpass1',
    })
    expect(flow.forgotDialogVisible.value).toBe(false)
    scope.stop()
  })
})
