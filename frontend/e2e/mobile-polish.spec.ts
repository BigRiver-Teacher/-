import { expect, test, type Page } from '@playwright/test'

const base = process.env.FRONTEND_URL!
test.skip(process.env.CARE_ISOLATED !== '1', 'Only run with an isolated database')

async function signIn(page: Page, phone: string, route: string) {
  const res = await page.request.post(base + '/api/auth/login', { data: { phone, password: '123456' } })
  const { data } = await res.json()
  expect(data?.token).toBeTruthy()
  await page.addInitScript(({ token, role }) => {
    localStorage.setItem('token', token)
    localStorage.setItem('role', role)
  }, { token: data.token, role: data.userInfo.role })
  await page.goto(base + route)
}
async function noHorizontalScroll(page: Page, selector: string) {
  const element = page.locator(selector)
  await expect(element).toBeVisible()
  await expect.poll(() => element.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true)
}

test('陪护端680及360卡片和移动导航，桌面仍原样', async ({ page }, info) => {
  await page.setViewportSize({ width: 680, height: 760 })
  await signIn(page, '13999910003', '/caregiver/workbench')
  await expect(page.getByRole('heading', { name: '陪护工作台' })).toBeVisible()
  const hero = page.locator('.welcome-card')
  await expect(hero).toHaveCSS('border-radius', '18px')
  expect(await hero.evaluate(el => getComputedStyle(el).backgroundImage)).toContain('linear-gradient')
  await expect(page.locator('.stats-row')).toHaveCSS('border-radius', '17px')
  await expect(page.locator('.stat-card').first()).toHaveCSS('border-radius', '12px')
  await expect(page.locator('.shift-card')).toHaveCSS('border-radius', '17px')
  const navigation = page.getByRole('navigation', { name: '底部主导航' })
  await expect(navigation).toBeVisible()
  await noHorizontalScroll(page, '.caregiver-workbench')
  await page.screenshot({ path: info.outputPath('caregiver-680.png'), animations: 'disabled' })
  await page.setViewportSize({ width: 360, height: 800 })
  await expect(navigation).toBeVisible()
  await noHorizontalScroll(page, '.caregiver-workbench')
  await page.screenshot({ path: info.outputPath('caregiver-360.png'), animations: 'disabled' })
  await page.getByRole('button', { name: /上门打卡与拍照/ }).click()
  await expect(page.getByRole('tab', { name: '服务列表' })).toBeVisible()
  await expect(page.locator('.care-page')).toHaveCSS('background-color', 'rgb(239, 246, 251)')
  await page.screenshot({ path: info.outputPath('caregiver-visits-360.png'), animations: 'disabled' })
  await page.setViewportSize({ width: 1280, height: 900 })
  await page.goto(base + '/caregiver/workbench')
  await expect(hero).toHaveCSS('background-image', 'none')
  await expect(page.locator('.stat-card').first()).toHaveCSS('border-radius', '8px')
  await expect(navigation).toBeHidden()
})

test('家属端390保留真实照护入口和健康数据标识', async ({ page }, info) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await signIn(page, '13999910004', '/elder/home')
  await expect(page.getByRole('heading', { name: '家人概况' })).toBeVisible()
  await expect(page.getByRole('heading', { name: '最新求助进度' })).toBeVisible()
  await expect(page.locator('.family-home-heading')).toHaveCSS('border-radius', '18px')
  await expect(page.locator('.family-overview').first()).toHaveCSS('border-radius', '17px')
  await expect(page.locator('.metric-card').first()).toHaveCSS('border-radius', '13px')
  await expect(page.getByText('模拟数据', { exact: true })).toBeVisible()
  await noHorizontalScroll(page, '.elder-home')
  await page.screenshot({ path: info.outputPath('family-390.png'), animations: 'disabled' })
  await page.getByRole('link', { name: '服务照片与记录' }).click()
  await expect(page.getByRole('tab', { name: '历史服务' })).toHaveAttribute('aria-selected', 'true')
})

test('老人端390维持高对比求助与语音操作', async ({ page }, info) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const admin = await page.request.post(base + '/api/auth/login', { data: { phone: '13999910001', password: '123456' } })
  const { data } = await admin.json()
  const create = await page.request.post(base + '/api/user', {
    headers: { Authorization: 'Bearer ' + data.token },
    data: { account: '13999910009', name: '虚构测试老人', role: 'resident', password: '123456', status: 'active', residentElderId: 920001 },
  })
  expect((await create.json()).code).toBe(200)
  await signIn(page, '13999910009', '/resident')
  const help = page.getByRole('button', { name: '紧急求助', exact: true })
  await expect(help).toBeVisible()
  await expect(help).toHaveCSS('background-color', 'rgb(167, 29, 43)')
  expect((await help.boundingBox())!.height).toBeGreaterThanOrEqual(88)
  await expect(page.locator('.resident-card').first()).toHaveCSS('border-radius', '18px')
  await noHorizontalScroll(page, '.resident-portal')
  await page.screenshot({ path: info.outputPath('resident-390.png'), animations: 'disabled' })
  await page.getByRole('button', { name: '小夕', exact: true }).click()
  const voice = page.getByRole('region', { name: '小夕本地语音' })
  await expect(voice).toBeVisible()
  await expect(voice).toHaveCSS('border-radius', '18px')
  for (const name of ['开启前台守护', '按键说话'])
    expect((await voice.getByRole('button', { name }).boundingBox())!.height).toBeGreaterThanOrEqual(48)
  await page.screenshot({ path: info.outputPath('resident-voice-390.png'), animations: 'disabled' })
  await help.click()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByText(/平台已收到求助/)).toHaveCount(0)
})
