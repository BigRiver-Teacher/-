-- Rebuild only the isolated integration-test database.
-- Run backend/src/main/resources/init.sql first, then this file.
USE elderly_care_e2e;

SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE TABLE message_attachment;
TRUNCATE TABLE message;
TRUNCATE TABLE conversation;
TRUNCATE TABLE elder_family;
TRUNCATE TABLE elder_expert;
TRUNCATE TABLE elder_caregiver;
TRUNCATE TABLE user;
TRUNCATE TABLE elder;
TRUNCATE TABLE expert;
TRUNCATE TABLE caregiver;
TRUNCATE TABLE health_metric;
TRUNCATE TABLE alert;
TRUNCATE TABLE community_record;
TRUNCATE TABLE preference_config;
TRUNCATE TABLE expert_schedule_apply;
TRUNCATE TABLE caregiver_schedule_apply;
TRUNCATE TABLE notification;
SET FOREIGN_KEY_CHECKS = 1;

-- Fixed business records make each test run independent of auto-increment values.
INSERT INTO user (id, username, password, real_name, role, status, community, account, phone, email, create_time)
VALUES
  (910001, 'e2e-admin', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 管理员', 'admin', 'active', '测试社区', 'e2e-admin', '13999910001', 'e2e-admin@example.invalid', NOW()),
  (910002, 'e2e-expert', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 专家', 'expert', 'active', '测试社区', 'e2e-expert', '13999910002', 'e2e-expert@example.invalid', NOW()),
  (910003, 'e2e-caregiver', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 陪护', 'caregiver', 'active', '测试社区', 'e2e-caregiver', '13999910003', 'e2e-caregiver@example.invalid', NOW()),
  (910004, 'e2e-family', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 家属', 'elder', 'active', '测试社区', 'e2e-family', '13999910004', 'e2e-family@example.invalid', NOW()),
  (910005, 'e2e-other-family', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 其他家属', 'elder', 'active', '其他测试社区', 'e2e-other-family', '13999910005', 'e2e-other-family@example.invalid', NOW()),
  (910006, 'e2e-supervisor', 'e10adc3949ba59abbe56e057f20f883e', 'E2E 主管', 'supervisor', 'active', '测试社区', 'e2e-supervisor', '13999910006', 'e2e-supervisor@example.invalid', NOW());

INSERT INTO elder (id, name, gender, age, id_card, birth_date, ethnicity, phone, address, residence_type, remark, user_id, device_bound, deleted, create_time)
VALUES (920001, 'E2E 南昌老人', 'MALE', 78, '360102194805120000', '1948-05-12', '汉族', '13999920001', '江西省南昌市东湖区叠山路测试社区1栋101', 'PERMANENT', '集成测试虚构数据', 910004, 1, 0, NOW());
INSERT INTO expert (id, name, title, specialty, institution, phone, status, today_count, total_count, rating, schedule, create_time, user_id)
VALUES (930001, 'E2E 专家', '主任医师', '老年健康', '测试医院', '13999930001', 'ACTIVE', 0, 0, 5.0, '{}', NOW(), 910002);
INSERT INTO caregiver (id, name, age, position, phone, address, status, create_time, user_id, community)
VALUES (940001, 'E2E 陪护', 36, 'CAREGIVER', '13999940001', '测试地址', 'ACTIVE', NOW(), 910003, '测试社区');
INSERT INTO caregiver (id, name, age, position, phone, address, status, create_time, user_id, community)
VALUES (940002, 'E2E 主管', 40, 'SUPERVISOR', '13999940002', '测试地址', 'ACTIVE', NOW(), 910006, '测试社区');
INSERT INTO elder_expert (id, elder_id, elder_name, expert_id, expert_name, relation_type, create_time, is_deleted)
VALUES (950001, 920001, 'E2E 南昌老人', 930001, 'E2E 专家', 'CONSULTING', NOW(), 0);
INSERT INTO elder_caregiver (id, elder_id, elder_name, caregiver_id, caregiver_name, service_type, start_date, status, create_time, is_deleted)
VALUES (950002, 920001, 'E2E 南昌老人', 940001, 'E2E 陪护', 'DAILY_CARE', NOW(), 'ACTIVE', NOW(), 0);
INSERT INTO elder_family (id, elder_id, elder_name, family_name, relationship, phone, family_user_id, is_emergency, is_push, create_time, is_deleted)
VALUES (950003, 920001, 'E2E 南昌老人', 'E2E 家属', 'SON', '13999910004', 910004, 1, 1, NOW(), 0);
INSERT INTO conversation (id, type, elder_id, elder_name, family_user_id, family_name, service_user_id, service_id, service_name, status, last_message, last_message_time, create_time, is_deleted)
VALUES (960001, 'CONSULT', 920001, 'E2E 南昌老人', 910004, 'E2E 家属', 910002, 930001, 'E2E 专家', 'OPEN', 'E2E 初始未读消息', NOW(), NOW(), 0);
INSERT INTO message (id, conversation_id, sender_id, sender_role, sender_name, content, content_type, is_read, create_time)
VALUES (970001, 960001, 910002, 'expert', 'E2E 专家', 'E2E 初始未读消息', 'TEXT', 0, DATE_SUB(NOW(), INTERVAL 1 DAY));

INSERT INTO alert (id, elder_name, elder_id, alert_type, level, description, alert_time, location, status, `read`, create_time)
VALUES (980001, 'E2E 南昌老人', 920001, 'FALL', 'HIGH', 'E2E 待处置跌倒告警', NOW(), '测试社区1栋101', 'PENDING', 0, NOW());

INSERT INTO community_record (id, code, elder_name, alert_type, action, handler, handler_id, result, review_status, time, full_time, description, community, alert_code, review, create_time)
VALUES (990001, 'E2E-CM-0001', 'E2E 南昌老人', 'FALL', '上门核查', 'E2E 陪护', '940001', '已上门待审核', 'PENDING_REVIEW', NOW(), NOW(), 'E2E 待审核社区记录', '测试社区', 'E2E-ALERT-980001', 'E2E 初始审核意见', NOW());

INSERT INTO caregiver_schedule_apply (id, caregiver_id, caregiver_name, community, apply_type, start_time, end_time, reason, status, create_time, is_deleted)
VALUES (995001, 940001, 'E2E 陪护', '测试社区', 'LEAVE', DATE_ADD(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 2 DAY), 'E2E 请假审批', 'PENDING', NOW(), 0);
