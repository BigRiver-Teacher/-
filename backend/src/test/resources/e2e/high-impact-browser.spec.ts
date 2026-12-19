import { test, expect } from '@playwright/test'
test('high impact page smoke', async ({ page }) => {
  const backend = process.env.BACKEND_URL || 'http://127.0.0.1:8081'
  const frontend = process.env.FRONTEND_URL || 'http://127.0.0.1:5174'
  const login = await page.request.post(`${backend}/api/auth/login`, { data: { phone: '13999910001', password: '123456' } })
  const body = await login.json()
  expect(body.data.token).toBeTruthy()
  await page.addInitScript(token => { localStorage.setItem('token', token); localStorage.setItem('role', 'admin') }, body.data.token)
  for (const [path, text] of [['/home/alert/community', '社区处理台账'], ['/home/alert/preference', '通知偏好设置'], ['/home/schedule', '日常康养日程']]) {
    await page.goto(frontend + path, { waitUntil: 'networkidle' })
    await expect(page.getByText(text, { exact: false }).first()).toBeVisible()
  }
  await page.goto(frontend + '/home/alert/community', { waitUntil: 'networkidle' })
  await expect(page.getByText('待审核', { exact: false }).first()).toBeVisible()
  await page.goto(frontend + '/home/alert/preference', { waitUntil: 'networkidle' })
  await expect(page.getByText('保存配置', { exact: false }).first()).toBeVisible()
  await page.goto(frontend + '/home/schedule', { waitUntil: 'networkidle' })
  await expect(page.getByText('排班', { exact: false }).first()).toBeVisible()
})
