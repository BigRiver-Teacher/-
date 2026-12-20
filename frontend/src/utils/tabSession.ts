import type { UserInfoVO } from '@/api/auth'

// 一个浏览器标签页只保留最近一次登录的页面路径。账号和角色都匹配时才恢复。
const key = 'zhaoxi:tabs:v1'
type Owner = Pick<UserInfoVO, 'id' | 'role'>

export function clearTabs() {
  try {
    sessionStorage.removeItem(key)
  } catch {
    // 浏览器禁止存储时，仍允许登录、导航和退出。
  }
}

export function restorePaths(owner: Owner, allowed: ReadonlySet<string>): string[] {
  try {
    const raw = sessionStorage.getItem(key)
    if (!raw) return []
    const stored = JSON.parse(raw)
    if (
      owner.id &&
      owner.role &&
      stored?.id === owner.id &&
      stored.role === owner.role &&
      Array.isArray(stored.paths)
    ) {
      return [
        ...new Set<string>(
          stored.paths.filter((p: unknown) => typeof p === 'string' && allowed.has(p)),
        ),
      ]
    }
  } catch {
    // 丢弃损坏或不可读的记录。
  }
  clearTabs()
  return []
}

export function savePaths(owner: Owner, paths: string[]) {
  if (!owner.id || !owner.role || !paths.length) return clearTabs()
  try {
    sessionStorage.setItem(key, JSON.stringify({ id: owner.id, role: owner.role, paths }))
  } catch {
    clearTabs()
  }
}
