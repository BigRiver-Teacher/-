/** Run against the Vite preview and the isolated elderly_care_e2e backend. */
import { chromium, expect } from '@playwright/test'
import { readFileSync, mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

const origin = process.env.E2E_FRONTEND_ORIGIN || 'http://127.0.0.1:4174'
const backend = process.env.E2E_BACKEND_ORIGIN || 'http://127.0.0.1:8081'
const folder = resolve('.build-check/geo/screens')
mkdirSync(folder, { recursive: true })
const { regions } = JSON.parse(readFileSync('public/geo/manifest.json', 'utf8'))
const login = await fetch(backend + '/api/auth/login', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ phone: '13999910001', password: process.env.E2E_PASSWORD || '123456' }),
})
const {
  data: { token },
} = await login.json()
const browser = await chromium.launch({
  channel: process.env.E2E_BROWSER || 'msedge',
  args: ['--enable-unsafe-swiftshader'],
})
const page = await browser.newPage({ viewport: { width: 1600, height: 940 } })
const requests = []
const errors = []
page.on('pageerror', (e) => errors.push(e.message))
page.on('request', (r) => {
  const path = new URL(r.url()).pathname
  if (path.includes('/geo/') || path.includes('ScreenMap-')) requests.push(path)
})
await page.addInitScript((t) => localStorage.setItem('token', t), token)
const crumb = page.locator('.map-crumb__item').last()
const stats = page.locator('.map-stat__item b')
const ready = page.locator('#elderMap.is-ready')
const dotsFor = (code) => page.locator(`.map-elder-dot[data-region="${code}"]`)
const capture = (name) => page.screenshot({ path: resolve(folder, name + '.jpg'), quality: 87 })
async function choose(code) {
  await page.locator('.map-choices').selectOption(code)
  await expect(crumb).toHaveText(regions[code].name)
}
async function scene(code) {
  await choose(code)
  await expect(page.locator('.map-labels.is-ready .map-label').first()).toBeVisible({
    timeout: 15000,
  })
  await expect(page.locator('.map-tip').filter({ hasText: '高程加载失败' })).toHaveCount(0)
  expect(requests).toContain('/geo/terrain/' + code + '.png')
  console.log('3D', code, regions[code].name)
}
async function jump(name) {
  await page.locator('.map-crumb__item').filter({ hasText: name }).click()
  await expect(crumb).toHaveText(name)
}
async function district(code) {
  await choose(code)
  await expect(ready).toBeVisible({ timeout: 20000 })
  const result = await page.evaluate(() => {
    const map = window.__testMap
    const b = map.getBounds(),
      sw = b.getSouthWest(),
      ne = b.getNorthEast()
    const c = map.getCenter()
    return {
      bounds: [sw.lng, sw.lat, ne.lng, ne.lat],
      center: [c.lng, c.lat],
      zoom: map.getZoom(),
      outlines: map.getAllOverlays('polygon').length,
    }
  })
  const [w, s, e, n] = regions[code].bounds
  console.log('AMap', code, regions[code].name, result.center, result.zoom, result.outlines)
  expect(result.outlines).toBeGreaterThan(0)
  const [left, bottom, right, top] = result.bounds
  expect(left).toBeLessThanOrEqual(w)
  expect(right).toBeGreaterThanOrEqual(e)
  expect(bottom).toBeLessThanOrEqual(s)
  expect(top).toBeGreaterThanOrEqual(n)
  expect(result.center[0]).toBeCloseTo((w + e) / 2, 1)
  expect(result.center[1]).toBeCloseTo((s + n) / 2, 1)
  if (code !== '360102') {
    await expect(dotsFor(code)).toHaveCount(0)
  }
}
try {
  await page.goto(origin + '/home/management')
  await page.waitForSelector('aside, .el-container, .layout')
  expect(requests).toEqual([])
  await page.goto(origin + '/echart/map')
  await page.waitForSelector('.map-labels.is-ready .map-label')
  expect(requests.filter((p) => p.startsWith('/geo/')).sort()).toEqual([
    '/geo/boundaries/100000.json',
    '/geo/manifest.json',
    '/geo/terrain/100000.json',
    '/geo/terrain/100000.png',
  ])
  await expect(page.locator('.south-sea canvas')).toBeVisible()
  await expect(page.locator('.map-choices option')).toHaveCount(35)
  await capture('country')
  await scene('360000')
  await scene('360100')
  await capture('nanchang')
  await choose('360102')
  await expect(ready).toBeVisible({ timeout: 20000 })
  await expect(dotsFor('360102').first()).toBeVisible({ timeout: 15000 })
  await page.evaluate(() => {
    const proto = window.AMap.Map.prototype
    const add = proto.add
    proto.add = function (...args) {
      window.__testMap = this
      return add.apply(this, args)
    }
  })
  await jump('南昌市')
  for (const code of [...regions['360100'].children].reverse()) {
    await district(code)
    if (code === '360124') {
      await page.waitForTimeout(1200)
      await capture('jinxian')
    }
    if (code !== '360102') await jump('南昌市')
  }
  await page.evaluate(() => {
    window.__testMap.setZoomAndCenter(14, [116.39, 28.24], true)
  })
  await expect(stats).toHaveText(['0', '0', '0'])
  await page.evaluate(() => {
    window.__testMap.setZoomAndCenter(13, [115.91, 28.69], true)
  })
  await page.getByRole('button', { name: '标准', exact: true }).click()
  await page.waitForTimeout(850)
  await dotsFor('360102').first().click({ timeout: 4500 })
  await expect(page.locator('.map-iw__link')).toBeVisible()
  await expect(stats.first()).not.toHaveText('0')
  await page.locator('.map-iw__link').click()
  await page.waitForURL('**/home/elder/base**')
  const saved = await page.evaluate(() =>
    JSON.parse(sessionStorage.getItem('map-preview-view-state')),
  )
  expect(saved.adcode).toBe('360102')
  expect(saved.view.zoom).toBe(13)
  await page.locator('[aria-label="返回大屏"]').evaluate((el) => el.click())
  await expect(ready).toBeVisible({ timeout: 15000 })
  await expect(crumb).toHaveText('东湖区')
  const restored = await page.evaluate(() => {
    const map = window.__testMap
    const { lng, lat } = map.getCenter()
    return { center: [lng, lat], zoom: map.getZoom() }
  })
  expect(restored.zoom).toBe(saved.view.zoom)
  restored.center.forEach((v, i) => expect(v).toBeCloseTo(saved.view.center[i], 5))
  await expect(page.locator('.map-switch .is-active')).toHaveText('标准')
  await jump('江西省')
  for (const [province, city, county] of [
    ['360000', '360400', '360403'],
    ['360000', '360700', '360702'],
    ['440000', '440300', '440305'],
    ['110000', null, '110105'],
    ['420000', null, '429004'],
  ]) {
    if (province !== '360000') {
      await jump('中国')
      await scene(province)
    }
    if (city) await scene(city)
    await district(county)
    if (province === '360000') await jump('江西省')
  }
  await jump('中国')
  await scene('540000')
  await scene('540100')
  await capture('lhasa')
  await jump('中国')
  await scene('440000')
  await scene('441900')
  await page.getByText('进入高德地图').click()
  await expect(ready).toBeVisible()
  await page.getByText('返回上级').click()
  await expect(crumb).toHaveText('东莞市')
  await expect(page.getByText('进入高德地图')).toBeVisible()
  await jump('中国')
  await scene('710000')
  await expect(page.getByText('进入高德地图')).toBeVisible()
  await jump('中国')
  await page.route('**/geo/boundaries/330000.json', (route) => route.fulfill({ status: 503 }), {
    times: 1,
  })
  await page.locator('.map-choices').selectOption('330000')
  await expect(page.getByRole('alert')).toContainText('区域边界加载失败')
  await expect(crumb).toHaveText('中国')
  await page.getByText('重试').click()
  await expect(crumb).toHaveText('浙江省')
  await page.route('**/geo/terrain/330100.png', (route) => route.fulfill({ status: 503 }), {
    times: 1,
  })
  await choose('330100')
  await expect(page.getByRole('alert')).toContainText('高程加载失败')
  await expect(page.locator('.map-labels.is-ready .map-label').first()).toBeVisible()
  await page.getByText('重试').click()
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(page.locator('.map-labels.is-ready .map-label').first()).toBeVisible()
  await jump('中国')
  await page.route(
    '**/geo/boundaries/510000.json',
    async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 700))
      await route.continue()
    },
    { times: 1 },
  )
  await page.locator('.map-choices').selectOption('510000')
  await scene('320000')
  await expect(crumb).toHaveText('江苏省')
  await expect(page.getByRole('alert')).toHaveCount(0)
  if (process.argv.includes('--all')) {
    await jump('中国')
    let maps = 1
    let counties = 0
    for (const province of regions['100000'].children) {
      await scene(province)
      maps++
      for (const city of regions[province].children) {
        if (regions[city].level !== 'city') continue
        await scene(city)
        maps++
        if (province === '360000') {
          for (const child of regions[city].children) {
            await district(child)
            counties++
            await jump(regions[city].name)
          }
        }
        await jump(regions[province].name)
      }
      await jump('中国')
    }
    expect(maps).toBe(Object.values(regions).filter((n) => n.level !== 'district').length)
    expect(counties).toBe(100)
    console.log('Full coverage:', maps, 'terrain scenes,', counties, 'Jiangxi districts')
    await scene('320000')
  }
  // Fixture addresses and their map coordinates are isolated to this page.
  const expert = { id: 1, name: '专家甲', title: 'PROFESSOR' }
  const caregiver = { id: 2, name: '陪护甲', title: 'CAREGIVER' }
  const mock = [
    '江西省南昌市东湖区叠山路测试社区1栋101',
    '江西省南昌市东湖区',
    '江西省南昌市西湖区乙小区',
    '西湖区丙小区',
    '朝阳区',
    '南昌市高新区',
    '广东省深圳市南山区',
    '',
  ].map((address, id) => ({
    id,
    address,
    name: '测试老人' + id,
    age: 80,
    gender: 'MALE',
    experts: [expert],
    caregivers: [caregiver],
  }))
  await page.route('**/api/map/elders', (route) =>
    route.fulfill({ json: { code: 200, data: mock } }),
  )
  await page.evaluate(({ east, west }) => {
    window.AMap.Geocoder.prototype.getLocation = function (address, callback) {
      const hit = address.includes('测试社区')
        ? { center: east, adcode: '360102' }
        : address.includes('乙小区')
          ? { center: west, adcode: '360103' }
          : null
      if (!hit) return callback('no_data', {})
      callback('complete', {
        geocodes: [{ adcode: hit.adcode, level: '小区', location: { lng: hit.center[0], lat: hit.center[1] } }],
      })
    }
  }, { east: regions['360102'].center, west: regions['360103'].center })
  await jump('中国')
  await expect(stats).toHaveText(['8', '1', '1'])
  await expect(page.locator('.map-data-hint')).toContainText('待确认 3 人')
  await scene('360000')
  await scene('360100')
  await expect(stats).toHaveText(['4', '1', '1'])
  await expect(page.locator('.map-data-hint')).toContainText('待确认 1 人')
  await choose('360102')
  await expect(ready).toBeVisible()
  await expect(page.locator('.map-data-hint')).toHaveText('东湖区有 1 位老人未定位')
  await expect(dotsFor('360102')).toHaveCount(1)
  await expect(dotsFor('360103')).toHaveCount(1)
  const focus = (center, zoom = 16) =>
    page.evaluate(({ center, zoom }) => window.__testMap.setZoomAndCenter(zoom, center, true), { center, zoom })
  await focus(regions['360102'].center)
  await expect(stats).toHaveText(['1', '1', '1'])
  await expect(page.locator('.map-ratio__name')).toContainText('测试社区')
  await focus([113.9, 22.53])
  await expect(stats).toHaveText(['0', '0', '0'])
  await focus(regions['360103'].center)
  await expect(stats).toHaveText(['1', '1', '1'])
  await expect(page.locator('.map-ratio__name')).toContainText('乙小区')
  const neighborCenter = regions['360103'].center
  const pixel = await page.evaluate((center) => {
    const map = window.__testMap
    map.setZoomAndCenter(10, center, true)
    const { x, y } = map.lngLatToContainer(center)
    const bounds = map.getContainer().getBoundingClientRect()
    return { x: bounds.left + x, y: bounds.top + y }
  }, neighborCenter)
  await page.mouse.click(pixel.x, pixel.y, { button: 'right' })
  await expect(crumb).toHaveText('西湖区')
  await expect(ready).toBeVisible()
  await jump('中国')
  await scene('110000')
  await district('110105')
  expect(errors).toEqual([])
  console.log('National map checks passed')
} catch (error) {
  await capture('failure')
  console.error(errors)
  throw error
} finally {
  await browser.close()
}
