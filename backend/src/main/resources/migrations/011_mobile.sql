-- Existing visits retain their original evidence rules. No data backfill.
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='device' AND column_name='binding_version'),
    'SELECT 1', 'ALTER TABLE device ADD binding_version BIGINT NOT NULL DEFAULT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='dispatch_version'),
    'SELECT 1', 'ALTER TABLE alert ADD dispatch_version INT NOT NULL DEFAULT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='departed_at'),
    'SELECT 1', 'ALTER TABLE alert ADD departed_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='eta'),
    'SELECT 1', 'ALTER TABLE alert ADD eta DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='handover_at'),
    'SELECT 1', 'ALTER TABLE alert ADD handover_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='transition_user'),
    'SELECT 1', 'ALTER TABLE alert ADD transition_user BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='handover_note'),
    'SELECT 1', 'ALTER TABLE alert ADD handover_note VARCHAR(1000)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='dispatch_at'),
    'SELECT 1', 'ALTER TABLE alert ADD dispatch_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert_action_log' AND column_name='public_text'),
    'SELECT 1', 'ALTER TABLE alert_action_log ADD public_text VARCHAR(255)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert_action_log' AND column_name='dispatch_version'),
    'SELECT 1', 'ALTER TABLE alert_action_log ADD dispatch_version INT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert_action_log' AND column_name='eta'),
    'SELECT 1', 'ALTER TABLE alert_action_log ADD eta DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_visit' AND column_name='proof_version'),
    'SELECT 1', 'ALTER TABLE care_visit ADD proof_version INT NOT NULL DEFAULT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_visit' AND column_name='batch_id'),
    'SELECT 1', 'ALTER TABLE care_visit ADD batch_id VARCHAR(64)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_visit' AND column_name='assignment_version'),
    'SELECT 1', 'ALTER TABLE care_visit ADD assignment_version INT NOT NULL DEFAULT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_visit' AND column_name='assigned_until'),
    'SELECT 1', 'ALTER TABLE care_visit ADD assigned_until DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='photo_id'),
    'SELECT 1', 'ALTER TABLE care_photo ADD photo_id VARCHAR(48) UNIQUE');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='task_id'),
    'SELECT 1', 'ALTER TABLE care_photo ADD task_id BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='phase'),
    'SELECT 1', 'ALTER TABLE care_photo ADD phase VARCHAR(8)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='captured_at'),
    'SELECT 1', 'ALTER TABLE care_photo ADD captured_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='replaced_by'),
    'SELECT 1', 'ALTER TABLE care_photo ADD replaced_by VARCHAR(48)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='replaced_reason'),
    'SELECT 1', 'ALTER TABLE care_photo ADD replaced_reason VARCHAR(500)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='content_hash'),
    'SELECT 1', 'ALTER TABLE care_photo ADD content_hash CHAR(64) UNIQUE');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_photo' AND column_name='purged_at'),
    'SELECT 1', 'ALTER TABLE care_photo ADD purged_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS care_request (
 actor_id BIGINT NOT NULL, request_id VARCHAR(64) NOT NULL, operation VARCHAR(100) NOT NULL,
 payload_hash CHAR(64) NOT NULL, result TEXT, created DATETIME DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(actor_id,request_id)
);
CREATE TABLE IF NOT EXISTS care_dispatch (
 kind VARCHAR(12) NOT NULL, business_id BIGINT NOT NULL, version INT NOT NULL,
 previous_user BIGINT, new_user BIGINT, actor_id BIGINT NOT NULL, reason VARCHAR(500) NOT NULL,
 created DATETIME DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(kind,business_id,version)
);
CREATE TABLE IF NOT EXISTS care_escalation (
 alert_id BIGINT NOT NULL, version INT NOT NULL, stage VARCHAR(32) NOT NULL,
 reason VARCHAR(255) NOT NULL, created DATETIME DEFAULT CURRENT_TIMESTAMP, handled_by BIGINT, handled_at DATETIME,
 PRIMARY KEY(alert_id,version,stage)
);
CREATE TABLE IF NOT EXISTS care_receipt (
 alert_id BIGINT NOT NULL, version INT NOT NULL, user_id BIGINT NOT NULL, client_id VARCHAR(64) NOT NULL,
 received DATETIME DEFAULT CURRENT_TIMESTAMP, opened DATETIME,
 PRIMARY KEY(alert_id,version,user_id,client_id)
);
CREATE TABLE IF NOT EXISTS care_camera (
 id VARCHAR(36) PRIMARY KEY, device_id BIGINT NOT NULL, serial VARCHAR(100) NOT NULL,
 camera_index INT NOT NULL, binding_version BIGINT NOT NULL, elder_id BIGINT NOT NULL,
 location VARCHAR(255) NOT NULL, source VARCHAR(12) NOT NULL, actor_id BIGINT NOT NULL,
 started DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3), stopped DATETIME(3), worker VARCHAR(64),
 captured DATETIME, analyzed DATETIME, reported DATETIME, heartbeat DATETIME, fault VARCHAR(255),
 frames BIGINT DEFAULT 0, inferences BIGINT DEFAULT 0, model VARCHAR(100),
 active_slot INT GENERATED ALWAYS AS (IF(stopped IS NULL,1,NULL)) STORED,
 UNIQUE KEY uq_active_monitor(active_slot)
);
CREATE TABLE IF NOT EXISTS care_camera_event (
 task_id VARCHAR(36) NOT NULL, session_id VARCHAR(64) NOT NULL, event_id VARCHAR(64) NOT NULL,
 serial VARCHAR(100) NOT NULL, model VARCHAR(100) NOT NULL, occurred DATETIME(3) NOT NULL,
 delay_ms BIGINT NOT NULL, alert_id BIGINT UNIQUE, issue VARCHAR(255), created DATETIME DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(task_id,session_id,event_id,serial)
);
CREATE TABLE IF NOT EXISTS care_housework (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, visit_id BIGINT NOT NULL, name VARCHAR(80) NOT NULL,
 ordinal INT NOT NULL, started_at DATETIME, result VARCHAR(24), note VARCHAR(1000), finished_at DATETIME,
 UNIQUE KEY uq_visit_order(visit_id,ordinal), UNIQUE KEY uq_visit_name(visit_id,name)
);
CREATE TABLE IF NOT EXISTS care_ticket (
 photo_id VARCHAR(48) PRIMARY KEY, actor_id BIGINT NOT NULL, actor_name VARCHAR(100) NOT NULL,
 visit_id BIGINT NOT NULL, task_id BIGINT NOT NULL, phase VARCHAR(8) NOT NULL,
 assignment_version INT NOT NULL, issued DATETIME NOT NULL, expires DATETIME NOT NULL,
 upload_request VARCHAR(64), INDEX idx_ticket_visit(visit_id,task_id)
);
CREATE TABLE IF NOT EXISTS care_amendment (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, visit_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 kind VARCHAR(20) NOT NULL, note VARCHAR(1000) NOT NULL, created DATETIME DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_visit_amend(visit_id,id)
);
CREATE TABLE IF NOT EXISTS care_case (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, alert_id BIGINT NOT NULL UNIQUE, elder_id BIGINT NOT NULL,
 owner_id BIGINT NOT NULL, expert_user BIGINT, expert_due DATETIME, advice_id BIGINT,
 advice_status VARCHAR(24) DEFAULT 'PENDING', advice TEXT, material_status VARCHAR(24) DEFAULT 'PENDING',
 state VARCHAR(24) DEFAULT 'DRAFT', plan_version INT DEFAULT 0, next_contact DATETIME, deleted TINYINT NOT NULL DEFAULT 0,
 created DATETIME DEFAULT CURRENT_TIMESTAMP, archived DATETIME, INDEX idx_case_owner(elder_id,owner_id)
);
CREATE TABLE IF NOT EXISTS care_case_log (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, case_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 actor_name VARCHAR(100) NOT NULL, action VARCHAR(32) NOT NULL, version INT NOT NULL,
 note TEXT, ref_id BIGINT, public_to_family TINYINT NOT NULL DEFAULT 0, created DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX idx_case_log(case_id,id)
);
CREATE TABLE IF NOT EXISTS care_material (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, case_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 institution VARCHAR(150) NOT NULL, visited DATETIME NOT NULL, kind VARCHAR(80) NOT NULL,
 storage_key CHAR(64) NOT NULL, mime VARCHAR(64) NOT NULL, reviewed_by BIGINT, reviewed_at DATETIME,
 created DATETIME DEFAULT CURRENT_TIMESTAMP, purged_at DATETIME, INDEX idx_material_case(case_id,id)
);
CREATE TABLE IF NOT EXISTS care_case_task (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, case_id BIGINT NOT NULL, version INT NOT NULL,
 kind VARCHAR(16) NOT NULL, title VARCHAR(255) NOT NULL, assignee BIGINT NOT NULL,
 due DATETIME NOT NULL, visit_id BIGINT UNIQUE, follow_id BIGINT UNIQUE, schedule_task_id BIGINT UNIQUE, result VARCHAR(1000),
 completed DATETIME, INDEX idx_tasks(case_id,version,due)
);
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_case' AND column_name='deleted'),
    'SELECT 1', 'ALTER TABLE care_case ADD deleted TINYINT NOT NULL DEFAULT 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_case_task' AND column_name='schedule_task_id'),
    'SELECT 1', 'ALTER TABLE care_case_task ADD schedule_task_id BIGINT NULL UNIQUE');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_case_log' AND column_name='public_to_family'),
    'SELECT 1', 'ALTER TABLE care_case_log ADD public_to_family TINYINT NOT NULL DEFAULT 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_case' AND column_name='advice'),
    'SELECT 1', 'ALTER TABLE care_case ADD advice TEXT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
