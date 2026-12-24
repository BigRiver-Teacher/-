import { computed, getCurrentInstance, onBeforeUnmount, reactive, ref } from 'vue'
import router from '@/router'
import { ElMessage } from 'element-plus'
import { register, sendRegisterCode, sendResetCode, resetPassword } from '@/api/auth'
import { useUserStore } from '@/stores/user'

const CAPTCHA_POOL = '34679ACEFHKLMNPQRTUVWXY'

export const demoAccounts = [
  { label: '管理员', phone: '13800000000' },
  { label: '专家', phone: '13800001001' },
  { label: '陪护', phone: '13800002101' },
  { label: '家属', phone: '13800003001' },
]

export function useLoginFlow() {
  const username = ref('')
  const password = ref('')
  const verifyCode = ref('')
  const remember = ref(true)
  const isLoading = ref(false)
  const turn = ref(1)

  const captchaChars = ref<string[]>([])
  function refreshCaptcha() {
    const chars: string[] = []
    for (let i = 0; i < 4; i++) {
      chars.push(CAPTCHA_POOL[Math.floor(Math.random() * CAPTCHA_POOL.length)])
    }
    captchaChars.value = chars
  }

  function turnRegister() {
    turn.value = 0
    refreshCaptcha()
  }

  function turnLogin() {
    turn.value = 1
  }

  const forgotDialogVisible = ref(false)
  const forgotForm = reactive({
    email: '',
    verifyCode: '',
    newPassword: '',
    confirmPassword: '',
  })
  const forgotLoading = ref(false)
  const countdown = ref(0)
  let timer: ReturnType<typeof setInterval> | null = null

  const forgotRules = {
    email: [
      { required: true, message: '请输入邮箱地址', trigger: 'blur' },
      { type: 'email', message: '请输入正确的邮箱格式', trigger: 'blur' },
    ],
    verifyCode: [
      { required: true, message: '请输入验证码', trigger: 'blur' },
      { len: 6, message: '验证码为6位数字', trigger: 'blur' },
    ],
    newPassword: [
      { required: true, message: '请输入新密码', trigger: 'blur' },
      { min: 6, max: 20, message: '密码长度在6-20位之间', trigger: 'blur' },
    ],
    confirmPassword: [
      { required: true, message: '请确认密码', trigger: 'blur' },
      {
        validator: (_rule: unknown, value: string, callback: (err?: Error) => void) => {
          if (value !== forgotForm.newPassword) {
            callback(new Error('两次输入的密码不一致'))
          } else {
            callback()
          }
        },
        trigger: 'blur',
      },
    ],
  }

  const forgotFormRef = ref<any>(null)
  function openForgotDialog() {
    forgotDialogVisible.value = true
    Object.assign(forgotForm, { email: '', verifyCode: '', newPassword: '', confirmPassword: '' })
    forgotFormRef.value?.resetFields()
  }

  function clearCountdown() {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
    countdown.value = 0
  }

  function closeForgotDialog() {
    forgotDialogVisible.value = false
    clearCountdown()
  }

  function startCountdown() {
    countdown.value = 60
    timer = setInterval(() => {
      countdown.value--
      if (countdown.value <= 0) {
        clearCountdown()
      }
    }, 1000)
  }

  async function sendVerifyCode() {
    if (!forgotForm.email) {
      ElMessage.warning('请先输入邮箱地址')
      return
    }
    if (!/^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$/.test(forgotForm.email)) {
      ElMessage.warning('请输入正确的邮箱格式')
      return
    }
    if (countdown.value > 0) return

    try {
      await sendResetCode(forgotForm.email)
      ElMessage.success('验证码已发送到您的邮箱')
      startCountdown()
    } catch {
      ElMessage.error('发送验证码失败，请稍后重试')
    }
  }

  async function submitForgotPassword() {
    const valid = await forgotFormRef.value?.validate().catch(() => false)
    if (!valid) return

    forgotLoading.value = true
    try {
      await resetPassword({
        email: forgotForm.email,
        verifyCode: forgotForm.verifyCode,
        newPassword: forgotForm.newPassword,
      })
      ElMessage.success('密码重置成功！请使用新密码登录')
      closeForgotDialog()
    } catch {
      ElMessage.error('密码重置失败，请稍后重试')
    } finally {
      forgotLoading.value = false
    }
  }

  function forget() {
    openForgotDialog()
  }

  async function Login() {
    if (isLoading.value) return
    if (!/^[0-9]{11}$/.test(username.value)) {
      ElMessage.warning('请输入11位手机号')
      return
    }
    if (!/^.{6,}$/.test(password.value)) {
      ElMessage.warning('密码长度不少于6位')
      return
    }

    isLoading.value = true
    try {
      const userStore = useUserStore()
      const success = await userStore.login(username.value, password.value)
      if (success) {
        ElMessage.success('登录成功！')
        setTimeout(() => router.push('/home'), 500)
      } else if (userStore.lastLoginError === 'unknown') {
        ElMessage.error('登录响应异常，请稍后重试')
      }
    } catch (err) {
      console.error('登录失败:', err)
      ElMessage.error('登录失败，请稍后重试')
    } finally {
      isLoading.value = false
    }
  }

  const registerForm = reactive({ phone: '', verifyCode: '', password: '', passwordAgain: '' })

  async function sendVerifyCodeRegister() {
    const phone = registerForm.phone
    if (!phone) {
      ElMessage.warning('请先输入手机号')
      return
    }
    if (!/^1[3-9]\d{9}$/.test(phone)) {
      ElMessage.warning('请输入正确的手机号格式')
      return
    }
    if (countdown.value > 0) return

    try {
      await sendRegisterCode(phone)
      ElMessage.success('验证码已发送到您的手机')
      startCountdown()
    } catch {
      ElMessage.error('发送验证码失败，请稍后重试')
    }
  }

  async function handleRegister() {
    const phone = registerForm.phone
    const pwd = registerForm.password
    const passwordAgain = registerForm.passwordAgain
    const code = registerForm.verifyCode
    if (!phone) {
      ElMessage.warning('请输入手机号')
      return
    }
    if (!/^1[3-9]\d{9}$/.test(phone)) {
      ElMessage.warning('请输入正确的手机号格式')
      return
    }
    if (!code) {
      ElMessage.warning('请输入验证码')
      return
    }
    if (!pwd) {
      ElMessage.warning('请设置密码')
      return
    }
    if (pwd.length < 6) {
      ElMessage.warning('密码长度不能少于6位')
      return
    }
    if (pwd !== passwordAgain) {
      ElMessage.warning('两次输入的密码不一致')
      return
    }
    if (isLoading.value) return

    isLoading.value = true
    try {
      await register({ phone, verifyCode: code, password: pwd })
      ElMessage.success('注册成功！')
      const userStore = useUserStore()
      const loginSuccess = await userStore.login(phone, pwd)
      if (loginSuccess) {
        setTimeout(() => router.push('/home'), 500)
      } else {
        ElMessage.warning('自动登录失败，请手动登录')
        turnLogin()
      }
    } catch {
      ElMessage.error('注册失败，请稍后重试')
    } finally {
      isLoading.value = false
    }
  }

  const demoFilled = ref('')
  function fillDemo(item: { label: string; phone: string }) {
    username.value = item.phone
    password.value = '123456'
    demoFilled.value = item.label
  }

  const passwordScore = computed(() => {
    const value = registerForm.password
    if (!value) return 0
    let score = 0
    if (value.length >= 6) score++
    if (value.length >= 10) score++
    if (/[a-zA-Z]/.test(value) && /\d/.test(value)) score++
    if (/[^a-zA-Z0-9]/.test(value)) score++
    return Math.min(score, 4)
  })
  const passwordHint = computed(() => ['', '偏弱', '一般', '较强', '很强'][passwordScore.value])

  if (getCurrentInstance()) {
    onBeforeUnmount(clearCountdown)
  }

  return {
    username, password, verifyCode, remember, isLoading, turn, turnRegister, turnLogin,
    captchaChars, refreshCaptcha, forgotDialogVisible, forgotForm, forgotLoading, countdown,
    forgotRules, forgotFormRef, openForgotDialog, closeForgotDialog, sendVerifyCode,
    submitForgotPassword, forget, Login, registerForm, sendVerifyCodeRegister, handleRegister,
    demoAccounts, demoFilled, fillDemo, passwordScore, passwordHint,
  }
}
