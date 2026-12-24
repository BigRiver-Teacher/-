import type { Coordinate, GeoFeature, RegionNode, Regions } from '@/assets/geo'
import type { MapElder } from './mapStatistics'

export const COUNTRY = '100000'

export function regionPath(regions: Regions, code: string) {
  const path: RegionNode[] = []
  for (let node = regions[code]; node; node = node.parent && regions[node.parent]) {
    if (path.includes(node)) throw new Error('行政区索引存在循环')
    path.unshift(node)
  }
  if (path[0]?.adcode !== COUNTRY) throw new Error('未知行政区')
  return path
}

export function polygons(feature: GeoFeature) {
  const g = feature.geometry
  return g.type === 'Polygon' ? [g.coordinates] : g.coordinates
}

function inRing([x, y]: Coordinate, ring: Coordinate[]) {
  let inside = false
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [ax, ay] = ring[j]
    const [bx, by] = ring[i]
    if (ay > y !== by > y && x < ax + ((y - ay) * (bx - ax)) / (by - ay)) inside = !inside
  }
  return inside
}

export interface LocalRegion {
  node: RegionNode
  feature: GeoFeature
  prefix: string
}

export function containsPosition(region: LocalRegion, point: Coordinate) {
  const { node, feature } = region
  const [west, south, east, north] = node.bounds
  const [x, y] = point
  if (!point.every(Number.isFinite) || x < west || x > east || y < south || y > north) return false
  return polygons(feature).some(
    ([outer, ...holes]) => inRing(point, outer) && !holes.some((h) => inRing(point, h)),
  )
}

export function validPosition(region: LocalRegion, adcode: unknown, point: Coordinate) {
  const { node } = region
  const length = node.level === 'district' ? 6 : node.level === 'city' ? 4 : 2
  if (!/^\d{6}$/.test(String(adcode)) || !String(adcode).startsWith(node.adcode.slice(0, length)))
    return false
  return containsPosition(region, point)
}

function sharedParent(paths: RegionNode[][]) {
  return paths[0].filter((node, i) => paths.every((path) => path[i] === node))
}

/** Consume administrative prefixes in order. A street or community name is never searched for a district substring. */
export function createAddressIndex(regions: Regions) {
  const paths = new Map<string, RegionNode[][]>()
  const aliases = new Map<string, RegionNode[]>()
  let maxLength = 0
  for (const node of Object.values(regions)) {
    if (node.level === 'country') continue
    const path = regionPath(regions, node.adcode)
    const matches = paths.get(node.name) ?? []
    matches.push(path)
    paths.set(node.name, matches)
    maxLength = Math.max(maxLength, node.name.length)
    if (node.level === 'province' || node.level === 'city') {
      const alias = node.name.replace(
        /(特别行政区|维吾尔自治区|壮族自治区|回族自治区|自治区|省|市)$/,
        '',
      )
      if (alias !== node.name && alias.length >= 2) aliases.set(alias, path)
    }
  }
  function match(text: string, depth = 0): { candidates: RegionNode[][]; len: number } | undefined {
    for (let len = Math.min(maxLength, text.length); len >= 2; len--) {
      const name = text.slice(0, len)
      const full = paths.get(name)
      if (full) return { candidates: full, len }
      const alias = aliases.get(name)
      // Only accept short forms like 北京朝阳区 when followed by another region.
      if (alias && depth < 2 && match(text.slice(len), depth + 1))
        return { candidates: [alias], len }
    }
  }
  return (address: string) => {
    let tail = (address || '').replace(/[\s,，、/·]+/g, '').replace(/^(中华人民共和国|中国)/, '')
    let path = [regions[COUNTRY]]
    while (tail) {
      const next = match(tail)
      if (!next) break
      const compatible = next.candidates.filter((candidate) =>
        candidate.includes(path[path.length - 1]),
      )
      if (!compatible.length) {
        path = sharedParent([path, ...next.candidates])
        break
      }
      path = sharedParent(compatible)
      tail = tail.slice(next.len).replace(/^-?(市辖区|市本级)?-?/, '')
      if (compatible.length > 1) break
    }
    return { path, detail: tail }
  }
}

export interface RegionalData {
  elders: MapElder[]
  pending: number
}

export function groupByRegion(elders: MapElder[], resolve: ReturnType<typeof createAddressIndex>) {
  const groups = new Map<string, RegionalData>()
  const details = new Map<number, string>()
  const prefixes = new Map<number, string>()
  for (const elder of elders) {
    const { path, detail } = resolve(elder.address)
    details.set(elder.id, detail)
    prefixes.set(
      elder.id,
      path
        .slice(1)
        .map((n) => n.name)
        .join(''),
    )
    for (const node of path) {
      const group = groups.get(node.adcode) ?? { elders: [], pending: 0 }
      group.elders.push(elder)
      if (node === path[path.length - 1] && node.hasChildren) group.pending++
      groups.set(node.adcode, group)
    }
  }
  return { groups, details, prefixes }
}
