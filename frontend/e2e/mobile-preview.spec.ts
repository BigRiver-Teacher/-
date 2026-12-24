import { expect, test } from '@playwright/test'

const base = process.env.FRONTEND_URL!
test.skip(process.env.CARE_ISOLATED !== '1', 'Only run with an isolated database')

test('桌面 /mobile 使用真实陪护登录与手机布局，不改变外层网址', async ({ page, browser }) => {
  await page.setViewportSize({ width: 1280, height: 760 })
  // Separate browser contexts preserve independent role sessions on the same API.
  const adminContext = await browser.newContext()
  try {
    const adminPage = await adminContext.newPage()
    const adminLogin = await adminPage.request.post(base + '/api/auth/login', {
      data: { phone: '13999910001', password: '123456' },
    })
    const { data: admin } = await adminLogin.json()
    expect(admin.userInfo.role).toBe('admin')
    await adminPage.addInitScript(({ token, role }) => {
      localStorage.setItem('token', token); localStorage.setItem('role', role)
    }, { token: admin.token, role: admin.userInfo.role })
    await adminPage.goto(base + '/home/management')
    await expect(adminPage.getByRole('heading', { name: '管理工作台' })).toBeVisible()

    await page.goto(base + '/mobile')
    const iframe = page.locator('iframe[title="朝夕护行移动端演示"]')
    const view = page.frameLocator('iframe[title="朝夕护行移动端演示"]')
    await expect(view.locator('#login-phone')).toBeVisible()
    const initial = await iframe.boundingBox()
    expect(initial?.width).toBe(680)
    expect(initial?.height).toBe(760)
    expect(initial?.x).toBeCloseTo((1280 - 680) / 2, 0)
    // Use the ordinary UI login with real fixture identity, not an injected caregiver token.
    await view.getByPlaceholder('请输入 11 位手机号').fill('13999910003')
    await view.getByPlaceholder('请输入登录密码').fill('123456')
    const signedIn = page.waitForResponse(r => r.url().endsWith('/api/auth/login') && r.request().method() === 'POST')
    await view.locator('.cta-btn').click()
    const { data: caregiver } = await (await signedIn).json()
    expect(caregiver.userInfo.role).toBe('caregiver')
    await expect(view.getByRole('heading', { name: '陪护工作台' })).toBeVisible()
    await expect(page).toHaveURL(base + '/mobile')
    const navigation = view.getByRole('navigation', { name: '底部主导航' })
    await expect(navigation).toBeVisible()
    const nav = await navigation.boundingBox()
    expect(nav!.y + nav!.height).toBeCloseTo(760, 0)
    await expect(view.locator('#main-menu')).toBeHidden()
    await view.getByRole('button', { name: /上门打卡与拍照/ }).click()
    await expect(view.getByRole('tab', { name: '服务列表' })).toBeVisible()
    await expect(navigation).toBeVisible()
    await expect(page).toHaveURL(base + '/mobile')
    // The existing role guard remains active inside the viewport.
    const child = page.frames().find(frame => frame.url().includes('/care/visits'))!
    await child.goto(base + '/home/management')
    await expect(view.getByRole('heading', { name: '陪护工作台' })).toBeVisible()
    await expect(page).toHaveURL(base + '/mobile')
    await expect(adminPage.getByRole('heading', { name: '管理工作台' })).toBeVisible()
    await page.setViewportSize({ width: 360, height: 780 })
    await expect.poll(async () => (await iframe.boundingBox())?.width).toBe(360)
    await expect(navigation).toBeVisible()
    await page.reload()
    await expect(view.getByRole('heading', { name: '陪护工作台' })).toBeVisible()
    await expect(page).toHaveURL(base + '/mobile')
  } finally {
    await adminContext.close()
  }
})
