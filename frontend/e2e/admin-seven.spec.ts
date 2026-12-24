import { test, expect, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'

// 这些用例会写入数据，仅由独立管理员测试库的预览启动器启用。
const url = process.env.FRONTEND_URL || ''
const password = process.env.CARE_E2E_PASSWORD
test.skip(
  !password || !/^http:\/\/127\.0\.0\.1:\d+$/.test(url) || process.env.ZX_ADMIN_FIXTURES !== '1',
  '需要管理员阶段验收专用的隔离预览',
)
async function login(page: Page, id = 1) {
  await page.goto(url + '/login')
  await page.locator('#login-phone').fill('1399991000' + id)
  await page.locator('#login-pwd').fill(password!)
  await page.locator('.cta-btn').first().click()
  await expect(page.locator('.tabs-container .tab-item').first()).toBeAttached()
}
async function open(page: Page, path: string) {
  await page.goto(url + '/home/' + path)
}
function button(page: Page, name: string) {
  return page.getByRole('button', { name, exact: true })
}

test('从草稿到完成，审核失败保留，附件和进度刷新后可查', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  await login(page)
  await open(page, 'intervention')
  const dialog = page.locator('.el-dialog:visible').last()
  const inDialog = (name: string) => dialog.getByRole('button', { name, exact: true })
  const card = page.locator('.intervention-card').filter({ hasText: '七阶段平衡训练' })
  const act = (name: string) => card.getByRole('button', { name, exact: true }).click()
  const state = async (name: string) => {
    await expect(card.locator('.card-right')).toContainText(name)
  }
  await button(page, '新增方案').click()
  await dialog.getByPlaceholder('请输入方案名称').fill('七阶段平衡训练')
  await dialog.locator('.el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '跌倒预防' }).click()
  await dialog.getByPlaceholder('请输入负责人').fill('验收员')
  await dialog.locator('.el-select').last().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '#920001' }).click()
  await dialog.locator('.el-dialog__header').click()
  await inDialog('保存草稿').click()
  await state('草稿')
  await act('编辑')
  await expect(dialog.getByPlaceholder(/如每周/)).toHaveValue('每周3次')
  await dialog.getByPlaceholder('请输入负责人').fill('负责人乙')
  await inDialog('保存修改').click()
  await expect(card).toContainText('负责人乙')
  await act('提交审核')
  await state('待审核')
  await expect(card.getByText('编辑', { exact: true })).toHaveCount(0)
  await act('审核')
  await dialog.locator('.el-radio').filter({ hasText: '驳回' }).click()
  await dialog.locator('textarea').fill('请补充训练频率')
  let calls = 0
  await page.route('**/api/intervention/review/*', async (route) => {
    calls++
    if (calls > 1) return route.continue()
    await new Promise((r) => setTimeout(r, 500))
    await route.fulfill({
      status: 409,
      json: { code: 409, message: '当前方案状态不允许此操作，请刷新后重试' },
    })
  })
  await inDialog('确认审核').click()
  await expect(inDialog('确认审核')).toBeDisabled()
  await expect(page.locator('.el-message--error')).toContainText('当前方案状态')
  await expect(dialog.locator('textarea')).toHaveValue('请补充训练频率')
  expect(calls).toBe(1)
  await inDialog('确认审核').click()
  await state('草稿')
  await act('编辑')
  await dialog.getByPlaceholder(/如每周/).fill('每周2次')
  await inDialog('保存并提交审核').click()
  await state('待审核')
  await act('审核')
  await dialog.locator('textarea').fill('同意执行')
  await inDialog('确认审核').click()
  await state('已通过')
  await act('开始执行')
  await state('执行中')
  await act('暂停')
  await state('已暂停')
  await act('恢复执行')
  await state('执行中')
  await act('添加执行记录')
  await dialog.getByPlaceholder('请输入执行人').fill('执行员')
  await dialog.getByPlaceholder('请输入备注').fill('训练无异常')
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'invalid.png', mimeType: 'image/png', buffer: Buffer.from('invalid') })
  const failure = page.waitForResponse(
    (r) => r.url().endsWith('/intervention/record') && r.status() === 400,
  )
  await inDialog('确认添加').click()
  await failure
  await expect(dialog.getByPlaceholder('请输入备注')).toHaveValue('训练无异常')
  await expect(dialog.getByText('invalid.png')).toBeVisible()
  await expect(page.getByText('执行记录已保存')).toHaveCount(0)
  await dialog.locator('.el-upload-list__item').hover()
  await dialog.locator('.el-upload-list__item .el-icon--close').first().click()
  const image = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAAE0lEQVR4nGNkaGDACpiwCw9WCQBqCACQJ5at+QAAAABJRU5ErkJggg==',
    'base64',
  )
  await dialog
    .locator('input[type=file]')
    .setInputFiles({ name: 'training.png', mimeType: 'image/png', buffer: image })
  await inDialog('确认添加').click()
  const summary = page.locator('.el-dialog:visible .summary')
  await expect(summary).toContainText('完成率 12%')
  await expect(summary).toContainText('平均评分 4')
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    dialog.getByText('training.png').click(),
  ])
  expect(readFileSync(await download.path())).toEqual(image)
  await inDialog('编辑').click()
  await dialog.getByPlaceholder('请输入备注').fill('补充记录')
  await inDialog('保存修改').click()
  await expect(page.locator('.el-dialog .el-table:visible')).toContainText('补充记录')
  await expect(dialog.getByText('training.png')).toBeVisible()
  await inDialog('关闭').click()
  await act('完成')
  await dialog.getByPlaceholder('请输入方案总结').fill('阶段复核完成')
  await dialog.locator('.el-rate__item').last().click()
  await inDialog('确认完成').click()
  await state('已完成')
  await page.reload()
  await state('已完成')
  await act('查看详情')
  for (const text of ['阶段复核完成', '12%', '同意执行', '请补充训练频率', '实际开始'])
    await expect(dialog).toContainText(text)
  await open(page, 'system/log')
  await expect(
    page
      .locator('tr.el-table__row')
      .filter({ hasText: '干预方案' })
      .filter({ hasText: 'completed' })
      .first(),
  ).toContainText('成功')
  const [logFile] = await Promise.all([
    page.waitForEvent('download'),
    button(page, '导出日志 JSON').click(),
  ])
  const logs = JSON.parse(readFileSync(await logFile.path(), 'utf8'))
  expect(
    logs.some(
      (row) => row.module === '干预方案' && row.type === 'COMPLETE' && row.status === 'success',
    ),
  ).toBeTruthy()
  expect(logs.some((row) => row.type === 'RECORD_ADD' && row.status === 'failed')).toBeTruthy()
  expect(errors).toEqual([])
})

test('家属不能审核或读取执行附件', async ({ page }) => {
  await page.goto(url + '/login')
  await page.locator('#login-phone').fill('13999910004')
  await page.locator('#login-pwd').fill(password!)
  await page.locator('.cta-btn').first().click()
  await expect.poll(() => page.evaluate(() => localStorage.getItem('token'))).toBeTruthy()
  const token = await page.evaluate(() => localStorage.getItem('token'))
  const headers = { Authorization: 'Bearer ' + token }
  expect(
    (
      await page.request.put(url + '/api/intervention/review/1', {
        headers,
        data: { status: 'approved' },
      })
    ).status(),
  ).toBe(403)
  expect(
    (
      await page.request.get(url + '/api/intervention/record/1/attachments/abc', { headers })
    ).status(),
  ).toBe(403)
})
