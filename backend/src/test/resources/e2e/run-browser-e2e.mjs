import { chromium } from 'playwright'
const base = process.env.FRONTEND_URL || 'http://127.0.0.1:5174'
const backend = process.env.BACKEND_URL || 'http://127.0.0.1:8081'
const login = await fetch(`${backend}/api/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ phone: '13999910001', password: '123456' }) })
const loginBody = await login.json()
if (!loginBody.data?.token) throw new Error('Admin login returned no token')
const browser = await chromium.launch({ headless: true, channel: 'chrome' })
const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
await context.addInitScript((token) => { localStorage.setItem('token', token); localStorage.setItem('role', 'admin') }, loginBody.data.token)
const page = await context.newPage()
const failures = []
page.on('pageerror', error => failures.push(`pageerror: ${error.message}`))
for (const item of [
  ['/home/alert/community', '社区处理台账'],
  ['/home/alert/preference', '通知偏好设置'],
  ['/home/schedule', '日常康养日程'],
]) {
  await page.goto(base + item[0], { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.getByRole('heading', { name: item[1], exact: true }).waitFor({ state: 'visible', timeout: 15000 })
  console.log(`PASS browser route ${item[0]}`)
}
await page.goto(base + '/home/alert/community', { waitUntil: 'domcontentloaded', timeout: 30000 })
await page.getByText('待审核', { exact: false }).first().waitFor({ state: 'visible', timeout: 15000 })
console.log('PASS community page rendered seeded review state')
await page.goto(base + '/home/alert/preference', { waitUntil: 'domcontentloaded', timeout: 30000 })
await page.getByRole('button', { name: '保存设置', exact: true }).waitFor({ state: 'visible', timeout: 15000 })
console.log('PASS preference page rendered save action')
await page.goto(base + '/home/schedule', { waitUntil: 'domcontentloaded', timeout: 30000 })
await page.getByRole('button', { name: '下发任务', exact: true }).waitFor({ state: 'visible', timeout: 15000 })
console.log('PASS schedule page rendered scheduling content')
if (failures.length) throw new Error(failures.join('; '))
await browser.close()
