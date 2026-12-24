import { expect, test, type Page } from '@playwright/test'

// 使用 care_suite.py 初始化的独立测试库，跨端写入用例仅在临时库启用。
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
    { token: data.token, role: data.userInfo.role },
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
        for (const width of [1920, 1440, 1366, 768, 430, 390, 375, 360]) {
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

test('主管手机排班可按日查看并打开班次编辑', async ({ page }) => {
  await login(page, 6)
  await page.setViewportSize({ width: 360, height: 800 })
  await page.goto(frontend + '/supervisor/schedule')
  const days = page.locator('.schedule-days')
  await expect(days.getByRole('button')).toHaveCount(7)
  await days.getByRole('button').last().click()
  await expect(days.getByRole('button').last()).toHaveAttribute('aria-pressed', 'true')
  await expect(page.locator('.schedule-table')).toBeHidden()
  await page.locator('.schedule-person').first().click()
  await expect(page.getByRole('dialog', { name: /排班/ })).toBeVisible()
  await checkWidth(page)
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

test('护工双端、主管、家属从建警到接单、改时与到场自动同步', async ({ browser }) => {
  test.skip(process.env.CARE_ISOLATED !== '1', '只在临时测试库创建事件')
  const roles = [3, 3, 6, 4]
  const widths = [360, 1440, 1280, 390]
  const contexts = await Promise.all(widths.map(width => browser.newContext({ viewport: { width, height: 860 } })))
  try {
    const pages = await Promise.all(contexts.map(context => context.newPage()))
    const [mobile, desktop, supervisor, family] = pages
    const errors: string[] = []
    await Promise.all(pages.map(async (page, i) => {
      page.on('pageerror', error => errors.push(error.message))
      await login(page, roles[i])
      const ready = page.waitForResponse(r => r.url().endsWith('/care/updates') && r.ok())
      await page.goto(frontend + '/care/work')
      await ready
    }))
    const admin = await mobile.request.post(backend + '/api/auth/login', { data: { phone: '13999910001', password } })
    const headers = { Authorization: 'Bearer ' + (await admin.json()).data.token }
    const create = async () => {
      const data = { elderId: 920001, elderName: 'E2E 南昌老人', detectionTaskId: crypto.randomUUID(),
        eventId: 1, startFrame: 1, endFrame: 91, confidence: 0.87 }
      const send = async () => {
        const res = await mobile.request.post(backend + '/api/alert/create', { headers, data })
        const body = await res.json()
        expect(body.code).toBe(200)
        expect(typeof body.data).toBe('string')
        return body.data as string
      }
      const [id, replay] = await Promise.all([send(), send()])
      expect(replay).toBe(id)
      return id
    }
    const notice = (page: Page, id = first) => page.locator('.el-notification').filter({ hasText: '#' + id })
    const first = await create()
    const start = Date.now()
    await Promise.all(pages.map(async (page, i) => {
      await expect(notice(page)).toHaveCount(1, { timeout: 3000 })
      console.log('建警响应到提醒', widths[i], Date.now() - start, 'ms')
    }))
    await expect(mobile.locator('.care-alert-count')).toContainText('待接 1')
    await notice(mobile).locator('.el-notification__closeBtn').click()
    await expect(mobile.locator('.care-alert-strip')).toHaveClass(/care-alert-waiting/)
    await mobile.getByRole('button', { name: '查看告警', exact: true }).click()
    await Promise.all([desktop, supervisor, family].map(page => notice(page).locator('.el-notification__content').click()))
    await Promise.all(pages.map(async page => {
      await expect(page).toHaveURL(new RegExp('id=' + first))
      await expect(page.locator('.care-page')).toContainText('E2E 南昌老人')
      await checkWidth(page)
    }))
    await expect(family.locator('.care-page')).toContainText('疑似跌倒')
    await expect(supervisor.getByRole('button', { name: '确认接单' })).toHaveCount(0)
    const second = await create()
    await expect(desktop.locator('.care-alert-count')).toContainText('待接 2')
    await expect(notice(mobile, second)).toHaveCount(1)
    await mobile.getByText('预计抵达', { exact: true }).click()
    await mobile.getByPlaceholder('分钟', { exact: true }).fill('8')
    const accepted = mobile.waitForResponse(r => r.url().endsWith('/' + first + '/workflow'))
    await mobile.getByRole('button', { name: '确认接单' }).click()
    expect((await (await accepted).json()).code).toBe(200)
    const responseTime = Date.now()
    await Promise.all(pages.map(async (page, i) => {
      await expect(page.locator('.care-page')).toContainText('已出发', { timeout: 3000 })
      await expect(page.locator('.care-page')).toContainText(/预计(?:到达|约\s*\d+\s*分钟抵达)/)
      console.log('接单响应到显示', widths[i], Date.now() - responseTime, 'ms')
    }))
    await expect(desktop.locator('.care-alert-count')).toContainText('待接 1 · 处理中 1')
    await expect(desktop.locator('.care-alert-strip')).toHaveClass(/care-alert-waiting/)
    await expect(desktop.getByRole('button', { name: '确认接单' })).toHaveCount(0)
    await family.context().setOffline(true)
    await expect(family.getByText('当前离线，最新状态待同步')).toBeVisible()
    await desktop.getByPlaceholder('预计分钟').fill('10')
    await desktop.getByRole('button', { name: '更新预计' }).click()
    await expect(mobile.locator('.care-page')).toContainText('更新预计到达')
    await family.context().setOffline(false)
    await expect(family.locator('.care-page')).toContainText('预计到达时间已更新', { timeout: 3000 })
    await desktop.getByRole('button', { name: '确认到场' }).click()
    await expect(family.locator('.care-page')).toContainText('陪护人员已到场', { timeout: 3000 })
    await desktop.getByRole('button', { name: '查看告警', exact: true }).click()
    await expect(desktop).toHaveURL(new RegExp('id=' + second))
    await expect(desktop.getByRole('button', { name: '确认接单' })).toBeVisible()
    await desktop.reload()
    await expect(desktop.locator('.care-alert-count')).toContainText('待接 1')
    await expect(notice(desktop, second)).toHaveCount(0)
    const logged = await mobile.request.get(backend + '/api/alert/' + first + '/timeline', { headers })
    const { receipts, timeline } = (await logged.json()).data
    expect(receipts.filter(r => r.user_id === 910003 && r.received && r.opened)).toHaveLength(2)
    expect(timeline.filter(r => r.action === 'ACCEPT')).toHaveLength(1)
    expect(errors).toEqual([])
  } finally {
    await Promise.all(contexts.map(context => context.close()))
  }
})

test('归档告警按原编号往返跌倒史和档案，家属预览授权材料', async ({page}) => {
  test.skip(!process.env.CARE_ARCHIVED_ID || process.env.CARE_ISOLATED !== '1')
  const id = process.env.CARE_ARCHIVED_ID!
  await login(page,1)
  await page.goto(frontend + '/care/alerts?id=' + id)
  await page.getByText('查看对应跌倒记录').click({timeout:8000})
  await expect(page).toHaveURL(new RegExp('alertId='+id))
  await expect(page.locator('.el-table__body').getByText('本次事件',{exact:true})).toHaveCount(1)
  await page.getByText('返回本次事件').click()
  await expect(page).toHaveURL(new RegExp('/care/alerts[?]id='+id))
  await page.getByText('查看档案').click()
  await expect(page.locator('.care-case-page')).toContainText('归档后补充的回访说明')
  await expect(page.getByText('提出照护计划')).toHaveCount(0)
  const url = page.url()
  await page.setViewportSize({width:360,height:812})
  await checkWidth(page)
  await login(page,4)
  await page.goto(url)
  await expect(page.getByText('查看原件')).toBeVisible()
  await expect(page.getByText('追加更正说明')).toHaveCount(0)
  await page.getByText('查看原件').click()
  const image=page.getByAltText('医疗材料原件')
  await expect(image).toBeVisible()
  await expect.poll(()=>image.evaluate((el:HTMLImageElement)=>el.naturalWidth)).toBeGreaterThan(0)
  await page.keyboard.press('Escape')
  await expect(image).toHaveCount(0)
  await checkWidth(page)
})

test('模拟取景拒绝、重拍、上传回执丢失和替换', async ({page}) => {
  test.skip(process.env.CARE_ISOLATED !== '1')
  await page.addInitScript(() => {
    let calls=0
    Object.defineProperty(navigator,'mediaDevices',{value:{getUserMedia:async()=>{
      if (++calls===1) throw new DOMException('denied','NotAllowedError')
      const canvas=document.createElement('canvas')
      canvas.width=320
      canvas.height=240
      const ctx=canvas.getContext('2d')!
      const stream=canvas.captureStream(10)
      const timer=setInterval(()=>{
        ctx.fillStyle='rgb('+calls*40+',120,60)'
        ctx.fillRect(0,0,320,240)
        if(!stream.active)clearInterval(timer)
      },50)
      return stream
    }}})
  })
  await login(page,3)
  await page.setViewportSize({width:360,height:812})
  const worker=await page.evaluate(()=>localStorage.token)
  const admin=await page.request.post(backend+'/api/auth/login',{data:{phone:'13999910006',password}})
  const token=(await admin.json()).data.token
  const visit=await page.request.post(backend+'/api/care/visits',{headers:{Authorization:'Bearer '+token},data:{elderId:920001,items:['CLEAN'],tasks:['模拟取景'],address:'隔离测试',starts:'2031-03-04T12:00:00',ends:'2031-03-04T12:15:00'}})
  const id=(await visit.json()).data
  expect(id).toBeTruthy()
  const path=backend+'/api/care/visits/'+id
  const headers={Authorization:'Bearer '+worker}
  await page.goto(frontend+'/care/visits?id='+id)
  const nav = page.getByRole('navigation', { name: '底部主导航' })
  await expect(nav.getByRole('button', { name: '上门服务' })).toHaveAttribute('aria-current', 'page')
  const bottom = await nav.boundingBox()
  expect(Math.round(bottom!.y + bottom!.height)).toBe(812)
  await page.getByRole('button', { name: '到达签到', exact: true }).click()
  await expect(page.getByRole('button', { name: '去拍照', exact: true })).toBeVisible()
  const open=page.getByText('拍劳动前照',{exact:true})
  await open.click({timeout:7000})
  await expect(page.getByText(/无法使用相机/)).toBeVisible()
  const dialog=page.getByRole('dialog',{name:'仅拍摄服务内容'})
  await expect(dialog.getByRole('button', { name: '打开系统相机' })).toBeVisible()
  const nativeImage = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    canvas.width = 320
    canvas.height = 240
    const ctx = canvas.getContext('2d')!
    ctx.fillStyle = '#2173ce'
    ctx.fillRect(0, 0, canvas.width, canvas.height)
    return canvas.toDataURL('image/png').split(',')[1]
  })
  await dialog.locator('input[capture="environment"]').setInputFiles({
    name: 'mobile-photo.png',
    mimeType: 'image/png',
    buffer: Buffer.from(nativeImage, 'base64'),
  })
  await expect(dialog.getByAltText('待上传照片')).toBeVisible()
  await expect(dialog).toContainText('模拟取景 · 劳动前')
  const shoot=async()=>{
    await expect.poll(()=>dialog.locator('video').evaluate((video:HTMLVideoElement)=>video.videoWidth)).toBe(320)
    await dialog.getByText('拍照',{exact:true}).click()
    await expect(dialog.getByAltText('待上传照片')).toBeVisible()
    await expect(dialog).toContainText('模拟取景 · 劳动前')
  }
  await page.route('**/care/photos',async route=>{
    const saved=await route.fetch()
    const result = await saved.json()
    expect(result.code, result.message).toBe(200)
    await route.abort('failed')
  },{times:1})
  await dialog.getByText('确认上传').click()
  await dialog.getByText('重试上传').click({timeout:6000})
  await expect(dialog).toBeHidden()
  const photos=async()=> (await (await page.request.get(path,{headers})).json()).data.items[0].tasks[0].photos
  const before=await photos()
  expect(before).toHaveLength(1)
  await page.getByText('替换照片').click()
  await shoot()
  await dialog.getByText('重拍').click()
  await shoot()
  await dialog.getByPlaceholder('填写替换原因').fill('模拟重新取景')
  await dialog.getByText('确认上传').click()
  await expect(dialog).toBeHidden()
  const after=await photos()
  expect(after).toHaveLength(1)
  expect(after[0].photoId).not.toBe(before[0].photoId)
  await checkWidth(page)
})
