import { test, expect, type Page } from '@playwright/test'

const frontend = process.env.FRONTEND_URL || 'http://localhost:5173'
const password = process.env.CARE_E2E_PASSWORD
const stored = (page: Page) => page.evaluate(() => sessionStorage.getItem('zhaoxi:tabs:v1'))
test.skip(!password, '需使用独立照护测试库并配置 CARE_E2E_PASSWORD')

async function login(page: Page, account: number) {
  await page.goto(frontend + '/login')
  await page.locator('#login-phone').fill('1399991000' + account)
  await page.locator('#login-pwd').fill(password!)
  await page.locator('.cta-btn').first().click()
  await expect(page.locator('.tabs-container .tab-item')).toHaveCount(1)
}
async function logout(page: Page) {
  await page.locator('.user-info').click()
  await page.getByText('退出登录', { exact: true }).last().click()
  await expect(page.locator('#login-phone')).toBeVisible()
  expect(await stored(page)).toBeNull()
}
async function openTab(page: Page, label: string) {
  const item = page.locator('.sidebar .el-menu-item').filter({ hasText: label }).first()
  await expect(item).toBeAttached()
  const group = page.locator('.sidebar .el-sub-menu:not(.is-opened)').filter({
    has: page.locator('.el-menu-item').filter({ hasText: label }),
  })
  if (await group.count()) await group.locator('.el-sub-menu__title').click()
  await item.click()
  await expect(page.locator('.tabs-container .active')).toHaveText(label)
}

test('首次打开懒加载页面不刷新，F5 保持顺序，关闭操作同步到缓存', async ({ page }) => {
  await login(page, 1)
  const start = await page.evaluate(() => performance.timeOrigin)
  for (const label of ['主责护工', '陪护服务管理', '老人风险管理', '工作中心'])
    await openTab(page, label)
  const names = page.locator('.tabs-container .tab-name')
  const expected = await names.allTextContents()
  expect(expected).toHaveLength(5)
  await names.nth(1).click()
  await expect(page.locator('.tabs-container .active')).toHaveText('主责护工')
  await expect(page.locator('.sidebar .el-sub-menu.is-opened .el-sub-menu__title')).toHaveText('陪护服务')
  expect(await page.evaluate(() => performance.timeOrigin)).toBe(start)
  await page.reload()
  await expect(names).toHaveText(expected)
  await expect(page.locator('.sidebar .el-menu-item.is-active')).toBeVisible()
  await expect(page.locator('.tabs-container .active')).toHaveText('主责护工')
  await page.locator('.tabs-container .active .tab-close').click()
  await expect(page.locator('.tabs-container .active')).toHaveText('陪护服务管理')
  await page.locator('.tabs-actions button').click()
  await page.getByText('关闭其他', { exact: true }).click()
  await page.reload()
  await expect(names).toHaveText(['陪护服务管理'])
  await page.locator('.tabs-actions button').click()
  await page.getByText('关闭所有', { exact: true }).click()
  await expect(names).toHaveText(['管理主页'])
})

test('登出清理，同角色的另一位家属只能看到自己的首页', async ({ page }) => {
  await login(page, 4)
  await openTab(page, '求助进度')
  expect(await stored(page)).toContain('/care/alerts')
  await logout(page)
  await login(page, 7)
  await expect(page.locator('.tabs-container .tab-name')).toHaveText(['首页健康概览'])
  expect(await stored(page)).not.toContain('/care/alerts')
})

test('其他浏览器标签页退出时一并清理', async ({ page, context }) => {
  await login(page, 2)
  await openTab(page, '工作中心')
  const other = await context.newPage()
  await other.goto(frontend + '/expert/workbench')
  await logout(other)
  await expect(page.locator('#login-phone')).toBeVisible()
  expect(await stored(page)).toBeNull()
})

for (const status of [200, 401]) {
  test('登录失效后清除标签 HTTP ' + status, async ({ page }) => {
    await login(page, 3)
    await openTab(page, '工作中心')
    await page.route('**/api/work-center/items*', (route) =>
      route.fulfill({ status, json: { code: 401, message: '登录已过期' } }),
    )
    await page.locator('.care-page .header-actions .el-button').click()
    await expect(page.locator('#login-phone')).toBeVisible()
    expect(await stored(page)).toBeNull()
  })
}
