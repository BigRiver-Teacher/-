import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { RegionCache, type GeoCollection, type Regions } from '@/assets/geo'
import { createAddressIndex, groupByRegion, regionPath, validPosition } from './regionIndex'
import { buildTitleShares, type MapElder } from './mapStatistics'

const regions: Regions = JSON.parse(readFileSync('public/geo/manifest.json', 'utf8')).regions
const resolve = createAddressIndex(regions)
const code = (address: string) => resolve(address).path.at(-1)?.adcode

describe('全国行政区索引', () => {
  it('所有行政区完整名称路径均可解析，省直辖区县跳过市级', () => {
    expect(regions['100000'].children).toHaveLength(34)
    expect(regions['360000'].children.flatMap((c) => regions[c].children)).toHaveLength(100)
    expect(regions['360100'].children).toHaveLength(9)
    expect(regions['429004'].level).toBe('district')
    expect(regions['110105'].parent).toBe('110000')
    for (const node of Object.values(regions)) {
      const name = regionPath(regions, node.adcode)
        .map((n) => n.name)
        .join('')
      expect(code(name + '测试社区1栋'), name).toBe(node.adcode)
    }
  })
  it.each([
    ['江西省 南昌市 进贤县某小区', '360124'],
    ['进贤县甲小区', '360124'],
    ['江西南昌进贤县', '360124'],
    ['南昌县', '360121'],
    ['南昌市西湖区', '360103'],
    ['浙江省西湖区', '330106'],
    ['西湖区', '100000'],
    ['朝阳区', '100000'],
    ['北京朝阳区', '110105'],
    ['北京市市辖区朝阳区', '110105'],
    ['长春市朝阳区', '220104'],
    ['南山区', '100000'],
    ['深圳市南山区', '440305'],
    ['广东省深圳市南山区科技园', '440305'],
    ['广东省南昌市进贤县', '100000'],
    ['江苏省鼓楼区', '320000'],
    ['江西省南昌市高新区', '360100'],
    ['江西省南昌市甲小区东湖区路', '360100'],
    ['东莞市松山湖', '441900'],
    ['', '100000'],
    ['上海市浦东新区', '310115'],
    ['香港特别行政区南区', '810004'],
  ])('%s → %s', (address, expected) => expect(code(address)).toBe(expected))
  it('不确定的归属保留在可确认的上级，明确归属但无详细地址仍参与统计', () => {
    const list = [
      '江西省南昌市东湖区',
      '南昌市高新区',
      '广东省深圳市南山区甲小区',
      '朝阳区',
      '',
    ].map((address, id) => ({ address, id }) as MapElder)
    const { groups, details } = groupByRegion(list, resolve)
    expect(groups.get('100000')).toEqual({ elders: list, pending: 2 })
    expect(groups.get('360100')).toEqual({ elders: list.slice(0, 2), pending: 1 })
    expect(groups.get('360102')).toEqual({ elders: [list[0]], pending: 0 })
    expect(details.get(0)).toBe('')
    expect(groups.has('110105')).toBe(false)
    expect(
      buildTitleShares(
        [
          { id: 1, name: '甲' },
          { id: 1, name: '甲', title: 'PROFESSOR' },
          { id: 2, name: '乙' },
        ],
        'expertTitle',
        {},
      ).map((s) => s.name),
    ).toEqual(['教授', '未填写'])
  })
  it('南昌九区县多边形按代码和真实几何校验', () => {
    const data: GeoCollection = JSON.parse(
      readFileSync('public/geo/boundaries/360100.json', 'utf8'),
    )
    for (const feature of data.features) {
      const node = regions[String(feature.properties.adcode)]
      const region = { node, feature, prefix: node.name }
      expect(validPosition(region, node.adcode, node.center), node.name).toBe(true)
      expect(validPosition(region, '999999', node.center)).toBe(false)
      expect(validPosition(region, node.adcode, [node.bounds[0], node.bounds[1]])).toBe(false)
    }
  })
  it('LRU 只保留最近使用的四个区域', () => {
    const lru = new RegionCache<number>()
    for (let i = 0; i < 4; i++) lru.set(String(i), i)
    lru.get('0')
    lru.set('4', 4)
    expect(lru.get('1')).toBeUndefined()
    expect(lru.get('0')).toBe(0)
  })
})
