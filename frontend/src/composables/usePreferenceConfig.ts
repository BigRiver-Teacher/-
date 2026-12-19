import { ref } from 'vue'
import { getPreferenceConfig, savePreferenceConfig } from '@/api/preference'

const defaultTemplates = {
  跌倒检测: '【朝夕护行】{老人姓名}于{时间}在{位置}发生跌倒，请立即确认。建议措施：{建议措施}',
  SOS紧急呼叫: '【朝夕护行】紧急！{老人姓名}于{时间}在{位置}按下SOS紧急按钮，请立即响应！',
  心率异常: '【朝夕护行】{老人姓名}心率持续偏高，当前值{心率值}，已超出正常范围。建议措施：{建议措施}',
  血压异常: '【朝夕护行】{老人姓名}血压偏高，收缩压{收缩压}，舒张压{舒张压}。建议措施：{建议措施}',
  设备离线: '【朝夕护行】{老人姓名}的智能设备已离线超过{离线时长}，请检查设备状态。',
  活动量异常: '【朝夕护行】{老人姓名}过去{时间范围}活动量极低，建议措施：{建议措施}',
  睡眠质量差: '【朝夕护行】{老人姓名}夜间睡眠质量较差，深睡时长不足{深睡时长}。建议措施：{建议措施}',
  定期健康报告: '【朝夕护行】{老人姓名}的{报告周期}健康报告已生成，请登录系统查看完整数据。',
}

const channelMeta: Record<string, any> = {
  app: { name: 'APP推送', desc: '通过手机APP推送通知', icon: 'Iphone', color: '#409eff' },
  wechat: { name: '微信推送', desc: '通过微信公众号/小程序推送', icon: 'ChatDotSquare', color: '#67c23a' },
  sms: { name: '短信推送', desc: '通过短信发送通知', icon: 'Message', color: '#e6a23c' },
  phone: { name: '电话语音', desc: '通过电话语音播报通知', icon: 'Phone', color: '#f56c6c' },
  email: { name: '邮件推送', desc: '通过邮件发送通知', icon: 'Monitor', color: '#909399' },
}
const levelMeta: Record<string, any> = {
  urgent: { label: '紧急告警', desc: '全部渠道推送', tagType: 'danger' },
  important: { label: '重要告警', desc: '指定渠道推送', tagType: 'warning' },
  normal: { label: '普通告警', desc: '仅APP推送', tagType: 'info' },
}
const sceneKeyMap: Record<string, string> = {
  跌倒检测: 'fall', SOS紧急呼叫: 'sos', 心率异常: 'heart', 血压异常: 'blood',
  设备离线: 'offline', 活动量异常: 'activity', 睡眠质量差: 'sleep', 定期健康报告: 'report',
}

export function createDefaultPreferenceConfig() {
  return {
    channelSettings: [
      { key: 'app', name: 'APP推送', desc: '通过手机APP推送通知', icon: 'Iphone', color: '#409eff', enabled: true },
      { key: 'wechat', name: '微信推送', desc: '通过微信公众号/小程序推送', icon: 'ChatDotSquare', color: '#67c23a', enabled: true },
      { key: 'sms', name: '短信推送', desc: '通过短信发送通知', icon: 'Message', color: '#e6a23c', enabled: false },
      { key: 'phone', name: '电话语音', desc: '通过电话语音播报通知', icon: 'Phone', color: '#f56c6c', enabled: false },
      { key: 'email', name: '邮件推送', desc: '通过邮件发送通知', icon: 'Monitor', color: '#909399', enabled: false },
    ],
    levelSettings: [
      { key: 'urgent', label: '紧急告警', desc: '全部渠道推送', tagType: 'danger', channels: ['app', 'wechat', 'sms', 'phone', 'email'] },
      { key: 'important', label: '重要告警', desc: '指定渠道推送', tagType: 'warning', channels: ['app', 'wechat', 'sms'] },
      { key: 'normal', label: '普通告警', desc: '仅APP推送', tagType: 'info', channels: ['app'] },
    ],
    sceneSettings: [
      { scene: '跌倒检测', enabled: true, channels: ['app', 'wechat', 'sms'], delayMinutes: 0, silentMode: false, key: 'fall' },
      { scene: 'SOS紧急呼叫', enabled: true, channels: ['app', 'wechat', 'sms', 'phone'], delayMinutes: 0, silentMode: false, key: 'sos' },
      { scene: '心率异常', enabled: true, channels: ['app', 'wechat'], delayMinutes: 3, silentMode: false, key: 'heart' },
      { scene: '血压异常', enabled: true, channels: ['app', 'wechat'], delayMinutes: 5, silentMode: false, key: 'blood' },
      { scene: '设备离线', enabled: true, channels: ['app'], delayMinutes: 10, silentMode: true, key: 'offline' },
      { scene: '活动量异常', enabled: true, channels: ['app'], delayMinutes: 15, silentMode: true, key: 'activity' },
      { scene: '睡眠质量差', enabled: true, channels: ['app'], delayMinutes: 30, silentMode: true, key: 'sleep' },
      { scene: '定期健康报告', enabled: true, channels: ['email'], delayMinutes: 60, silentMode: true, key: 'report' },
    ],
    silentPeriods: [
      { start: '12:00', end: '14:00', label: '午休时段' },
      { start: '22:00', end: '06:00', label: '夜间时段' },
    ],
    templateSettings: Object.entries(defaultTemplates).map(([scene, template]) => ({ scene, template })),
    receiverList: [
      { elderName: '张桂花', supervisorName: '王主管', supervisorPhone: '138****0001', familyName: '张先生', familyPhone: '138****1234', backupName: '张女士', backupPhone: '139****5678' },
      { elderName: '李建国', supervisorName: '王主管', supervisorPhone: '138****0001', familyName: '李女士', familyPhone: '139****5678', backupName: '', backupPhone: '' },
      { elderName: '王秀英', supervisorName: '王主管', supervisorPhone: '138****0001', familyName: '王先生', familyPhone: '137****9012', backupName: '王女士', backupPhone: '136****3456' },
      { elderName: '刘德明', supervisorName: '王主管', supervisorPhone: '138****0001', familyName: '刘女士', familyPhone: '136****3456', backupName: '', backupPhone: '' },
      { elderName: '陈素芬', supervisorName: '王主管', supervisorPhone: '138****0001', familyName: '陈先生', familyPhone: '135****7890', backupName: '陈女士', backupPhone: '134****5678' },
    ],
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
      if (Array.isArray(data.channels) && data.channels.length > 0) {
        channelSettings.value = data.channels.map((c) => ({
          key: c.code, name: c.name || channelMeta[c.code]?.name || c.code,
          desc: channelMeta[c.code]?.desc || '', icon: channelMeta[c.code]?.icon || 'Iphone',
          color: channelMeta[c.code]?.color || '#409eff', enabled: !!c.enable,
        }))
      }
      if (Array.isArray(data.levelFilters) && data.levelFilters.length > 0) {
        levelSettings.value = data.levelFilters.map((f) => ({
          key: f.code, label: f.name || levelMeta[f.code]?.label || f.code,
          desc: levelMeta[f.code]?.desc || '', tagType: levelMeta[f.code]?.tagType || 'info',
          channels: f.channels || [],
        }))
      }
      if (Array.isArray(data.scenes) && data.scenes.length > 0) {
        sceneSettings.value = data.scenes.map((s) => ({
          scene: s.name, enabled: !!s.enable, channels: s.channels || [],
          delayMinutes: s.delayMin ?? 0, silentMode: !!s.silentMode, key: sceneKeyMap[s.name] || s.name,
        }))
      }
      if (Array.isArray(data.silentPeriods) && data.silentPeriods.length > 0) {
        silentPeriods.value = data.silentPeriods.map((p) => ({ start: p.start, end: p.end, label: p.name || '' }))
      }
      if (Array.isArray(data.templates) && data.templates.length > 0) {
        templateSettings.value = data.templates.map((t) => ({ scene: t.scene, template: t.content || defaultTemplates[t.scene] || '' }))
      }
      if (Array.isArray(data.receivers) && data.receivers.length > 0) {
        receiverList.value = data.receivers.map((r) => ({
          elderName: r.elderName ?? r.enderName ?? '', supervisorName: r.managerName || '',
          supervisorPhone: r.managerPhone || '', familyName: r.familyName || '', familyPhone: r.familyPhone || '',
          backupName: r.backupName || '', backupPhone: r.backupPhone || '',
        }))
      }
    } catch {
      // 请求失败由响应拦截器提示，保留当前配置。
    }
  }

  async function saveAllSettings() {
    const payload = {
      channels: channelSettings.value.map((c) => ({ code: c.key, name: c.name, enable: c.enabled })),
      levelFilters: levelSettings.value.map((l) => ({ code: l.key, name: l.label, channels: l.channels })),
      receivers: receiverList.value.map((r) => ({
        enderName: r.elderName, managerName: r.supervisorName, managerPhone: r.supervisorPhone,
        familyName: r.familyName, familyPhone: r.familyPhone, backupName: r.backupName || '', backupPhone: r.backupPhone || '',
      })),
      scenes: sceneSettings.value.map((s) => ({
        name: s.scene, enable: s.enabled, channels: s.channels, delayMin: s.delayMinutes, silentMode: s.silentMode,
      })),
      templates: templateSettings.value.map((t) => ({ scene: t.scene, content: t.template })),
      silentPeriods: silentPeriods.value.map((p) => ({ start: p.start, end: p.end, name: p.label })),
    }
    await savePreferenceConfig(payload)
  }

  function resetToDefaults() {
    channelSettings.value.forEach((item) => {
      const enabled = { app: true, wechat: true, sms: false, phone: false, email: false }
      item.enabled = enabled[item.key] || false
    })
    levelSettings.value.forEach((item) => {
      const channels = { urgent: ['app', 'wechat', 'sms', 'phone', 'email'], important: ['app', 'wechat', 'sms'], normal: ['app'] }
      item.channels = channels[item.key] || ['app']
    })
    sceneSettings.value.forEach((item) => {
      const sceneDefaults = {
        fall: { channels: ['app', 'wechat', 'sms'], delay: 0, silent: false },
        sos: { channels: ['app', 'wechat', 'sms', 'phone'], delay: 0, silent: false },
        heart: { channels: ['app', 'wechat'], delay: 3, silent: false },
        blood: { channels: ['app', 'wechat'], delay: 5, silent: false },
        offline: { channels: ['app'], delay: 10, silent: true },
        activity: { channels: ['app'], delay: 15, silent: true },
        sleep: { channels: ['app'], delay: 30, silent: true },
        report: { channels: ['email'], delay: 60, silent: true },
      }
      const config = sceneDefaults[item.key]
      if (config) {
        item.channels = config.channels
        item.delayMinutes = config.delay
        item.silentMode = config.silent
        item.enabled = true
      }
    })
    templateSettings.value.forEach((item) => { item.template = defaultTemplates[item.scene] || '' })
    silentPeriods.value = [
      { start: '12:00', end: '14:00', label: '午休时段' },
      { start: '22:00', end: '06:00', label: '夜间时段' },
    ]
  }

  return { channelSettings, levelSettings, sceneSettings, silentPeriods, templateSettings, receiverList, loadConfig, saveAllSettings, resetToDefaults, defaultTemplates }
}
