package com.example.elderly.service.reports;

import java.util.Locale;

/** 对齐前端 statusText 字典，同一编码在不同列可能代表不同含义。未知编码保留原值。 */
final class ReportLabels {
    private ReportLabels() {}

    static String value(String table, String field, String value) {
        String code = value.toUpperCase(Locale.ROOT);
        return switch (table + "." + field) {
            case "alert.status" -> switch (code) {
                case "PENDING" -> "待处理";
                case "PROCESSING" -> "处理中";
                case "RESOLVED" -> "已解决";
                case "IGNORED" -> "已忽略";
                default -> value;
            };
            case "alert.level", "health_note.importance" -> switch (code) {
                case "URGENT", "CRITICAL", "HIGH" -> "紧急";
                case "IMPORTANT", "MEDIUM" -> "重要";
                case "NORMAL", "LOW" -> "普通";
                case "UNKNOWN" -> "等级未知";
                default -> value;
            };
            case "community_record.alert_type" -> switch (code) {
                case "FALL", "FALL_DETECT", "FALL_DELECT" -> "跌倒检测";
                case "ABNORMAL_GAIT", "ACTIVITY_ANORMAL" -> "步态异常";
                case "DEVICE_OFFLINE" -> "设备离线";
                case "HEART_RATE_ABNORMAL", "HEART_RATE" -> "心率异常";
                case "BP_ABNORMAL", "BLOOD_PRESSURE" -> "血压异常";
                case "SOS", "SOS_CALL", "SOS_CLALL" -> "SOS紧急呼叫";
                case "POOR_SLEEP" -> "睡眠质量差";
                case "EMERGENCY" -> "紧急求助";
                default -> value;
            };
            case "community_record.review_status" -> switch (code) {
                case "PENDING" -> "待审核";
                case "APPROVED" -> "已通过";
                case "REJECTED" -> "驳回";
                default -> value;
            };
            case "community_record.result" -> switch (code) {
                case "SOLVED" -> "已解决";
                case "FOLLOW_UP" -> "待处理";
                case "TO_REVIEW" -> "待审核";
                case "UNSOLVABLE" -> "无法解决";
                default -> value;
            };
            case "consult.status" -> switch (code) {
                case "PENDING" -> "待分配";
                case "ONGOING" -> "进行中";
                case "COMPLETED" -> "已完成";
                case "CANCELLED", "CONCELLED" -> "已取消";
                default -> value;
            };
            case "caregiver.gender" -> switch (code) {
                case "MALE" -> "男";
                case "FEMALE" -> "女";
                default -> "未知";
            };
            case "caregiver.position" -> switch (code) {
                case "CARE_SUPERVISOR" -> "陪护主管";
                case "NURSING_SUPERVISOR" -> "护理主管";
                case "SENIOR_CAREGIVER" -> "高级陪护员";
                case "CAREGIVER" -> "陪护员";
                case "REHAB_NURSE" -> "康复护理师";
                case "PSYCHO_COUNSELOR" -> "心理辅导师";
                default -> value;
            };
            case "caregiver.status" -> switch (code) {
                case "ACTIVE", "ON_JOB" -> "在职";
                case "INACTIVE", "OFF_JOB" -> "离职";
                default -> value;
            };
            case "expert.title" -> switch (code) {
                case "CHIEF_PHYSICIAN" -> "主任医师";
                case "DEPUTY_CHIEF" -> "副主任医师";
                case "ATTENDEE" -> "主治医师";
                case "REHAB_THERAPIST" -> "康复师";
                case "PROFESSOR" -> "教授";
                default -> value;
            };
            case "expert.status" -> switch (code) {
                case "ONLINE" -> "在线";
                case "BUSY" -> "忙碌";
                case "OFFLINE" -> "离线";
                case "LEAVE" -> "休假";
                default -> value;
            };
            case "fall_record.severity" -> switch (code) {
                case "LIGHT", "MILD" -> "轻微";
                case "MID", "MODERATE" -> "中度";
                case "HEAVY", "SEVERE" -> "重度";
                default -> value;
            };
            case "fall_record.recover_status" -> switch (code) {
                case "RECOVERED" -> "已恢复";
                case "RECOVERING" -> "恢复中";
                case "SEQUELA" -> "后遗症";
                default -> value;
            };
            case "gait_record.result" -> switch (code) {
                case "NORMAL" -> "正常";
                case "ABNORMAL" -> "异常";
                case "HIGH_RISK" -> "高风险";
                case "BORDERLINE" -> "临界";
                default -> value;
            };
            case "health_note.note_type" -> switch (code) {
                case "HEALTH_OBSERVE" -> "健康观察";
                case "DOCTOR_ADVICE" -> "医嘱";
                case "DAILY_NURSE" -> "日常护理";
                case "DAILY_CHECK" -> "日常巡视";
                case "MEDICINE_REMIND" -> "用药提醒";
                case "MEDICATION" -> "用药记录";
                case "PSYCHOLOGY_CARE" -> "心理关怀";
                case "BLOOD_PRESSURE" -> "血压记录";
                case "OTHER" -> "其他";
                default -> value;
            };
            case "health_note.fallow_status" -> switch (code) {
                case "PENDING" -> "待跟进";
                case "FOLLOWING" -> "跟进中";
                case "FINISH" -> "已完成";
                default -> value;
            };
            case "intervention.status" -> switch (code) {
                case "DRAFT" -> "草稿";
                case "PENDING" -> "待审核";
                case "APPROVED" -> "已通过";
                case "ONGOING" -> "执行中";
                case "PAUSED" -> "已暂停";
                case "COMPLETED" -> "已完成";
                case "TERMINATED" -> "已终止";
                default -> value;
            };
            case "intervention.type" -> switch (code) {
                case "FALL_PREVENTION" -> "跌倒预防";
                case "COGNITIVE_TRAINING" -> "认知训练";
                case "CHRONIC_DISEASE" -> "慢病管理";
                case "REHABILITATION" -> "康复训练";
                case "NUTRITION" -> "营养干预";
                case "PSYCHOLOGICAL" -> "心理干预";
                default -> value;
            };
            case "intervention.priority", "schedule_task.priority" -> switch (code) {
                case "URGENT" -> "紧急";
                case "HIGH", "IMPORTANT" -> "重要";
                case "MEDIUM" -> "中等";
                case "NORMAL" -> "普通";
                case "LOW" -> "低";
                default -> value;
            };
            case "push_log.channel" -> switch (code) {
                case "APP", "PUSH" -> "App推送";
                case "WECHAT" -> "微信推送";
                case "EMAIL" -> "邮件推送";
                case "SMS" -> "短信推送";
                case "VOICE", "PHONE" -> "电话推送";
                default -> value;
            };
            case "push_log.scence" -> switch (code) {
                case "FALL", "FALL_DETECT", "FALL_DELECT" -> "跌倒检测";
                case "SOS", "SOS_CALL", "SOS_CLALL" -> "SOS紧急呼叫";
                case "HEART", "HEART_RATE", "HEART_RATE_ABNORMAL" -> "心率异常";
                case "BLOOD", "BLOOD_PRESSURE", "BP_ABNORMAL" -> "血压异常";
                case "OFFLINE", "DEVICE_OFFLINE" -> "设备离线";
                case "ACTIVITY", "ACTIVITY_ANORMAL" -> "活动量异常";
                case "SLEEP", "POOR_SLEEP" -> "睡眠质量差";
                case "REPORT", "DAILY_HEALTH" -> "定期健康报告";
                default -> value;
            };
            case "push_log.status" -> switch (code) {
                case "SUCCESS" -> "成功";
                case "FAILED", "FAIL" -> "失败";
                case "SENDING", "RETRYING" -> "发送中";
                case "SIMULATED" -> "模拟发送";
                case "PENDING" -> "待发送";
                default -> value;
            };
            case "schedule_task.task_type" -> switch (code) {
                case "HEALTH_CHECK" -> "健康检查";
                case "DEVICE_REPAIR" -> "设备维修";
                case "ENV_INSPECT" -> "环境巡检";
                case "REHAB_TRAINING" -> "康复训练";
                case "MEDICATION" -> "用药提醒";
                case "NUTRITION" -> "营养餐";
                case "PSYCHOLOGY", "PSYCHOLOGY_CARE" -> "心理关怀";
                case "DAILY_VISIT" -> "日常巡视";
                case "SCHEDULE" -> "日程安排";
                case "DATA_REVIEW" -> "数据复核";
                default -> value;
            };
            case "schedule_task.task_status" -> switch (code) {
                case "PENDING", "PENGOING", "PENGING" -> "待执行";
                case "PROCESSING", "PEROCESSING" -> "执行中";
                case "COMPLETED" -> "已完成";
                case "CANCELLED" -> "已取消";
                default -> value;
            };
            case "space.occupancy_status" -> switch (code) {
                case "OCCUPIED" -> "已入住";
                case "VACANT", "空置" -> "空闲";
                case "REPAIR" -> "待维修";
                default -> value;
            };
            case "space.last_inspection_result" -> switch (code) {
                case "PASS", "QUALIFIED" -> "合格";
                case "FAIL", "UNQUALIFIED" -> "不合格";
                case "NEED_FIX", "NEED_RECTIFY" -> "需整改";
                default -> value;
            };
            default -> value;
        };
    }
}
