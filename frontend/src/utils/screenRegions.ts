/**
 * 三维地图各区域的统计口径（沿用参考工程）：标签布局按 approved 排序，
 * 具体数字由右侧统计面板展示。
 */
export interface RegionStat {
  adcode: string
  name: string
  approved: number
  pending: number
  warnings: number
  pendingCreate: number
  pendingDispose: number
}
