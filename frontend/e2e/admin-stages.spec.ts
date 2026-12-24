import { test, expect, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'

// 这些用例会写入数据，仅由独立管理员测试库的预览启动器启用。
const url = process.env.FRONTEND_URL || ''
const password = process.env.CARE_E2E_PASSWORD
const groups = [
  '告警信息中心',
  '老人档案与风险',
  '陪护服务',
  '康养与咨询',
  '设备与空间',
  '系统管理',
  '界面设置',
]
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
async function reset(page: Page) {
  await button(page, '恢复默认').first().click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(
    page.locator('.el-message--success').filter({ hasText: '恢复' }).last(),
  ).toBeVisible()
}

test('侧边栏改名和隐藏同步到搜索、标签和面包屑，恢复七组', async ({ page }) => {
  await login(page)
  const titles = page.locator('.sidebar .el-sub-menu__title')
  await expect(titles).toHaveText(groups)
  await open(page, 'custom/sidebar')
  const rows = page.locator('.dt-row')
  await expect(rows).toHaveCount(32)
  const title = rows.first().locator('.dt-name input')
  await title.fill('管理概况核验')
  await title.blur()
  await rows.nth(2).locator('.el-switch').click()
  await button(page, '保存配置').click()
  const home = page.locator('.sidebar .el-menu-item').filter({ hasText: '管理概况核验' })
  await expect(home).toHaveCount(1)
  await page.reload()
  await expect(home).toHaveCount(1)
  await expect(page.locator('.sidebar .el-menu-item')).toHaveCount(31)
  await page.locator('.search-wrapper .header-icon').click()
  await page.getByPlaceholder('搜索菜单...').fill('概况核验')
  await page.locator('.result-name').filter({ hasText: '管理概况核验' }).click()
  await expect(page.locator('.breadcrumb-current')).toHaveText('管理概况核验')
  await expect(page.locator('.tab-item.active')).toHaveText('管理概况核验')
  await open(page, 'custom/sidebar')
  await reset(page)
  await expect(titles).toHaveText(groups)
  await expect(page.locator('.sidebar .el-menu-item')).toHaveCount(32)
})

test('真实看板数值与自定义卡片并存', async ({ page }) => {
  await login(page)
  await open(page, 'custom/dashboard')
  await expect(page.locator('.preview-card-number').first()).toHaveText('3')
  await page.locator('.dt-name input').first().fill('设备核验总数')
  await page.locator('.dt-row .dt-colspan .el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '2列' }).click()
  await page.locator('.dt-row .el-switch').last().click()
  await button(page, '保存配置').click()
  await expect(page.getByText('看板已保存')).toBeVisible()
  await page.locator('.sidebar .el-menu-item').filter({ hasText: '管理主页' }).click()
  const grid = page.locator('.management-page .stats-grid')
  await expect(grid).toContainText('设备核验总数')
  await expect(grid).toContainText('待处理告警')
  await page.reload()
  await expect(grid.locator(':scope > div').first()).toContainText('3')
  await expect(grid.locator(':scope > div').first()).toHaveCSS('grid-column-start', 'span 2')
  await expect(grid).toContainText('设备核验总数')
  await open(page, 'custom/dashboard')
  await reset(page)
  await expect(page.locator('.preview-card-label').first()).toHaveText('设备总数')
})

test('按角色修改快捷入口，刷新和恢复后仍能使用', async ({ page }) => {
  await login(page)
  await open(page, 'custom/mobile')
  const rows = page.locator('.mobile-settings .row')
  await expect(rows.first().locator('input[type=text]')).toHaveValue('管理主页')
  await rows.nth(1).locator('input[type=text]').fill('优先入口')
  await rows.nth(1).getByLabel('上移').click()
  await rows.nth(2).locator('.el-switch').click()
  await button(page, '保存配置').click()
  await expect(page.getByText('已保存角色导航')).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })
  await page.reload()
  const links = page.locator('.care-mobile button')
  await expect(links.first()).toHaveText('优先入口')
  await expect(links).toHaveCount(5)
  await links.first().click()
  await expect(page).toHaveURL(/\/care\/work/)
  await page.setViewportSize({ width: 1500, height: 940 })
  await open(page, 'custom/mobile')
  await reset(page)
  await expect(rows.first().locator('input[type=text]')).toHaveValue('管理主页')
})

test('移动端角色隔离与老人紧急呼叫入口', async ({ browser }) => {
  for (const id of [4, 2, 3, 6]) {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
    await login(page, id)
    const nav = page.locator('.care-mobile')
    await expect(nav).toBeVisible()
    await expect(nav).not.toContainText('管理主页')
    await expect(page.locator('.sidebar')).not.toContainText('账号权限')
    if (id === 4) {
      await expect(nav).toContainText('家人首页')
      await expect(nav.getByText('紧急呼叫')).toBeVisible()
    } else await expect(nav).not.toContainText('家人首页')
    await page.close()
  }
})

test('通知偏好真实站内投递和恢复默认', async ({ page }) => {
  await login(page)
  await open(page, 'alert/preference')
  await expect(page.locator('.channel-item.active')).not.toHaveCount(0)
  await button(page, '测试推送').click()
  await button(page, '发送测试').click()
  await expect(page.locator('.test-result')).toContainText('已投递至本人站内信')
  await button(page, '取消').last().click()
  await reset(page)
  const defaults = await page.locator('.channel-item.active .channel-name').allTextContents()
  await page.reload()
  await expect(page.locator('.channel-item.active .channel-name')).toHaveText(defaults)
})

test('资料修改同步个人主页和顶栏，设备搜索、编辑和重置', async ({ page }) => {
  await login(page)
  await open(page, 'profile')
  await button(page, '编辑资料').click()
  await page.getByPlaceholder('请输入姓名').fill('资料验收')
  await button(page, '保存').click()
  await expect(page.locator('.admin-name')).toHaveText('资料验收')
  const png = await page.locator('.admin-name').screenshot()
  await page
    .locator('input[type=file]')
    .last()
    .setInputFiles({ name: 'profile.png', mimeType: 'image/png', buffer: png })
  await expect(page.locator('.user-info img')).toBeVisible()
  await page.reload()
  await expect(page.locator('.admin-name')).toHaveText('资料验收')
  await expect(page.locator('.user-info img')).toBeVisible()
  await open(page, 'device')
  const sn = page.getByPlaceholder('请输入编号')
  await sn.fill('CHECKDEV0')
  await sn.press('Enter')
  await expect(page.locator('tr.el-table__row')).toHaveCount(1)
  await button(page, '编辑').first().click()
  await page.getByPlaceholder('请输入设备名称').fill('浏览器设备核验')
  await button(page, '确认').click()
  await expect(page.locator('tr.el-table__row').first()).toContainText('浏览器设备核验')
  await button(page, '重置').click()
  await expect(page.locator('tr.el-table__row')).toHaveCount(3)
})

test('人工上报、忽略和历史归档', async ({ page }) => {
  await login(page)
  await open(page, 'alert/list')
  const reason = '浏览器上报' + Date.now()
  await button(page, '人工上报').click()
  await button(page, '选择老人档案').click()
  await page
    .locator('tr.el-table__row')
    .filter({ hasText: '920001' })
    .getByText('选择', { exact: true })
    .first()
    .click()
  await page.locator('.el-dialog .el-radio').last().click()
  await page.locator('.el-dialog textarea:visible').fill(reason)
  await button(page, '确认上报').click()
  const row = page.locator('tr.el-table__row').filter({ hasText: reason })
  await expect(row).toBeVisible()
  await page.goto(url + '/care/work')
  const ordinary = page
    .locator('.care-tile')
    .filter({ hasText: '实时告警' })
    .filter({ hasText: 'E2E 南昌老人' })
    .last()
  await ordinary.getByText('去处理').click()
  await expect(page.locator('.el-dialog:visible')).toContainText(reason)
  await button(page, '关闭').last().click()
  await row.getByText('忽略', { exact: true }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await row.getByText('归档', { exact: true }).click()
  await page.getByPlaceholder('归档原因').fill('已核查测试告警')
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(row).toHaveCount(0)
  await page.locator('.header-actions .el-switch').click()
  await expect(row).toHaveCount(1)
})

test('十二个导出入口均下载带时间的可读文件', async ({ page }) => {
  await login(page)
  async function download(kind: 'pdf' | 'xlsx') {
    const [file] = await Promise.all([
      page.waitForEvent('download'),
      page.getByRole('button', { name: /^导出/ }).first().click(),
    ])
    expect(file.suggestedFilename()).toMatch(/_[0-9]{8}_[0-9]{6}\.(pdf|xlsx)$/)
    const data = readFileSync(await file.path())
    expect(data.length).toBeGreaterThan(500)
    expect(data.subarray(0, 2).toString()).toBe(kind === 'pdf' ? '%P' : 'PK')
  }
  for (const path of [
    'warning',
    'schedule',
    'elder/gait',
    'elder/fall-record',
    'elder/health-note',
    'caregiver',
    'expert',
    'alert/push-log',
    'alert/community',
    'space',
    'intervention',
  ]) {
    await open(page, path)
    await expect(page.locator('.el-table__row:visible,.export-check:visible').first()).toBeVisible()
    await download(path === 'expert' ? 'pdf' : 'xlsx')
  }
  await button(page, '查看详情').first().click()
  const [file] = await Promise.all([
    page.waitForEvent('download'),
    button(page, '导出报告').last().click(),
  ])
  expect(file.suggestedFilename()).toMatch(/^干预方案报告_\d{8}_\d{6}\.pdf$/)
  expect(
    readFileSync(await file.path())
      .subarray(0, 4)
      .toString(),
  ).toBe('%PDF')
})

test('发布通知、查看结果，设置和关闭备份计划，下载全量 SQL', async ({ page }) => {
  await login(page)
  await open(page, 'profile')
  const announcement = '定向通知' + Date.now()
  await button(page, '发布通知').first().click()
  const dialog = page.locator('.el-dialog:visible')
  await page.getByPlaceholder('请输入通知标题').fill(announcement)
  await dialog.locator('.el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '公告通知' }).click()
  await dialog.locator('.el-select').last().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '专家' }).click()
  await page.getByPlaceholder('请输入通知内容').fill('隔离测试公告')
  await dialog.getByRole('button', { name: '发布通知' }).click()
  await expect(page.getByText(/已投递到 1 位用户/)).toBeVisible()
  await button(page, '发布记录').click()
  await expect(dialog).toContainText(announcement)
  await open(page, 'system/backup')
  await page.locator('.schedule-body').getByText('每月', { exact: true }).first().click()
  await button(page, '保存设置').click()
  await expect(page.getByText('定时备份设置已保存')).toBeVisible()
  await page.reload()
  await expect(page.locator('.el-radio.is-checked')).toContainText('每月')
  await page.locator('.schedule-body').getByText('关闭', { exact: true }).click()
  await button(page, '保存设置').click()
  await expect(page.getByText('定时备份设置已保存')).toBeVisible()
  await expect(page.locator('.schedule-body')).toContainText('未启用')
  await button(page, '立即备份').click()
  await button(page, '确定备份').click()
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    button(page, '下载').first().click(),
  ])
  expect(download.suggestedFilename()).toMatch(/\.sql$/)
  expect(readFileSync(await download.path(), 'utf8')).toContain('CREATE TABLE')
})

test('导出只取当前选择，改变筛选后清除跨页勾选', async ({ page }) => {
  await login(page)
  await open(page, 'elder/fall-record')
  await expect(page.locator('.el-table__row')).toHaveCount(3)
  await page.locator('.el-table__row .el-checkbox').first().click()
  const save = page.getByRole('button', { name: /导出 Excel/ })
  await expect(save).toContainText('已选 1')
  const [req] = await Promise.all([page.waitForRequest('**/api/reports/fall'), save.click()])
  expect(req.postDataJSON().ids).toHaveLength(1)
  await page.locator('.filter-body .el-input__inner').first().fill('筛选不存在的姓名')
  await expect(save).not.toContainText('已选')
  await expect(page.locator('.el-table__row')).toHaveCount(0)
  await save.click()
  await expect(page.getByText('当前条件下没有可导出的记录')).toBeVisible()
})

test('账号新增编辑、筛选及工作人员登录权限', async ({ page, browser }) => {
  await login(page)
  await open(page, 'system/permission')
  await button(page, '新增用户').click()
  const dialog = page.locator('.el-dialog:visible')
  const account = '13999910987'
  await page.getByPlaceholder('请输入登录手机号').fill(account)
  await dialog.getByPlaceholder('请输入姓名').fill('工作人员验收')
  await dialog.locator('.el-select').first().click()
  const options = page.locator('.el-select-dropdown__item:visible')
  await expect(options).toHaveCount(6)
  await options.filter({ hasText: '工作人员' }).click()
  await dialog.locator('.el-select').last().click()
  await options.filter({ hasText: '测试社区' }).first().click()
  await dialog.getByPlaceholder('请输入初始密码').fill(password!)
  await button(page, '确认').click()
  await expect(dialog).toHaveCount(0)
  await page.locator('.filter-body .el-select').first().click()
  await options.filter({ hasText: '工作人员' }).click()
  const row = page.locator('tr.el-table__row').filter({ hasText: account })
  await expect(row).toContainText('测试社区')
  await row.getByText('编辑', { exact: true }).click()
  await dialog.getByPlaceholder('请输入姓名').fill('工作人员复核')
  await button(page, '确认').click()
  await expect(row).toContainText('工作人员复核')
  const staff = await browser.newPage()
  await staff.goto(url + '/login')
  await staff.locator('#login-phone').fill(account)
  await staff.locator('#login-pwd').fill(password!)
  await staff.locator('.cta-btn').first().click()
  await expect(staff.locator('.admin-name')).toHaveText('工作人员复核')
  await open(staff, 'profile')
  await expect(staff.locator('.profile-page .user-role')).toHaveText('工作人员')
  await expect(button(staff, '发布通知')).toHaveCount(0)
  await open(staff, 'custom/mobile')
  await expect(staff.locator('.mobile-settings')).toContainText('仅可预览')
  await expect(button(staff, '保存配置')).toHaveCount(0)
  await open(staff, 'system/permission')
  await button(staff, '新增用户').click()
  await staff.locator('.el-dialog .el-select').first().click()
  await expect(staff.locator('.el-select-dropdown__item:visible')).toHaveCount(4)
  await staff.close()
})

test('拖动菜单、调整分组后刷新，恢复七组', async ({ page }) => {
  await login(page)
  await open(page, 'custom/sidebar')
  const rows = page.locator('.dt-row')
  await expect(rows).toHaveCount(32)
  const first = rows.first().locator('.drag-handle')
  await rows.nth(2).scrollIntoViewIfNeeded()
  await first.dragTo(rows.nth(1), { targetPosition: { x: 25, y: 35 } })
  await expect(rows.first().locator('.dt-name input')).toHaveValue('工作中心')
  const moved = rows.nth(2)
  const label = await moved.locator('.dt-name input').inputValue()
  await moved.locator('.dt-group .el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '设备与空间' }).click()
  await button(page, '保存配置').click()
  const sidebar = page.locator('.sidebar')
  await expect(sidebar.locator('.el-menu-item').first()).toHaveText('工作中心')
  await page.reload()
  await expect(sidebar.locator('.el-menu-item').first()).toHaveText('工作中心')
  const group = sidebar.locator('.el-sub-menu').filter({ hasText: '设备与空间' })
  await expect(group.locator('.el-menu-item').first()).toHaveText(label)
  await reset(page)
  await expect(sidebar.locator('.el-sub-menu__title')).toHaveText(groups)
})

test('跌倒专项处理后按实际账号显示处理人，实时告警同步备注', async ({ page }) => {
  await login(page)
  await open(page, 'warning')
  const title = '普通跌倒处理核验' + Date.now()
  const name = (await page.locator('.admin-name').innerText()).trim()
  await button(page, '添加预警').click()
  await button(page, '选择老人档案').click()
  await page
    .locator('tr.el-table__row')
    .filter({ hasText: '920001' })
    .getByText('选择', { exact: true })
    .first()
    .click()
  await page.locator('.el-dialog .el-radio').last().click()
  await page.locator('.el-dialog textarea:visible').fill(title)
  await button(page, '确认上报').click()
  const row = page.locator('tr.el-table__row').filter({ hasText: title })
  await row.getByRole('button', { name: '处理', exact: true }).click()
  await page.getByPlaceholder('请输入处理过程...').fill('已电话联系')
  await page.getByPlaceholder('请输入处理结果...').fill('已确认安全')
  await button(page, '确认处理').click()
  await expect(row).toContainText('已解决')
  await row.getByText('查看', { exact: true }).click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toContainText(name)
  await expect(dialog).toContainText('处理过程：已电话联系，处理结果：已确认安全')
  await open(page, 'alert/list')
  await expect(row).toContainText('已解决')
  await row.getByText('详情', { exact: true }).click()
  await expect(dialog).toContainText(name)
  await expect(dialog).toContainText('处理过程：已电话联系，处理结果：已确认安全')
})
