import { expect, test, type Page } from '@playwright/test'

// 使用 care_suite.py 初始化的独立测试库，浏览器仅访问列表和详情。
const backend = process.env.BACKEND_URL || 'http://127.0.0.1:8081'
const frontend = process.env.FRONTEND_URL || 'http://127.0.0.1:5174'
const password = process.env.CARE_E2E_PASSWORD
const management = ['work', 'primary', 'risk', 'visits', 'alerts', 'consent']
const accounts = [
  { id: 1, reference: '/home/device', pages: management },
  { id: 2, reference: '/expert/elder', pages: ['work', 'risk'] },
  { id: 3, reference: '/caregiver/alert', pages: ['work', 'risk', 'visits', 'alerts'] },
  { id: 4, reference: '/elder/reminder', pages: ['work', 'visits', 'alerts'] },
  { id: 6, reference: '/caregiver/alert', pages: management },
]

async function login(page: Page, id: number) {
  const res = await page.request.post(backend + '/api/auth/login', {
    data: { phone: '1399991000' + id, password },
  })
  const { data } = await res.json()
  expect(data?.token).toBeTruthy()
  await page.goto(frontend + '/login')
  await page.locator('input').first().waitFor()
  await page.evaluate(
    ({ token, role }) => {
      localStorage.setItem('token', token)
      localStorage.setItem('role', role)
    },
    { token: data.token, role: data.role },
  )
}

async function titleStyle(page: Page) {
  return page
    .locator('.content .page-title')
    .first()
    .evaluate((el) => {
      const text = getComputedStyle(el)
      const icon = getComputedStyle(el.querySelector('.el-icon')!)
      return {
        family: text.fontFamily,
        weight: text.fontWeight,
        size: text.fontSize,
        color: text.color,
        gap: text.gap,
        lineHeight: text.lineHeight,
        iconColor: icon.color,
        iconSize: icon.fontSize,
        left: Math.round(el.getBoundingClientRect().left),
      }
    })
}

async function checkWidth(page: Page) {
  const targets = page.locator(
    '.content, .care-page, .care-tile, .care-panel, .filter-section, .work-summary, .el-pagination, .care-overlay',
  )
  await expect
    .poll(() =>
      targets.evaluateAll((els) =>
        els.filter((e) => e.scrollWidth > e.clientWidth + 1).map((e) => e.className),
      ),
    )
    .toEqual([])
}

test.skip(!password, '请配置独立照护测试库的 CARE_E2E_PASSWORD')
for (const { id, reference, pages } of accounts) {
  test('四端照护页面对照 ' + reference + ' 账号 ' + id, async ({ page }) => {
    const errors: string[] = []
    page.on('pageerror', (e) => errors.push(e.message))
    await login(page, id)
    await page.setViewportSize({ width: 1440, height: 920 })
    await page.goto(frontend + reference)
    const baseline = await titleStyle(page)
    expect(baseline).toMatchObject({
      size: '22px',
      weight: '700',
      iconSize: '26px',
      color: 'rgb(26, 26, 26)',
    })
    for (const name of pages) {
      await test.step(name, async () => {
        await page.goto(frontend + '/care/' + name)
        const root = page.locator('.care-page')
        await expect(root.locator('.page-title')).toBeVisible()
        if (name === 'work') await expect(root.locator('.stat-card')).toHaveCount(5)
        if (name === 'visits' && (id === 4 || id === 3)) await root.locator('#tab-list').click()
        for (const width of [1920, 1440, 1366, 768, 430, 390, 375]) {
          await page.setViewportSize({ width, height: 920 })
          const mobile = width <= 768
          const table = !mobile && id !== 4 && name !== 'work'
          await expect(root.locator('.el-table')).toHaveCount(table ? 1 : 0)
          await expect(root.locator('.el-pagination__sizes')).toHaveCount(0)
          await expect
            .poll(() => titleStyle(page))
            .toEqual({
              ...baseline,
              ...(width <= 480 ? { size: '18px', lineHeight: '28.8px' } : {}),
              ...(mobile ? { left: 24 } : {}),
            })
          if (mobile)
            await expect(root.locator('.header-actions button').first()).toHaveCSS(
              'min-height',
              '42px',
            )
          if (name !== 'work' && !table) await expect(root).toHaveClass(/care-cards/)
          await checkWidth(page)
        }
      })
    }
    expect(errors).toEqual([])
  })
}

test('手机导航、主责筛选、分页和预约', async ({ page }) => {
  await login(page, 1)
  await page.setViewportSize({ width: 375, height: 812 })
  await page.goto(frontend + '/care/primary')
  const list = page.locator('.care-page')
  await expect(list.locator('.care-tile').first()).toBeVisible()
  const initial = await list.locator('.care-tile').count()
  await expect(list.locator('.el-pagination')).toHaveCount(0)
  await list.locator('.care-filters input').fill('不存在的测试姓名')
  await expect(list.locator('.el-empty')).toBeVisible()
  await list.getByRole('button', { name: '重置' }).click()
  await expect(list.locator('.care-tile')).toHaveCount(initial)
  await list.locator('.care-tile .el-button').first().click()
  await expect(page.getByRole('dialog', { name: '指定主责护工' })).toBeVisible()
  await checkWidth(page)
  await page.getByRole('button', { name: '取消' }).click()
  await page.getByRole('button', { name: '打开导航' }).click()
  await page.locator('#main-menu').getByText('陪护服务管理', { exact: true }).click()
  await expect(page.locator('#main-menu')).toBeHidden()
  await list.getByRole('button', { name: '新建预约' }).click()
  await expect(page.getByRole('dialog', { name: '预约上门服务' })).toBeVisible()
  await checkWidth(page)
})

test('家属服务时间线和呼叫确认', async ({ page }) => {
  await login(page, 4)
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(frontend + '/care/visits')
  await page.locator('#tab-list').click()
  await page.getByRole('button', { name: '照护小结' }).first().click()
  await expect(page.locator('.events li').first()).toBeVisible()
  await checkWidth(page)
  await page.getByRole('button', { name: '返回服务列表' }).click()
  await expect(page.locator('#tab-list')).toBeVisible()
  await page.locator('.care-mobile').getByText('紧急呼叫').click()
  await expect(page.getByRole('dialog', { name: '确认紧急呼叫对象' })).toBeVisible()
  await checkWidth(page)
  await page.getByRole('button', { name: '取消' }).click()
})

test('主责列表切换视口后保留页码，筛选回到第一页', async ({ page }) => {
  await login(page, 1)
  const data = Array.from({ length: 23 }, (_, i) => ({
    id: i + 1,
    name: '测试老人' + (i + 1),
    community: '测试社区',
  }))
  await page.route('**/api/care/residents', (route) => route.fulfill({ json: { code: 200, data } }))
  await page.goto(frontend + '/care/primary')
  await expect(page.locator('.el-table__row')).toHaveCount(20)
  await page.locator('.el-pagination .btn-next').click()
  await expect(page.locator('.el-table__row')).toHaveCount(3)
  await page.setViewportSize({ width: 375, height: 812 })
  await expect(page.locator('.care-tile')).toHaveCount(3)
  await expect(page.locator('.care-tile').first()).toContainText('测试老人21')
  await checkWidth(page)
  await page.locator('.care-filters input').fill('测试老人23')
  await expect(page.locator('.care-tile')).toHaveCount(1)
  await expect(page.locator('.el-pagination')).toHaveCount(0)
})

test('专家风险详情和历史评估在窄屏可见', async ({ page }) => {
  await login(page, 2)
  await page.goto(frontend + '/care/risk')
  await page.locator('.el-table__row button').first().click()
  const drawer = page.getByRole('dialog', { name: '风险评估详情' })
  await expect(drawer.locator('.factor').first()).toBeVisible()
  for (const width of [1440, 375]) {
    await page.setViewportSize({ width, height: 812 })
    await expect
      .poll(() => drawer.evaluate((e) => Math.round(e.getBoundingClientRect().width)))
      .toBe(Math.min(740, width))
    await expect(drawer.locator('.el-select').first()).toBeVisible()
    await checkWidth(page)
  }
})
