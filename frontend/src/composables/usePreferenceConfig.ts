import { ref } from 'vue'
import { getPreferenceConfig, savePreferenceConfig, resetPreferenceConfig } from '@/api/preference'

const defaultTemplates: Record<string, string> = {
  跌倒检测: '【朝夕护行】{老人姓名}于{时间}在{位置}发生疑似跌倒，请立即确认。{建议措施}',
  SOS紧急呼叫: '【朝夕护行】{老人姓名}于{时间}在{位置}发起紧急呼叫，请立即响应。',
  心率异常: '{老人姓名}出现心率异常告警，请核实。{建议措施}',
  血压异常: '{老人姓名}出现血压异常告警，请核实。{建议措施}',
  设备离线: '{老人姓名}的设备已离线，请检查。',
  睡眠质量差: '{老人姓名}出现睡眠异常告警，请核实。',
  步态异常: '{老人姓名}出现步态异常告警，请核实。',
  回访提醒: '{内容}',
  告警处置: '{内容}',
  上门服务: '{内容}',
  风险复核: '{内容}',
  聊天消息: '{内容}',
  排班审批: '{内容}',
}

const channelMeta: Record<string, any> = {
  app: { name: 'APP推送', desc: '测试投递至当前账号站内信', icon: 'Iphone', color: '#409eff' },
  wechat: {
    name: '微信推送',
    desc: '微信推送（无网关时模拟）',
    icon: 'ChatDotSquare',
    color: '#67c23a',
  },
  sms: { name: '短信推送', desc: '短信推送（无网关时模拟）', icon: 'Message', color: '#e6a23c' },
  phone: {
    name: '电话语音',
    desc: '电话语音播报（无网关时模拟）',
    icon: 'Phone',
    color: '#f56c6c',
  },
  email: { name: '邮件推送', desc: '邮件推送（无网关时模拟）', icon: 'Monitor', color: '#909399' },
}
const levelMeta: Record<string, any> = {
  urgent: { label: '紧急告警', desc: '按所选渠道即时推送', tagType: 'danger' },
  important: { label: '重要告警', desc: '指定渠道推送', tagType: 'warning' },
  normal: { label: '普通告警', desc: '仅APP推送', tagType: 'info' },
}
const sceneKeyMap: Record<string, string> = {
  跌倒检测: 'fall',
  SOS紧急呼叫: 'sos',
  心率异常: 'heart',
  血压异常: 'blood',
  设备离线: 'offline',
  活动量异常: 'activity',
  睡眠质量差: 'sleep',
  定期健康报告: 'report',
}

export function createDefaultPreferenceConfig() {
  return {
    channelSettings: [
      {
        key: 'app',
        name: 'APP推送',
        desc: '测试投递至当前账号站内信',
        icon: 'Iphone',
        color: '#409eff',
        enabled: true,
      },
      {
        key: 'wechat',
        name: '微信推送',
        desc: '微信推送（无网关时模拟）',
        icon: 'ChatDotSquare',
        color: '#67c23a',
        enabled: true,
      },
      {
        key: 'sms',
        name: '短信推送',
        desc: '短信推送（无网关时模拟）',
        icon: 'Message',
        color: '#e6a23c',
        enabled: false,
      },
      {
        key: 'phone',
        name: '电话语音',
        desc: '电话语音播报（无网关时模拟）',
        icon: 'Phone',
        color: '#f56c6c',
        enabled: false,
      },
      {
        key: 'email',
        name: '邮件推送',
        desc: '邮件推送（无网关时模拟）',
        icon: 'Monitor',
        color: '#909399',
        enabled: false,
      },
    ],
    levelSettings: [
      {
        key: 'urgent',
        label: '紧急告警',
        desc: '按所选渠道即时推送',
        tagType: 'danger',
        channels: ['app', 'wechat', 'sms', 'phone', 'email'],
      },
      {
        key: 'important',
        label: '重要告警',
        desc: '指定渠道推送',
        tagType: 'warning',
        channels: ['app', 'wechat', 'sms'],
      },
      { key: 'normal', label: '普通告警', desc: '仅APP推送', tagType: 'info', channels: ['app'] },
    ],
    sceneSettings: [
      {
        scene: '跌倒检测',
        enabled: true,
        channels: ['app', 'wechat', 'sms'],
        delayMinutes: 0,
        silentMode: false,
        key: 'fall',
      },
      {
        scene: 'SOS紧急呼叫',
        enabled: true,
        channels: ['app', 'wechat', 'sms', 'phone'],
        delayMinutes: 0,
        silentMode: false,
        key: 'sos',
      },
      {
        scene: '心率异常',
        enabled: true,
        channels: ['app', 'wechat'],
        delayMinutes: 3,
        silentMode: false,
        key: 'heart',
      },
      {
        scene: '血压异常',
        enabled: true,
        channels: ['app', 'wechat'],
        delayMinutes: 5,
        silentMode: false,
        key: 'blood',
      },
      {
        scene: '设备离线',
        enabled: true,
        channels: ['app'],
        delayMinutes: 10,
        silentMode: true,
        key: 'offline',
      },
      {
        scene: '睡眠质量差',
        enabled: true,
        channels: ['app'],
        delayMinutes: 30,
        silentMode: true,
        key: 'sleep',
      },
      ...['步态异常', '回访提醒', '告警处置', '上门服务', '风险复核', '聊天消息', '排班审批'].map(
        (scene) => ({
          scene,
          enabled: true,
          channels: ['app'],
          delayMinutes: 0,
          silentMode: false,
          key: scene,
        }),
      ),
    ],
    silentPeriods: [
      { start: '12:00', end: '14:00', label: '午休时段' },
      { start: '22:00', end: '06:00', label: '夜间时段' },
    ],
    templateSettings: Object.entries(defaultTemplates).map(([scene, template]) => ({
      scene,
      template,
    })),
    receiverList: [] as Array<{
      elderName: string
      supervisorName: string
      supervisorPhone: string
      familyName: string
      familyPhone: string
      backupName: string
      backupPhone: string
    }>,
  }
}

export function usePreferenceConfig() {
  const defaults = createDefaultPreferenceConfig()
  const channelSettings = ref(defaults.channelSettings)
  const levelSettings = ref(defaults.levelSettings)
  const sceneSettings = ref(defaults.sceneSettings)
  const silentPeriods = ref(defaults.silentPeriods)
  const templateSettings = ref(defaults.templateSettings)
  const receiverList = ref(defaults.receiverList)

  async function loadConfig() {
    try {
      const res = await getPreferenceConfig()
      const data = res.data.data
      if (!data) return
      const levelAliases: Record<string, string> = {
        CRITICAL: 'urgent',
        HIGH: 'important',
        MEDIUM: 'important',
        LOW: 'normal',
      }
      const aliases: Record<string, string> = {
        跌倒告警: '跌倒检测',
        FALL: '跌倒检测',
        FALL_DETECT: '跌倒检测',
        SOS: 'SOS紧急呼叫',
        EMERGENCY: 'SOS紧急呼叫',
        FALL_DELECT: '跌倒检测',
        FALL_ALERT: '跌倒检测',
        HEART_RATE: '心率异常',
        BLOOD_PRESSURE: '血压异常',
        SOS_CLALL: 'SOS紧急呼叫',
        SOS_CALL: 'SOS紧急呼叫',
        DEVICE_OFFLINE: '设备离线',
        HEART_RATE_ABNORMAL: '心率异常',
        BP_ABNORMAL: '血压异常',
        POOR_SLEEP: '睡眠质量差',
        ABNORMAL_GAIT: '步态异常',
        FOLLOW: '回访提醒',
        FOLLOW_UP: '回访提醒',
      }
      const sceneName = (name: string) =>
        aliases[name.toUpperCase()] ||
        Object.keys(sceneKeyMap).find((key) => sceneKeyMap[key] === name.toLowerCase()) ||
        name
      for (const c of data.channels || []) c.code = c.code.toLowerCase()
      for (const l of data.levelFilters || []) {
        l.code = levelAliases[l.code] || l.code.toLowerCase()
        l.channels = (l.channels || [])
          .map((code) => code.toLowerCase())
          .filter((c) => l.code !== 'normal' || c === 'app')
      }
      for (const scene of data.scenes || []) {
        scene.name = sceneName(scene.name)
        scene.channels = (scene.channels || [])
          .map((code) => code.toLowerCase())
          .filter((c) => !['聊天消息', '排班审批'].includes(scene.name) || c === 'app')
      }
      for (const item of data.templates || []) item.scene = sceneName(item.scene)
      if (Array.isArray(data.channels) && data.channels.length > 0) {
        channelSettings.value = data.channels.map((c) => ({
          key: c.code,
          name: c.name || channelMeta[c.code]?.name || c.code,
          desc: channelMeta[c.code]?.desc || '',
          icon: channelMeta[c.code]?.icon || 'Iphone',
          color: channelMeta[c.code]?.color || '#409eff',
          enabled: !!c.enable,
        }))
      }
      if (Array.isArray(data.levelFilters) && data.levelFilters.length > 0) {
        levelSettings.value = data.levelFilters.map((f) => ({
          key: f.code,
          label: f.name || levelMeta[f.code]?.label || f.code,
          desc: levelMeta[f.code]?.desc || '',
          tagType: levelMeta[f.code]?.tagType || 'info',
          channels: f.channels || [],
        }))
      }
      if (Array.isArray(data.scenes) && data.scenes.length > 0) {
        sceneSettings.value = data.scenes.map((s) => ({
          scene: s.name,
          enabled: !!s.enable,
          channels: s.channels || [],
          delayMinutes:
            s.delayMin ??
            defaults.sceneSettings.find((item) => item.scene === s.name)?.delayMinutes ??
            0,
          silentMode:
            s.silentMode ??
            defaults.sceneSettings.find((item) => item.scene === s.name)?.silentMode ??
            false,
          key: sceneKeyMap[s.name] || s.name,
        }))
      }
      if (Array.isArray(data.silentPeriods)) {
        silentPeriods.value = data.silentPeriods.map((p) => ({
          start: p.start,
          end: p.end,
          label: p.name || '',
        }))
      }
      if (Array.isArray(data.templates) && data.templates.length > 0) {
        templateSettings.value = data.templates.map((t) => ({
          scene: t.scene,
          template: t.content || defaultTemplates[t.scene] || '',
        }))
      }
      // Legacy settings can omit new scenes and channels. Keep omitted channels disabled.
      for (const c of defaults.channelSettings)
        if (!channelSettings.value.some((x) => x.key === c.key))
          channelSettings.value.push({ ...c, enabled: false })
      for (const level of defaults.levelSettings)
        if (!levelSettings.value.some((x) => x.key === level.key)) levelSettings.value.push(level)
      for (const scene of defaults.sceneSettings)
        if (!sceneSettings.value.some((x) => x.scene === scene.scene))
          sceneSettings.value.push(scene)
      for (const t of defaults.templateSettings)
        if (!templateSettings.value.some((x) => x.scene === t.scene)) templateSettings.value.push(t)
      if (Array.isArray(data.receivers)) {
        receiverList.value = data.receivers.map((r) => ({
          elderName: r.elderName ?? r.enderName ?? '',
          supervisorName: r.managerName || '',
          supervisorPhone: r.managerPhone || '',
          familyName: r.familyName || '',
          familyPhone: r.familyPhone || '',
          backupName: r.backupName || '',
          backupPhone: r.backupPhone || '',
        }))
      }
    } catch {
      // 请求失败由响应拦截器提示，保留当前配置。
    }
  }

  async function saveAllSettings() {
    const payload = {
      channels: channelSettings.value.map((c) => ({
        code: c.key,
        name: c.name,
        enable: c.enabled,
      })),
      levelFilters: levelSettings.value.map((l) => ({
        code: l.key,
        name: l.label,
        channels: l.channels,
      })),
      receivers: receiverList.value.map((r) => ({
        enderName: r.elderName,
        managerName: r.supervisorName,
        managerPhone: r.supervisorPhone,
        familyName: r.familyName,
        familyPhone: r.familyPhone,
        backupName: r.backupName || '',
        backupPhone: r.backupPhone || '',
      })),
      scenes: sceneSettings.value.map((s) => ({
        name: s.scene,
        enable: s.enabled,
        channels: s.channels,
        delayMin: s.delayMinutes,
        silentMode: s.silentMode,
      })),
      templates: templateSettings.value.map((t) => ({ scene: t.scene, content: t.template })),
      silentPeriods: silentPeriods.value.map((p) => ({
        start: p.start,
        end: p.end,
        name: p.label,
      })),
    }
    await savePreferenceConfig(payload)
  }

  async function resetToDefaults() {
    // 单独构造默认值，保存成功再替换当前编辑状态，保留实际联系人。
    const fresh = usePreferenceConfig()
    fresh.receiverList.value = receiverList.value
    await resetPreferenceConfig()
    channelSettings.value = fresh.channelSettings.value
    levelSettings.value = fresh.levelSettings.value
    sceneSettings.value = fresh.sceneSettings.value
    templateSettings.value = fresh.templateSettings.value
    silentPeriods.value = fresh.silentPeriods.value
  }

  return {
    channelSettings,
    levelSettings,
    sceneSettings,
    silentPeriods,
    templateSettings,
    receiverList,
    loadConfig,
    saveAllSettings,
    resetToDefaults,
    defaultTemplates,
  }
}
