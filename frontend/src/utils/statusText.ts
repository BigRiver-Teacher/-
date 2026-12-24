/**
 * 固定字段文案统一映射 —— 界面上只允许出现中文，不允许出现英文枚举值。
 *
 * 后端枚举在库里同时存在三种形态：
 *   1) 枚举名大写（MALE / RECOVERING / PENDING）
 *   2) 编码小写（male / recovering / pending，部分还有源码拼写错误）
 *   3) 中文历史数据（男 / 恢复中 / 待处理）
 * 每种都必须在字典里登记，查表统一 toUpperCase，保证三种形态都能命中。
 * 未知编码兜底为「其他」，绝不把英文原值抛给用户。
 */

/** [中文文案, 所有需要映射到该文案的别名] */
type DictEntry = [string, string[]]

function makeDict(entries: DictEntry[]): Record<string, string> {
  const dict: Record<string, string> = {}
  for (const [label, codes] of entries) {
    for (const code of codes) dict[code.toUpperCase()] = label
    dict[label] = label // 中文历史数据直通，toUpperCase 对中文无影响
  }
  return dict
}

export type StatusKind =
  // 通用业务枚举
  | 'role'
  | 'gender'
  | 'userStatus'
  | 'caregiverStatus'
  | 'caregiverPosition'
  | 'expertTitle'
  | 'expertStatus'
  // 预警 / 告警
  | 'alertStatus'
  | 'alertType'
  | 'alertLevel'
  // 干预
  | 'interventionStatus'
  | 'interventionType'
  | 'interventionFrequency'
  | 'executeStatus'
  // 任务 / 日程
  | 'taskStatus'
  | 'taskType'
  | 'priority'
  | 'applyType'
  | 'applyStatus'
  // 空间 / 设备
  | 'spaceStatus'
  | 'occupyStatus'
  | 'inspectionResult'
  | 'inspectionType'
  | 'repairStatus'
  | 'deviceStatus'
  // 健康档案
  | 'recoverStatus'
  | 'evaluateResult'
  | 'severity'
  | 'healthNoteType'
  | 'noteFollowStatus'
  | 'residenceType'
  | 'relationStatus'
  | 'familyRelation'
  | 'serviceType'
  | 'reminderType'
  // 咨询 / 社区处理
  | 'consultStatus'
  | 'communityReview'
  | 'handleResult'
  // 系统
  | 'backupType'
  | 'backupStatus'
  | 'operateStatus'
  | 'operateType'
  | 'pushStatus'
  | 'pushChannel'
  | 'notificationScene'

const DICT: Record<StatusKind, Record<string, string>> = {
  role: makeDict([
    ['管理员', ['ADMIN', 'admin', '系统管理员']],
    ['工作人员', ['STAFF', 'staff']],
    ['社区主管', ['SUPERVISOR', 'supervisor', '主管']],
    ['专家', ['EXPERT', 'expert']],
    ['陪护员', ['CAREGIVER', 'caregiver']],
    ['老人', ['ELDER', 'elder']],
  ]),
  gender: makeDict([
    ['男', ['MALE', 'male']],
    ['女', ['FEMALE', 'female']],
  ]),
  userStatus: makeDict([
    ['启用', ['ACTIVE', 'active']],
    ['禁用', ['INACTIVE', 'inactive']],
  ]),
  caregiverStatus: makeDict([
    ['在职', ['ACTIVE', 'active', 'ON_JOB']],
    ['离职', ['INACTIVE', 'inactive', 'OFF_JOB']],
  ]),
  caregiverPosition: makeDict([
    ['陪护主管', ['CARE_SUPERVISOR', 'care_supervisor']],
    ['护理主管', ['NURSING_SUPERVISOR', 'nursing_supervisor']],
    ['高级陪护员', ['SENIOR_CAREGIVER', 'senior_caregiver']],
    ['陪护员', ['CAREGIVER', 'caregiver']],
    ['康复护理师', ['REHAB_NURSE', 'rehab_nurse']],
    ['心理辅导师', ['PSYCHO_COUNSELOR', 'psycho_counselor']],
  ]),
  expertTitle: makeDict([
    ['主任医师', ['CHIEF_PHYSICIAN', 'chief_physician']],
    ['副主任医师', ['DEPUTY_CHIEF', 'deputy_chief']],
    ['主治医师', ['ATTENDEE', 'attendee']],
    ['康复师', ['REHAB_THERAPIST', 'rehab_therapist']],
    ['教授', ['PROFESSOR', 'professor']],
  ]),
  expertStatus: makeDict([
    ['在线', ['ONLINE', 'online']],
    ['忙碌', ['BUSY', 'busy']],
    ['离线', ['OFFLINE', 'offline']],
    ['休假', ['LEAVE', 'leave']],
  ]),

  alertStatus: makeDict([
    ['待处理', ['PENDING', 'pending']],
    ['处理中', ['PROCESSING', 'processing']],
    ['已解决', ['RESOLVED', 'resolved']],
    ['已忽略', ['IGNORED', 'ignored']],
  ]),
  alertType: makeDict([
    ['跌倒检测', ['FALL', 'FALL_DETECT', 'fall_delect']],
    ['步态异常', ['ABNORMAL_GAIT', 'abnormal_gait', 'ACTIVITY_ANORMAL', 'activity_anormal']],
    ['设备离线', ['DEVICE_OFFLINE', 'device_offline']],
    ['心率异常', ['HEART_RATE_ABNORMAL', 'heart_rate_abnormal', 'HEART_RATE']],
    ['血压异常', ['BP_ABNORMAL', 'bp_abnormal', 'BLOOD_PRESSURE']],
    ['SOS紧急呼叫', ['SOS', 'SOS_CALL', 'sos_clall']],
    ['睡眠质量差', ['POOR_SLEEP', 'poor_sleep']],
    ['紧急求助', ['EMERGENCY', 'emergency']],
  ]),
  alertLevel: makeDict([
    ['紧急', ['URGENT', 'CRITICAL', 'HIGH']],
    ['重要', ['IMPORTANT', 'MEDIUM']],
    ['普通', ['NORMAL', 'LOW']],
    ['等级未知', ['UNKNOWN']],
  ]),

  interventionStatus: makeDict([
    ['草稿', ['DRAFT', 'draft']],
    ['待审核', ['PENDING', 'pending']],
    ['已通过', ['APPROVED', 'approved']],
    ['执行中', ['ONGOING', 'ongoing']],
    ['已暂停', ['PAUSED', 'paused']],
    ['已完成', ['COMPLETED', 'completed']],
    ['已终止', ['TERMINATED', 'terminated']],
  ]),
  interventionType: makeDict([
    ['跌倒预防', ['FALL_PREVENTION', 'fall_prevention']],
    ['认知训练', ['COGNITIVE_TRAINING', 'cognitive_training']],
    ['慢病管理', ['CHRONIC_DISEASE', 'chronic_disease']],
    ['康复训练', ['REHABILITATION', 'rehabilitation']],
    ['营养干预', ['NUTRITION', 'nutrition']],
    ['心理干预', ['PSYCHOLOGICAL', 'psychological']],
  ]),
  interventionFrequency: makeDict([
    ['每日', ['DAILY', 'daily']],
    ['每周三次', ['THREE_TIMES_WEEKLY', 'three_times_weekly']],
    ['每周两次', ['TWICE_WEEKLY', 'twice_weekly']],
    ['每周一次', ['WEEKLY', 'weekly']],
    ['每月一次', ['MONTHLY', 'monthly']],
  ]),
  executeStatus: makeDict([
    ['正常', ['NORMAL', 'normal']],
    ['部分执行', ['PART', 'part', 'PARTIAL', 'partial']],
    ['未执行', ['NOT_EXEC', 'not_exec', 'SKIPPED', 'skipped']],
    ['异常', ['ABNORMAL', 'abnormal']],
  ]),

  taskStatus: makeDict([
    ['待执行', ['PENDING', 'pending', 'PENGOING', 'penging']],
    ['执行中', ['PROCESSING', 'processing', 'PEROCESSING', 'perocessing']],
    ['已完成', ['COMPLETED', 'completed']],
    ['已取消', ['CANCELLED', 'cancelled']],
  ]),
  taskType: makeDict([
    ['健康检查', ['HEALTH_CHECK', 'health_check']],
    ['设备维修', ['DEVICE_REPAIR', 'device_repair']],
    ['环境巡检', ['ENV_INSPECT', 'env_inspect']],
    ['康复训练', ['REHAB_TRAINING', 'rehab_training']],
    ['用药提醒', ['MEDICATION', 'medication']],
    ['营养餐', ['NUTRITION', 'nutrition']],
    ['心理关怀', ['PSYCHOLOGY', 'psychology', 'PSYCHOLOGY_CARE', 'psychology_care']],
    ['日常巡视', ['DAILY_VISIT', 'daily_visit']],
    ['日程安排', ['SCHEDULE', 'schedule']],
    ['数据复核', ['DATA_REVIEW', 'data_review']],
  ]),
  priority: makeDict([
    ['紧急', ['URGENT', 'urgent']],
    ['重要', ['HIGH', 'high', 'IMPORTANT', 'important']],
    ['中等', ['MEDIUM', 'medium']],
    ['普通', ['NORMAL', 'normal']],
    ['低', ['LOW', 'low']],
  ]),
  applyType: makeDict([
    ['请假', ['LEAVE', 'leave']],
    ['换班', ['SHIFT', 'shift']],
    ['排班变更', ['SCHEDULE', 'schedule']],
  ]),
  applyStatus: makeDict([
    ['待审批', ['PENDING', 'pending']],
    ['已通过', ['APPROVED', 'approved']],
    ['已驳回', ['REJECTED', 'rejected']],
  ]),

  spaceStatus: makeDict([
    ['正常', ['NORMAL', 'normal']],
    ['正在装修', ['RENOVATING', 'renovating', '改造中']],
    ['正在维修', ['REPAIR', 'repair', '待维修']],
    ['停用', ['INACTIVE', 'inactive']],
  ]),
  occupyStatus: makeDict([
    ['已入住', ['OCCUPIED', 'occupied']],
    ['空闲', ['VACANT', 'vacant', '空置']],
    ['待维修', ['REPAIR', 'repair']],
  ]),
  inspectionResult: makeDict([
    ['合格', ['PASS', 'pass', 'QUALIFIED', 'qualified']],
    ['不合格', ['FAIL', 'fail', 'UNQUALIFIED', 'unqualified']],
    ['需整改', ['NEED_FIX', 'need_fix', 'NEED_RECTIFY', 'need_rectify']],
  ]),
  inspectionType: makeDict([
    ['日常巡查', ['DAILY', 'daily']],
    ['月度检查', ['MONTHLY', 'monthly']],
    ['例行检查', ['ROUTINE', 'routine']],
    ['专项检查', ['SPECIAL', 'special']],
    ['整改复查', ['REPAIR', 'repair']],
  ]),
  repairStatus: makeDict([
    ['待整改', ['PENDING', 'pending']],
    ['整改中', ['DOING', 'doing', 'IN_PROGRESS', 'in_progress']],
    ['已整改', ['DONE', 'done']],
    ['无需整改', ['NONE', 'none']],
  ]),
  deviceStatus: makeDict([
    ['在线', ['ONLINE', 'online']],
    ['离线', ['OFFLINE', 'offline']],
    ['故障', ['FAULT', 'fault']],
    ['低电量', ['LOW_BATTERY', 'low_battery']],
    ['待激活', ['PENDING', 'pending']],
    ['维修中', ['MAINTENANCE', 'maintenance']],
  ]),

  recoverStatus: makeDict([
    ['已恢复', ['RECOVERED', 'recovered']],
    ['恢复中', ['RECOVERING', 'recovering']],
    ['后遗症', ['SEQUELA', 'sequela']],
  ]),
  evaluateResult: makeDict([
    ['正常', ['NORMAL', 'normal']],
    ['异常', ['ABNORMAL', 'abnormal']],
    ['高风险', ['HIGH_RISK', 'high_risk']],
    ['临界', ['BORDERLINE', 'borderline']],
  ]),
  severity: makeDict([
    ['轻微', ['LIGHT', 'light', 'MILD', 'mild']],
    ['中度', ['MID', 'mid', 'MODERATE', 'moderate']],
    ['重度', ['HEAVY', 'heavy', 'SEVERE', 'severe']],
  ]),
  healthNoteType: makeDict([
    ['健康观察', ['HEALTH_OBSERVE', 'health_observe']],
    ['医嘱', ['DOCTOR_ADVICE', 'doctor_advice']],
    ['日常护理', ['DAILY_NURSE', 'daily_nurse']],
    ['日常巡视', ['DAILY_CHECK', 'daily_check']],
    ['用药提醒', ['MEDICINE_REMIND', 'medicine_remind']],
    ['用药记录', ['MEDICATION', 'medication']],
    ['心理关怀', ['PSYCHOLOGY_CARE', 'psychology_care']],
    ['血压记录', ['BLOOD_PRESSURE', 'blood_pressure']],
    ['其他', ['OTHER', 'other']],
  ]),
  noteFollowStatus: makeDict([
    ['待跟进', ['PENDING', 'pending']],
    ['跟进中', ['FOLLOWING', 'following']],
    ['已完成', ['FINISH', 'finish']],
  ]),
  residenceType: makeDict([
    ['独居', ['ALONE', 'alone']],
    ['与子女同住', ['WITH_CHILD', 'with_child']],
    ['养老院', ['NURSING_HOME', 'nursing_home']],
    ['常住', ['PERMANENT', 'permanent', '常居']],
    ['常居', ['PERMANENT', 'permanent']],
    ['暂居', ['TEMPORARY', 'temporary']],
    ['日托', ['DAY_CARE', 'day_care']],
    ['短住', ['SHORT_STAY', 'short_stay']],
  ]),
  relationStatus: makeDict([
    ['服务中', ['ACTIVE', 'active']],
    ['已结束', ['INACTIVE', 'inactive', 'ENDED', 'ended']],
  ]),
  familyRelation: makeDict([
    ['儿子', ['SON', 'son']],
    ['女儿', ['DAUGHTER', 'daughter']],
    ['配偶', ['SPOUSE', 'spouse']],
    ['孙辈', ['GRANDCHILD', 'grandchild']],
    ['兄弟姐妹', ['SIBLING', 'sibling']],
    ['其他', ['OTHER', 'other']],
  ]),
  serviceType: makeDict([
    ['日常照护', ['DAILY_CARE', 'daily_care']],
    ['医疗护理', ['MEDICAL', 'medical']],
    ['康复护理', ['REHAB', 'rehab']],
    ['全托照护', ['FULL', 'full']],
  ]),
  reminderType: makeDict([
    ['用药提醒', ['MEDICATION', 'medication', 'MEDICINE', 'medicine']],
    ['健康检查', ['HEALTH_CHECK', 'health_check']],
    ['康复训练', ['REHAB_TRAINING', 'rehab_training']],
    ['日常巡视', ['DAILY_VISIT', 'daily_visit', 'PATROL', 'patrol']],
    ['测量血压', ['BLOOD_PRESSURE', 'blood_pressure']],
  ]),

  consultStatus: makeDict([
    ['待分配', ['PENDING', 'pending']],
    ['进行中', ['ONGOING', 'ongoing']],
    ['已完成', ['COMPLETED', 'completed']],
    ['已取消', ['CANCELLED', 'cancelled', 'CONCELLED', 'concelled']],
  ]),
  communityReview: makeDict([
    ['待审核', ['PENDING', 'pending']],
    ['已通过', ['APPROVED', 'approved']],
    ['驳回', ['REJECTED', 'rejected']],
  ]),
  handleResult: makeDict([
    ['已解决', ['SOLVED', 'solved']],
    ['待处理', ['FOLLOW_UP', 'follow_up']],
    ['待审核', ['TO_REVIEW', 'to_review']],
    ['无法解决', ['UNSOLVABLE', 'unsolvable']],
  ]),

  backupType: makeDict([
    ['全量备份', ['FULL', 'full']],
    ['增量备份', ['INCREMENTAL', 'incremental']],
  ]),
  backupStatus: makeDict([
    ['成功', ['SUCCESS', 'success']],
    ['失败', ['FAILED', 'failed', 'FAIL', 'fail']],
  ]),
  operateStatus: makeDict([
    ['模拟', ['SIMULATED','simulated']],
    ['成功', ['SUCCESS', 'success']],
    ['失败', ['FAIL', 'fail', 'FAILED', 'failed']],
  ]),
  operateType: makeDict([
    ['登录', ['LOGIN', 'login']],
    ['退出', ['LOGOUT', 'logout']],
    ['新增', ['INSERT', 'insert', 'ADD', 'add']],
    ['修改', ['UPDATE', 'update', 'EDIT', 'edit']],
    ['删除', ['DELETE', 'delete']],
    ['审核', ['AUDIT', 'audit']],
    ['处理', ['PROCESS', 'process']],
    ['生成', ['GENERATE', 'generate']],
    ['导出', ['EXPORT', 'export']],
  ]),
  pushStatus: makeDict([
    ['成功', ['SUCCESS', 'success']],
    ['失败', ['FAILED', 'failed', 'FAIL', 'fail']],
    ['发送中', ['SENDING', 'sending', 'RETRYING', 'retrying']],
    ['模拟发送', ['SIMULATED', 'simulated']],
    ['待发送', ['PENDING','pending']],
  ]),
  pushChannel: makeDict([
    ['App推送', ['APP', 'app', 'PUSH', 'push']],
    ['微信推送', ['WECHAT', 'wechat']],
    ['邮件推送', ['EMAIL', 'email']],
    ['短信推送', ['SMS', 'sms']],
    ['电话推送', ['VOICE', 'voice', 'PHONE', 'phone']],
  ]),
  notificationScene: makeDict([
    ['跌倒检测', ['FALL', 'fall', 'FALL_DETECT', 'fall_delect']],
    ['SOS紧急呼叫', ['SOS', 'sos', 'SOS_CALL', 'sos_clall']],
    ['心率异常', ['HEART', 'heart', 'HEART_RATE', 'heart_rate', 'HEART_RATE_ABNORMAL', 'heart_rate_abnormal']],
    ['血压异常', ['BLOOD', 'blood', 'BLOOD_PRESSURE', 'blood_pressure', 'BP_ABNORMAL', 'bp_abnormal']],
    ['设备离线', ['OFFLINE', 'offline', 'DEVICE_OFFLINE', 'device_offline']],
    ['活动量异常', ['ACTIVITY', 'activity', 'ACTIVITY_ANORMAL', 'activity_anormal']],
    ['睡眠质量差', ['SLEEP', 'sleep', 'POOR_SLEEP', 'poor_sleep']],
    ['定期健康报告', ['REPORT', 'report', 'DAILY_HEALTH', 'daily_health']],
  ]),
}

/**
 * 未知编码兜底显示，绝不把英文原值抛给用户。
 * 空值返回 '-'，其余未命中返回 '其他'。
 */
export function statusText(code?: string | number | null, kind: StatusKind = 'taskStatus'): string {
  if (code === null || code === undefined || String(code).trim() === '') return '-'
  const key = String(code).trim().toUpperCase()
  return DICT[kind]?.[key] ?? '其他'
}

/** 状态对应的 el-tag 类型 */
export function statusTagType(code?: string | null, kind: StatusKind = 'taskStatus'): string {
  const key = String(code ?? '').trim().toUpperCase()
  const maps: Partial<Record<StatusKind, Record<string, string>>> = {
    role: { ADMIN: 'danger', STAFF: 'primary', SUPERVISOR: 'warning', EXPERT: 'success' },
    userStatus: { ACTIVE: 'success', INACTIVE: 'info' },
    alertStatus: {
      PENDING: 'warning',
      PROCESSING: 'primary',
      RESOLVED: 'success',
      IGNORED: 'info',
    },
    alertLevel: { URGENT: 'danger', HIGH: 'danger', CRITICAL: 'danger', MEDIUM: 'warning', IMPORTANT: 'warning', NORMAL: 'info', LOW: 'info' },
    interventionStatus: {
      ONGOING: 'primary',
      PENDING: 'warning',
      APPROVED: 'success',
      COMPLETED: 'success',
      PAUSED: 'warning',
      TERMINATED: 'danger',
      DRAFT: 'info',
    },
    taskStatus: {
      PENDING: 'warning',
      PENGOING: 'warning',
      PROCESSING: 'primary',
      PEROCESSING: 'primary',
      COMPLETED: 'success',
      CANCELLED: 'info',
    },
    applyStatus: { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' },
    consultStatus: { PENDING: 'warning', ONGOING: 'primary', COMPLETED: 'success', CANCELLED: 'info' },
    inspectionResult: {
      PASS: 'success', QUALIFIED: 'success', FAIL: 'danger',
      UNQUALIFIED: 'danger', NEED_FIX: 'warning', NEED_RECTIFY: 'warning',
    },
    priority: {
      URGENT: 'danger', HIGH: 'warning', IMPORTANT: 'warning',
      MEDIUM: 'primary', NORMAL: 'info', LOW: 'info',
    },
    severity: { LIGHT: 'info', MILD: 'info', MID: 'warning', MODERATE: 'warning', HEAVY: 'danger', SEVERE: 'danger' },
    evaluateResult: { NORMAL: 'success', ABNORMAL: 'danger', HIGH_RISK: 'danger', BORDERLINE: 'warning' },
    recoverStatus: { RECOVERED: 'success', RECOVERING: 'warning', SEQUELA: 'info' },
    backupStatus: { SUCCESS: 'success', FAILED: 'danger', FAIL: 'danger' },
    deviceStatus: { ONLINE: 'success', OFFLINE: 'info', FAULT: 'danger', LOW_BATTERY: 'warning', PENDING: 'warning' },
    relationStatus: { ACTIVE: 'success', INACTIVE: 'info' },
  }
  return maps[kind]?.[key] ?? 'info'
}
