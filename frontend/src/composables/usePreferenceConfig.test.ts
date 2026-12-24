import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getPreferenceConfig, savePreferenceConfig, resetPreferenceConfig } = vi.hoisted(() => ({
  getPreferenceConfig: vi.fn(),
  savePreferenceConfig: vi.fn(),
  resetPreferenceConfig: vi.fn(),
}))

vi.mock('@/api/preference', () => ({
  getPreferenceConfig,
  savePreferenceConfig,
  resetPreferenceConfig,
}))

import { createDefaultPreferenceConfig, usePreferenceConfig } from './usePreferenceConfig'

describe('usePreferenceConfig', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('starts with the page defaults and restricts normal alerts to the app channel', () => {
    const config = createDefaultPreferenceConfig()
    expect(config.channelSettings.map(({ key, enabled }) => [key, enabled])).toEqual([
      ['app', true],
      ['wechat', true],
      ['sms', false],
      ['phone', false],
      ['email', false],
    ])
    expect(config.levelSettings.find(({ key }) => key === 'normal')?.channels).toEqual(['app'])
    expect(config.templateSettings).toHaveLength(13)
    expect(config.receiverList).toHaveLength(0)
  })

  it('maps configured DTO fields and honors intentionally empty silent periods', async () => {
    getPreferenceConfig.mockResolvedValue({
      data: {
        data: {
          channels: [
            { code: 'app', name: '', enable: false },
            { code: 'custom', name: '', enable: true },
          ],
          levelFilters: [{ code: 'normal', name: '', channels: ['sms'] }],
          scenes: [
            {
              name: '跌倒检测',
              enable: true,
              channels: ['app'],
              delayMin: null,
              silentMode: false,
            },
          ],
          silentPeriods: [],
          templates: [
            { scene: '跌倒检测', content: '' },
            { scene: '未知场景', content: '' },
          ],
        },
      },
    })
    const config = usePreferenceConfig()
    const initialReceivers = config.receiverList.value

    await config.loadConfig()

    expect(
      config.channelSettings.value
        .slice(0, 2)
        .map(({ key, name, enabled }) => [key, name, enabled]),
    ).toEqual([
      ['app', 'APP推送', false],
      ['custom', 'custom', true],
    ])
    expect(config.levelSettings.value[0].channels).toEqual([])
    expect(config.sceneSettings.value[0]).toMatchObject({
      key: 'fall',
      delayMinutes: 0,
      channels: ['app'],
    })
    expect(config.silentPeriods.value).toHaveLength(0)
    expect(config.templateSettings.value[0].template).toContain('{老人姓名}')
    expect(config.templateSettings.value[1].template).toBe('')
    expect(config.receiverList.value).toBe(initialReceivers)
  })

  it('keeps current settings when loading fails and does not show duplicate errors', async () => {
    getPreferenceConfig.mockRejectedValue(new Error('request failed'))
    const config = usePreferenceConfig()
    const channels = config.channelSettings.value

    await expect(config.loadConfig()).resolves.toBeUndefined()
    expect(config.channelSettings.value).toBe(channels)
  })

  it('serializes all six config sections to one save request and propagates save failure', async () => {
    savePreferenceConfig.mockResolvedValue({})
    const config = usePreferenceConfig()
    await config.saveAllSettings()

    expect(savePreferenceConfig).toHaveBeenCalledTimes(1)
    expect(savePreferenceConfig).toHaveBeenCalledWith(
      expect.objectContaining({
        channels: expect.arrayContaining([expect.objectContaining({ code: 'app', enable: true })]),
        levelFilters: expect.arrayContaining([
          expect.objectContaining({ code: 'normal', channels: ['app'] }),
        ]),
        receivers: [],
        scenes: expect.arrayContaining([
          expect.objectContaining({ name: '跌倒检测', delayMin: 0 }),
        ]),
        templates: expect.arrayContaining([
          expect.objectContaining({ scene: '跌倒检测', content: expect.any(String) }),
        ]),
        silentPeriods: expect.arrayContaining([
          expect.objectContaining({ start: '12:00', name: '午休时段' }),
        ]),
      }),
    )

    savePreferenceConfig.mockRejectedValueOnce(new Error('save failed'))
    await expect(config.saveAllSettings()).rejects.toThrow('save failed')
    expect(config.receiverList.value).toHaveLength(0)
  })

  it('persists defaults before replacing state and preserves receivers', async () => {
    const config = usePreferenceConfig()
    const receivers = config.receiverList.value
    config.channelSettings.value[0].enabled = false
    config.levelSettings.value[0].channels = []
    config.sceneSettings.value[0].delayMinutes = 20
    config.templateSettings.value[0].template = 'custom'
    config.silentPeriods.value = []

    resetPreferenceConfig.mockRejectedValueOnce(new Error('failed'))
    await expect(config.resetToDefaults()).rejects.toThrow('failed')
    expect(config.templateSettings.value[0].template).toBe('custom')
    await config.resetToDefaults()

    expect(config.channelSettings.value[0].enabled).toBe(true)
    expect(config.levelSettings.value[0].channels).toEqual([
      'app',
      'wechat',
      'sms',
      'phone',
      'email',
    ])
    expect(config.sceneSettings.value[0].delayMinutes).toBe(0)
    expect(config.templateSettings.value[0].template).toContain('{老人姓名}')
    expect(config.silentPeriods.value).toHaveLength(2)
    expect(config.receiverList.value).toBe(receivers)
    expect(resetPreferenceConfig).toHaveBeenCalledTimes(2)
  })
})

it('识别历史通知等级、场景名及大写渠道，保留旧版联系人', async () => {
  getPreferenceConfig.mockResolvedValueOnce({
    data: {
      data: {
        channels: [{ code: 'APP', enable: true }],
        levelFilters: [
          { code: 'CRITICAL', channels: ['APP', 'SMS'] },
          { code: 'HIGH', channels: ['APP'] },
        ],
        scenes: [{ name: '跌倒告警', channels: ['APP'], enable: true }],
        templates: [{ scene: '跌倒告警', content: '{elderName}发生跌倒' }],
        receivers: [{ enderName: '测试用户', familyName: '家人' }],
      },
    },
  })
  const config = usePreferenceConfig()
  await config.loadConfig()
  expect(config.levelSettings.value.map((row) => row.key)).toEqual([
    'urgent',
    'important',
    'normal',
  ])
  expect(config.sceneSettings.value[0]).toMatchObject({
    key: 'fall',
    scene: '跌倒检测',
    channels: ['app'],
  })
  expect(config.templateSettings.value[0]).toMatchObject({
    scene: '跌倒检测',
    template: '{elderName}发生跌倒',
  })
  expect(config.receiverList.value[0].elderName).toBe('测试用户')
})
