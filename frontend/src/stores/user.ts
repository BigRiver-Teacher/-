import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { login as loginApi, type UserInfoVO } from '@/api/auth'
import { clearTabs } from '@/utils/tabSession'
import request from '@/utils/request'
import { getUserProfile } from '@/api/user'

export const useUserStore = defineStore('user', () => {
  // ===== state =====
  const token = ref<string>(localStorage.getItem('token') || '')
  const userInfo = ref<UserInfoVO | null>(null)
  /** 上次登录失败原因：network 连不上后端 / server 5xx / credential 账号密码问题 / unknown */
  const lastLoginError = ref<'network' | 'server' | 'credential' | 'unknown' | null>(null)

  const avatarUrl=ref('')
  let avatarKey=''
  async function syncAvatar(){
    const current=token.value
    const key=userInfo.value?.avatar
    if(key && avatarKey===key && avatarUrl.value)return
    if(avatarUrl.value) URL.revokeObjectURL(avatarUrl.value)
    avatarUrl.value=''
    avatarKey=key||''
    if(!key||!current)return
    const res=await request.get('/user/avatar',{responseType:'blob'})
    if(current===token.value && key===userInfo.value?.avatar && res.data.type.startsWith('image/')){
      if(avatarUrl.value) URL.revokeObjectURL(avatarUrl.value)
      avatarUrl.value=URL.createObjectURL(res.data)
    }
  }
  // ===== getters =====
  const isLoggedIn = computed(() => !!token.value)

  // ===== actions =====

  /** 登录：调用后端登录接口，返回 true 表示登录成功 */
  async function login(username: string, password: string): Promise<boolean> {
    try {
      const res = await loginApi({ username, password })
      // res.data 结构：{ code, message, data: { token, userInfo }, timestamp }
      const body = res.data
      if (!body.data?.token) {
        console.error('登录响应数据结构异常')
        lastLoginError.value = 'unknown'
        return false
      }
      clearTabs()
      token.value = body.data.token
      userInfo.value = body.data.userInfo ?? null
      localStorage.setItem('token', body.data.token)
      localStorage.setItem('role', body.data.userInfo?.role ?? '')
      void syncAvatar().catch(() => console.warn('头像加载失败'))
      lastLoginError.value = null
      return true
    } catch (err: any) {
      // 区分「连不上后端」与「账号密码错误」：前者不应提示用户去检查账号密码
      const isAxiosError = !!err?.isAxiosError
      if (!err?.response && (isAxiosError || err?.code === 'ERR_NETWORK' || err?.code === 'ECONNABORTED')) {
        lastLoginError.value = 'network'
      } else if ((err?.response?.status ?? 0) >= 500) {
        lastLoginError.value = 'server'
      } else {
        lastLoginError.value = 'credential'
      }
      console.error('登录异常',lastLoginError.value)
      return false
    }
  }

  /** 获取当前用户信息 */
  async function fetchUserInfo(): Promise<void> {
    try {
      const current = token.value
      const res = await getUserProfile()
      if (!current || token.value !== current) return
      const body = res.data
      if (!body.data) {
        console.error('获取用户信息失败，响应数据为空')
        return
      }
      userInfo.value = body.data
      await syncAvatar()
    } catch (err) {
      console.error('获取用户信息异常:', err)
    }
  }

  /** 存储登录 token */
  function setToken(val: string): void {
    if (token.value !== val) {
      clearTabs()
      userInfo.value = null
    }
    token.value = val
    localStorage.setItem('token', val)
  }

  /** 清空 token，退出登录 */
  function clearToken(): void {
    clearTabs()
    token.value = ''
    userInfo.value = null
    void syncAvatar()
    localStorage.removeItem('token')
    localStorage.removeItem('role')
  }

  return {
    token,
    userInfo,
    avatarUrl,
    isLoggedIn,
    lastLoginError,
    login,
    fetchUserInfo,
    setToken,
    clearToken,
  }
})
