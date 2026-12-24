import { expect, test, type BrowserContext } from '@playwright/test'

test('陪护手机开启及撤回位置共享，老人和家属看到同一告警的进度', async ({ browser }) => {
  test.skip(!process.env.ZX_DISPATCH_ALERT || process.env.CARE_RESIDENT_E2E !== '1', '仅适用于隔离数据')
  const base = process.env.FRONTEND_URL!
  const id = process.env.ZX_DISPATCH_ALERT!
  const alarm = '/care/alerts?id=' + id
  const contexts: BrowserContext[] = []
  async function open(phone: string, path: string, gps = false) {
    const context = await browser.newContext({
      viewport: { width: 390, height: 844 },
      isMobile: true,
      hasTouch: true,
      ...(gps ? { permissions: ['geolocation'], geolocation: { longitude: 115.12345, latitude: 28.12345, accuracy: 20 } } : {}),
    })
    contexts.push(context)
    const response = await context.request.post(base + '/api/auth/login', { data: { phone, password: '123456' } })
    const { data } = await response.json()
    await context.addInitScript(({ token, role }) => {
      localStorage.setItem('token', token)
      localStorage.setItem('role', role)
      window.open = (url) => {
        document.documentElement.dataset.testMapLink = String(url)
        return null
      }
    }, { token: data.token, role: data.userInfo.role })
    const page = await context.newPage()
    await page.goto(base + path)
    return page
  }
  try {
    const phone = await open('13999910003', alarm)
    await expect(phone.getByRole('button', { name: '开启位置共享' })).toBeDisabled()
    await phone.getByRole('button', { name: '在高德搜索地址' }).click()
    const fallback = new URL((await phone.locator('html').getAttribute('data-test-map-link'))!)
    expect(fallback.origin + fallback.pathname).toBe('https://uri.amap.com/search')
    expect(fallback.searchParams.get('keyword')).toContain('测试社区')
    await phone.evaluate(() => {
      Object.defineProperty(navigator.geolocation, 'watchPosition', {
        value: (_success: PositionCallback, failed: PositionErrorCallback) => {
          setTimeout(() => failed({ code: 1, PERMISSION_DENIED: 1 } as GeolocationPositionError), 0)
          return 1
        },
      })
    })
    await phone.getByRole('checkbox', { name: /同意在当前页面/ }).check()
    await phone.getByRole('button', { name: '开启位置共享' }).click()
    await expect(phone.getByText('定位权限被拒绝，仍可正常处置告警')).toBeVisible()
    await expect(phone.getByRole('button', { name: '确认到场' })).toBeEnabled()

    const supervisor = await open('13999910006', alarm)
    await supervisor.getByRole('button', { name: '登记高德落点' }).click()
    await supervisor.getByRole('spinbutton', { name: '经度' }).fill('115.1234')
    await supervisor.getByRole('spinbutton', { name: '纬度' }).fill('28.1234')
    await supervisor.getByRole('button', { name: '保存', exact: true }).click()
    await expect(supervisor.getByRole('button', { name: '修改高德落点' })).toBeVisible()
    const caregiver = await open('13999910003', alarm, true)
    await caregiver.getByRole('button', { name: '高德步行导航' }).click()
    const navigation = new URL((await caregiver.locator('html').getAttribute('data-test-map-link'))!)
    expect(navigation.origin + navigation.pathname).toBe('https://uri.amap.com/navigation')
    expect(navigation.searchParams.get('to')).toBe('115.1234,28.1234,服务地址')
    expect(navigation.searchParams.get('mode')).toBe('walk')
    const resident = await open('13999910009', '/resident')
    const family = await open('13999910004', alarm)
    await caregiver.getByRole('checkbox', { name: /同意在当前页面/ }).check()
    await caregiver.getByRole('button', { name: '开启位置共享' }).click()
    for (const page of [resident, family, supervisor]) {
      await expect(page.getByText(/经度 115.12345，纬度 28.12345/)).toBeVisible({ timeout: 15000 })
      await expect(page.getByText(/到达时间由陪护填写/)).toBeVisible()
    }
    await caregiver.evaluate(() => {
      Object.defineProperty(document, 'hidden', { configurable: true, get: () => true })
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await expect(family.getByText(/陪护尚未共享位置或已关闭/)).toBeVisible({ timeout: 12000 })
    await expect(resident.getByText(/经度 115.12345/)).toHaveCount(0, { timeout: 12000 })
    await caregiver.getByRole('button', { name: '确认到场' }).click()
    await expect(resident.getByText('陪护已到达', { exact: true })).toBeVisible({ timeout: 12000 })
    await expect(family.getByText('E2E 陪护 已确认到场', { exact: true })).toBeVisible({ timeout: 12000 })
  } finally {
    await Promise.all(contexts.map(context => context.close()))
  }
})
