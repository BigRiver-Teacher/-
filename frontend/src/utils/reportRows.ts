export type ReportRow = { id: number | string }

export function selectedIds(rows: ReportRow[], selected: (number | string)[] = []) {
  const allowed = new Set(rows.map((row) => String(row.id)))
  if (!selected.length) return [...allowed]
  const ids = [...new Set(selected.map(String))].filter((id) => allowed.has(id))
  if (ids.length !== new Set(selected.map(String)).size)
    throw new Error('选中记录已不在筛选范围内，请重新选择')
  return ids
}

// 保留首个请求的分页契约，后续按服务端总数逐页获取，不因服务端限制单页大小而截断。
export async function collectPages<T extends ReportRow>(
  fetchPage: (params: any) => Promise<{ data: { data: { list: T[]; total: number } } }>,
  params: Record<string, any>,
) {
  const result: T[] = []
  const seen = new Set<string>()
  for (let page = 1; ; page++) {
    const { data } = await fetchPage({ ...params, page })
    const previous = result.length
    for (const item of data.data?.list || []) {
      if (item.id != null && seen.has(String(item.id))) continue
      seen.add(String(item.id))
      result.push(item)
    }
    if (!data.data?.total || result.length >= data.data.total) return result
    if (result.length === previous) throw new Error('分页数据有变化，请刷新重试')
  }
}
