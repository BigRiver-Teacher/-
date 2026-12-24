import { expect, test } from '@playwright/test'

test('high impact page smoke', async ({ page }) => {
  const browserErrors: string[] = []
  page.on('pageerror', (error) => browserErrors.push(error.message))
  const backend = process.env.BACKEND_URL || 'http://127.0.0.1:8081'
  const frontend = process.env.FRONTEND_URL || 'http://127.0.0.1:5174'
  const login = await page.request.post(`${backend}/api/auth/login`, {
    data: { phone: '13999910001', password: '123456' },
  })
  const body = await login.json()
  expect(body.data?.token).toBeTruthy()

  await page.goto(`${frontend}/login`)
  await page.evaluate((token) => {
    localStorage.setItem('token', token)
    localStorage.setItem('role', 'admin')
  }, body.data.token)

  for (const [path, text] of [
    ['/home/alert/list', '实时告警列表'],
    ['/home/alert/community', '社区处理台账'],
    ['/home/alert/preference', '通知偏好设置'],
    ['/home/schedule', '日常康养日程'],
  ]) {
    await page.goto(frontend + path, { waitUntil: 'domcontentloaded' })
    await expect(page.getByRole('heading', { name: text, exact: true })).toBeVisible()
  }

  await page.goto(`${frontend}/home/alert/community`, { waitUntil: 'domcontentloaded' })
  await expect(page.getByText('待审核', { exact: false }).first()).toBeVisible()

  await page.goto(`${frontend}/home/alert/preference`, { waitUntil: 'domcontentloaded' })
  await expect(page.getByRole('button', { name: '保存设置', exact: true })).toBeVisible()

  await page.goto(`${frontend}/home/schedule`, { waitUntil: 'domcontentloaded' })
  await expect(page.getByRole('button', { name: '下发任务', exact: true })).toBeVisible()
  expect(browserErrors).toEqual([])
})
