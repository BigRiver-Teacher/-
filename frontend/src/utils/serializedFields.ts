/** 将 JSON 字符串或已有数组统一成数组，非法内容回退为空数组。 */
export function parseJsonArray(value: unknown): any[] {
  if (Array.isArray(value)) return value
  if (typeof value === 'string' && value) {
    try {
      const parsed: unknown = JSON.parse(value)
      return Array.isArray(parsed) ? parsed : []
    } catch {
      return []
    }
  }
  return []
}

/** 将 ISO 日期时间分隔符转换成页面表格使用的空格格式。 */
export function formatDateTime(value: unknown): string {
  return value ? String(value).replace('T', ' ') : ''
}
