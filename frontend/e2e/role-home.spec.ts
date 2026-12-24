import { expect, test, type Page } from '@playwright/test'
import path from 'node:path'

const base = process.env.FRONTEND_URL!
const output = process.env.CARE_PHASE4_SCREENSHOTS
test.skip(!output || process.env.CARE_ISOLATED !== '1', '需要隔离数据和截图目录')

async function signIn(page: Page, phone: string, url: string) {
  const login = await page.request.post(base + '/api/auth/login', { data: { phone, password: '123456' } })
  const { data } = await login.json()
  expect(data?.token).toBeTruthy()
  await page.addInitScript(({ token, role }) => {
    localStorage.setItem('token', token)
    localStorage.setItem('role', role)
  }, { token: data.token, role: data.userInfo.role })
  await page.goto(base + url)
  return data
}

async function fits(page: Page) {
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true)
}
async function screenshot(page: Page, name: string) {
  // Allow real alert notifications to clear before capturing the underlying navigation.
  await expect(page.locator('.el-notification')).toHaveCount(0, { timeout: 10000 })
  await page.screenshot({ path: path.join(output!, name), animations: 'disabled' })
}

test('管理员统一工作台、呼叫预警快捷入口与旧链接', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 })
  await signIn(page, '13999910001', '/home/management')
  await expect(page.getByRole('heading', { name: '管理工作台' })).toBeVisible()
  await expect(page.getByText('今日事务与待办', { exact: true })).toBeVisible()
  await expect(page.locator('#main-menu').getByRole('menuitem', { name: '工作台', exact: true })).toBeVisible()
  await expect(page.locator('#main-menu').getByText('工作中心', { exact: true })).toHaveCount(0)
  await expect(page.locator('#main-menu').getByText('告警与处置', { exact: true })).toBeVisible()
  await fits(page)
  await screenshot(page, 'admin-1280.png')
  await page.getByRole('link', { name: '呼叫预警' }).click()
  await expect(page).toHaveURL(/\/home\/alert\/list\?type=SOS$/)
  await page.goto(base + '/care/work')
  await expect(page.getByText('我的工作中心', { exact: true })).toBeVisible()
})

test('老人适老首页、语音操作区与实际求助回执', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 800 })
  const admin = await page.request.post(base + '/api/auth/login', { data: { phone: '13999910001', password: '123456' } })
  const { data } = await admin.json()
  const create = await page.request.post(base + '/api/user', {
    headers: { Authorization: 'Bearer ' + data.token },
    data: { account: '13999910009', name: '虚构演示老人', role: 'resident', password: '123456', status: 'active', residentElderId: 920001 },
  })
  expect((await create.json()).code).toBe(200)
  await signIn(page, '13999910009', '/resident')
  const help = page.getByRole('button', { name: '紧急求助', exact: true })
  await expect(help).toBeVisible()
  expect((await help.boundingBox())!.height).toBeGreaterThanOrEqual(80)
  await fits(page)
  await screenshot(page, 'resident-360.png')
  await page.getByRole('button', { name: '小夕', exact: true }).click()
  const voice = page.getByRole('region', { name: '小夕本地语音' })
  for (const name of ['开启前台守护', '按键说话'])
    expect((await voice.getByRole('button', { name }).boundingBox())!.height).toBeGreaterThanOrEqual(48)
  await page.setViewportSize({ width: 390, height: 844 })
  await fits(page)
  await screenshot(page, 'resident-voice-390.png')
  await help.click()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByText(/平台已收到求助/)).toHaveCount(0)
  await help.click()
  await page.getByRole('button', { name: '立即发送求助' }).click()
  await expect(page.getByText(/平台已收到求助，编号 \d+/)).toBeVisible()
  await page.goto(base + '/home/management')
  await expect(page).toHaveURL(base + '/resident')
})

test('家属首页把进度、照护记录和模拟健康数据排在正确位置', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await signIn(page, '13999910004', '/elder/home')
  await expect(page.getByRole('heading', { name: '家人概况' })).toBeVisible()
  await expect(page.getByRole('heading', { name: '最新求助进度' })).toBeVisible()
  await expect(page.getByRole('link', { name: '查看求助详情' })).toBeVisible({ timeout: 12000 })
  await expect(page.getByText('模拟数据', { exact: true })).toBeVisible()
  await fits(page)
  await screenshot(page, 'family-390.png')
  await page.getByRole('link', { name: '服务照片与记录' }).click()
  await expect(page.getByRole('tab', { name: '历史服务' })).toHaveAttribute('aria-selected', 'true')
  await page.goto(base + '/home/management')
  await expect(page).toHaveURL(base + '/elder/home')
})

test('陪护手机工作台直达任务、告警与拍照服务', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 800 })
  await signIn(page, '13999910003', '/caregiver/workbench')
  await expect(page.getByRole('heading', { name: '陪护工作台' })).toBeVisible()
  await expect(page.getByRole('navigation', { name: '底部主导航' })).toBeVisible()
  const workbench = page.locator('.caregiver-workbench')
  await expect(workbench.getByRole('button', { name: /今日任务/ })).toBeVisible()
  await expect(workbench.getByRole('button', { name: /待处置/ })).toBeVisible()
  await fits(page)
  await screenshot(page, 'caregiver-360.png')
  await page.getByRole('button', { name: /上门打卡与拍照/ }).click()
  await expect(page).toHaveURL(/\/care\/visits$/)
})
