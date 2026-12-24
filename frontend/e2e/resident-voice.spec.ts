import { chromium, expect, test } from '@playwright/test'

test('小夕从合成麦克风音轨唤醒、识别并取得真实业务回执', async () => {
  const wav = process.env.CARE_VOICE_TEST_WAV
  test.skip(!wav || process.env.CARE_RESIDENT_E2E !== '1', '需要隔离库和本地语音服务')
  const base = process.env.FRONTEND_URL!
  const browser = await chromium.launch({
    channel: 'chrome',
    args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream',
      '--autoplay-policy=user-gesture-required', '--use-file-for-fake-audio-capture=' + wav],
  })
  try {
    const context = await browser.newContext({ permissions: ['microphone'], viewport: { width: 390, height: 844 } })
    const login = await context.request.post(base + '/api/auth/login', { data: { phone: '13999910009', password: '123456' } })
    const { data } = await login.json()
    expect(data.userInfo.role).toBe('resident')
    await context.addInitScript(({ token }) => {
      localStorage.setItem('token', token)
      localStorage.setItem('role', 'resident')
      const bytesByUrl = new WeakMap<ArrayBuffer, string>()
      const decoded = new WeakMap<AudioBuffer, string>()
      const proof = { started: [] as string[], ended: [] as string[], gesture: false, closed: 0 }
      Object.defineProperty(window, 'testPlayedVoice', {value: proof})
      const fetchOriginal = window.fetch
      window.fetch = async function (input, options) {
        const response = await fetchOriginal.call(window, input, options)
        if (typeof input === 'string' && input.includes('xiaoxi-')) {
          const arrayBuffer = response.arrayBuffer.bind(response)
          response.arrayBuffer = async () => {
            const bytes = await arrayBuffer()
            bytesByUrl.set(bytes, input)
            return bytes
          }
        }
        return response
      }
      const decode = AudioContext.prototype.decodeAudioData
      AudioContext.prototype.decodeAudioData = function (bytes, ...args) {
        return decode.call(this, bytes, ...args).then(buffer => {
          const url = bytesByUrl.get(bytes)
          if (url) decoded.set(buffer, url)
          return buffer
        })
      }
      const resume = AudioContext.prototype.resume
      AudioContext.prototype.resume = function () {
        proof.gesture ||= navigator.userActivation.isActive
        return resume.call(this)
      }
      const close = AudioContext.prototype.close
      AudioContext.prototype.close = function () {
        return close.call(this).then(() => { proof.closed++ })
      }
      const start = AudioBufferSourceNode.prototype.start
      AudioBufferSourceNode.prototype.start = function (...args) {
        start.apply(this, args)
        const url = this.buffer && decoded.get(this.buffer)
        if (url && this.context.state === 'running') {
          proof.started.push(url)
          this.addEventListener('ended', () => { proof.ended.push(url) }, { once: true })
        }
      }
    }, { token: data.token })
    const page = await context.newPage()
    await page.goto(base + '/resident')
    await page.getByRole('button', { name:'小夕', exact:true }).click()
    const panel = page.getByRole('region', {name:'小夕本地语音'})
    const submitted = page.waitForResponse(r => r.request().method() === 'POST' && r.url().endsWith('/api/resident/voice'))
    await panel.getByRole('button', {name:'开启前台守护'}).click()
    await expect(panel.getByRole('status')).toContainText('等待“小夕小夕”')
    await expect(panel.getByRole('status')).toContainText('我在，请您说', {timeout:15000})
    await expect(panel.getByRole('status')).toContainText('平台已收到语音求助', {timeout:18000})
    await expect(panel.getByText(/听到的是.*摔倒/)).toBeVisible()
    const { data: receipt } = await (await submitted).json()
    expect(receipt.alertId).toBeTruthy()
    const proof = () => page.evaluate(() => (window as unknown as {
      testPlayedVoice: { started: string[]; ended: string[]; gesture: boolean; closed: number }
    }).testPlayedVoice)
    await expect.poll(async () => (await proof()).ended).toEqual(expect.arrayContaining([expect.stringContaining('xiaoxi-prompt'), expect.stringContaining('xiaoxi-receipt')]))
    expect((await proof()).gesture).toBe(true)
    const worker = await context.request.post(base + '/api/auth/login', {data:{phone:'13999910003',password:'123456'}})
    const { data: caregiver } = await worker.json()
    const accepted = await context.request.post(base + '/api/alert/' + receipt.alertId + '/workflow', {
      headers:{Authorization:'Bearer '+caregiver.token},data:{action:'ACCEPT',etaMinutes:8},
    })
    expect((await accepted.json()).code).toBe(200)
    await expect(page.getByText('接单人 E2E 陪护')).toBeVisible()
    await expect.poll(async () => (await proof()).ended.filter(url=>url.includes('xiaoxi-dispatch')).length).toBe(1)
    await context.setOffline(true)
    await expect(panel.getByRole('status')).toContainText('语音守护停止')
    await expect.poll(async () => (await proof()).closed).toBeGreaterThanOrEqual(2)
    await context.setOffline(false)
    await page.evaluate(() => {
      Object.defineProperty(navigator.mediaDevices, 'getUserMedia', {
        value: () => Promise.reject(new DOMException('fixture','NotAllowedError')),
      })
    })
    await panel.getByRole('button', {name:'开启前台守护'}).click()
    await expect(panel.getByRole('status')).toContainText('检查麦克风权限')
  } finally {
    await browser.close()
  }
})

test('提示音解码失败后可手动播放，停止会取消正在播放的提示', async ({ browser }) => {
  test.skip(process.env.CARE_RESIDENT_E2E !== '1', '需要隔离库和本地语音服务')
  const base = process.env.FRONTEND_URL!
  const context = await browser.newContext({ permissions: ['microphone'] })
  try {
    const page = await context.newPage()
    const login = await context.request.post(base + '/api/auth/login', {
      data: { phone: '13999910009', password: '123456' },
    })
    const { data } = await login.json()
    await page.addInitScript(token => {
      localStorage.setItem('token', token)
      localStorage.setItem('role', 'resident')
      Object.defineProperty(navigator.mediaDevices, 'getUserMedia', {
        value: () => {
          const mic = new AudioContext()
          const output = mic.createMediaStreamDestination()
          const tone = mic.createOscillator()
          tone.connect(output)
          tone.start()
          return Promise.resolve(output.stream)
        },
      })
      AudioContext.prototype.decodeAudioData = () => Promise.reject(new Error('fixture decode failure'))
    }, data.token)
    await page.route('**/resident/voice/audio/wake', route => route.fulfill({json: {code: 200, data: {woke: true}}}))
    await page.goto(base + '/resident')
    await page.getByRole('button', { name: '小夕', exact: true }).click()
    const panel = page.getByRole('region', { name: '小夕本地语音' })
    await panel.getByRole('button', { name: '开启前台守护' }).click()
    await expect(panel.getByText(/提示音暂时无法自动播放/)).toBeVisible({ timeout: 15000 })
    await page.evaluate(() => {
      const play = HTMLMediaElement.prototype.play
      HTMLMediaElement.prototype.play = function () {
        Object.defineProperty(window, 'xiaoxiManualAudio', {value: this})
        return play.call(this)
      }
    })
    await panel.getByRole('button', { name: '手动播放提示' }).click()
    const audio = () => page.evaluate(() => {
      const element = (window as unknown as {xiaoxiManualAudio?: HTMLAudioElement}).xiaoxiManualAudio
      return element && { paused: element.paused, source: element.getAttribute('src'), time: element.currentTime }
    })
    await expect.poll(async () => (await audio())?.time || 0).toBeGreaterThan(0)
    await panel.getByRole('button', { name: '停止', exact: true }).click()
    await expect(panel.getByRole('status')).toContainText('守护已停止')
    await expect.poll(audio).toMatchObject({paused: true, source: null})
  } finally {
    await context.close()
  }
})
