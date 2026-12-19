import { ref } from 'vue'

/** 从大屏模块跳转到后台页面时记录的来源，用于右下角“返回大屏”按钮 */
export interface BigScreenOrigin {
  path: string
  label: string
}

const STORAGE_KEY = 'bigscreen-return-origin'

function readOrigin(): BigScreenOrigin | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    return raw ? (JSON.parse(raw) as BigScreenOrigin) : null
  } catch {
    return null
  }
}

export const bigScreenOrigin = ref<BigScreenOrigin | null>(readOrigin())

export function setBigScreenOrigin(origin: BigScreenOrigin) {
  bigScreenOrigin.value = origin
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(origin))
  } catch {
    /* 隐私模式等场景存储不可用，忽略 */
  }
}

export function clearBigScreenOrigin() {
  if (!bigScreenOrigin.value) return
  bigScreenOrigin.value = null
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    /* 忽略 */
  }
}
