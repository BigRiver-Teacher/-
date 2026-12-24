import { expect, test } from '@playwright/test'

test('老人本人在手机首页提交求助并看到真实回执', async ({ page }) => {
  test.skip(process.env.CARE_RESIDENT_E2E !== '1', '仅适用于隔离数据')
  const base = process.env.FRONTEND_URL!
  await page.setViewportSize({ width: 360, height: 800 })
  const login = await page.request.post(base + '/api/auth/login', {
    data: { phone: '13999910009', password: '123456' },
  })
  const { data } = await login.json()
  expect(data.userInfo.role).toBe('resident')
  await page.addInitScript(({ token }) => {
    localStorage.setItem('token', token)
    localStorage.setItem('role', 'resident')
  }, { token: data.token })
  await page.goto(base + '/elder/home')
  await expect(page).toHaveURL(base + '/resident')
  await page.getByRole('button', { name: '紧急求助', exact: true }).click()
  await page.getByRole('button', { name: '立即发送求助' }).click()
  await expect(page.getByText(/平台已收到求助，编号 \d+/)).toBeVisible()
  await expect(page.getByText('待接单', { exact: true })).toBeVisible()
})
