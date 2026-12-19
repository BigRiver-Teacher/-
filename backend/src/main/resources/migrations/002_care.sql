-- MySQL 8.0. Select the target schema first. Re-running preserves existing rows.

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='elder' AND column_name='care_community'),
    'SELECT 1', 'ALTER TABLE elder ADD care_community VARCHAR(100) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='elder_caregiver' AND column_name='is_primary'),
    'SELECT 1', 'ALTER TABLE elder_caregiver ADD is_primary TINYINT NOT NULL DEFAULT 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='elder_caregiver' AND column_name='primary_elder_id'),
    'SELECT 1', 'ALTER TABLE elder_caregiver ADD primary_elder_id BIGINT GENERATED ALWAYS AS (IF(is_primary=1 AND is_deleted=0,elder_id,NULL)) STORED');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='elder_caregiver' AND index_name='uq_primary_elder'),
    'SELECT 1', 'ALTER TABLE elder_caregiver ADD UNIQUE uq_primary_elder (primary_elder_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='business_source'),
    'SELECT 1', 'ALTER TABLE alert ADD business_source VARCHAR(20) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='workflow_node'),
    'SELECT 1', 'ALTER TABLE alert ADD workflow_node VARCHAR(20) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='owner_user_id'),
    'SELECT 1', 'ALTER TABLE alert ADD owner_user_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='initiator_id'),
    'SELECT 1', 'ALTER TABLE alert ADD initiator_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='response_due'),
    'SELECT 1', 'ALTER TABLE alert ADD response_due DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='escalated_at'),
    'SELECT 1', 'ALTER TABLE alert ADD escalated_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='responded_at'),
    'SELECT 1', 'ALTER TABLE alert ADD responded_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='arrived_at'),
    'SELECT 1', 'ALTER TABLE alert ADD arrived_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='verified_as'),
    'SELECT 1', 'ALTER TABLE alert ADD verified_as VARCHAR(20) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='severity'),
    'SELECT 1', 'ALTER TABLE alert ADD severity VARCHAR(20) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='resolved_at'),
    'SELECT 1', 'ALTER TABLE alert ADD resolved_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='resolved_by'),
    'SELECT 1', 'ALTER TABLE alert ADD resolved_by BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='reviewed_at'),
    'SELECT 1', 'ALTER TABLE alert ADD reviewed_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='follow_due'),
    'SELECT 1', 'ALTER TABLE alert ADD follow_due DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='follow_alerted'),
    'SELECT 1', 'ALTER TABLE alert ADD follow_alerted DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='followed_at'),
    'SELECT 1', 'ALTER TABLE alert ADD followed_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='visit_id'),
    'SELECT 1', 'ALTER TABLE alert ADD visit_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='alert' AND index_name='idx_workflow_due'),
    'SELECT 1', 'ALTER TABLE alert ADD INDEX idx_workflow_due (workflow_node,response_due,follow_due)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='schedule_task' AND column_name='business_type'),
    'SELECT 1', 'ALTER TABLE schedule_task ADD business_type VARCHAR(20) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='schedule_task' AND column_name='business_id'),
    'SELECT 1', 'ALTER TABLE schedule_task ADD business_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='schedule_task' AND column_name='initiator_id'),
    'SELECT 1', 'ALTER TABLE schedule_task ADD initiator_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='schedule_task' AND index_name='uq_task_business'),
    'SELECT 1', 'ALTER TABLE schedule_task ADD UNIQUE uq_task_business (business_type,business_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='fall_record' AND column_name='alert_id'),
    'SELECT 1', 'ALTER TABLE fall_record ADD alert_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='fall_record' AND index_name='uq_fall_alert'),
    'SELECT 1', 'ALTER TABLE fall_record ADD UNIQUE uq_fall_alert (alert_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='health_note' AND column_name='source'),
    'SELECT 1', 'ALTER TABLE health_note ADD source VARCHAR(32) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='gait_record' AND column_name='source'),
    'SELECT 1', 'ALTER TABLE gait_record ADD source VARCHAR(32) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='consult' AND column_name='initiator_id'),
    'SELECT 1', 'ALTER TABLE consult ADD initiator_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='notification' AND column_name='event_key'),
    'SELECT 1', 'ALTER TABLE notification ADD event_key VARCHAR(128) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='notification' AND index_name='uq_care_notice'),
    'SELECT 1', 'ALTER TABLE notification ADD UNIQUE uq_care_notice (user_id,event_key)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS alert_action_log (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, alert_id BIGINT NOT NULL, actor_id BIGINT, actor_name VARCHAR(100),
 action VARCHAR(32) NOT NULL, node VARCHAR(20) NOT NULL, note VARCHAR(1500),
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0,
 INDEX idx_timeline(alert_id,id), INDEX idx_actor(actor_id,create_time)
);
CREATE TABLE IF NOT EXISTS care_delivery (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT NOT NULL, event_key VARCHAR(128) NOT NULL,
 title VARCHAR(200), content VARCHAR(500), link VARCHAR(500), attempts INT DEFAULT 0,
 delivered_at DATETIME, last_error VARCHAR(500), create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
 is_deleted INT DEFAULT 0, UNIQUE KEY uq_delivery(user_id,event_key), INDEX idx_unsent(delivered_at,id)
);
CREATE TABLE IF NOT EXISTS care_visit (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, elder_id BIGINT NOT NULL, caregiver_id BIGINT NOT NULL, owner_user_id BIGINT NOT NULL,
 initiator_id BIGINT NOT NULL, address VARCHAR(500) NOT NULL, starts DATETIME NOT NULL, ends DATETIME NOT NULL,
 precautions VARCHAR(1000), alert_id BIGINT, status VARCHAR(24) NOT NULL, cancelled_reason VARCHAR(500),
 checkin_at DATETIME, checkout_at DATETIME, submitted_at DATETIME, duration_seconds INT, late_due DATETIME NOT NULL,
 create_time DATETIME DEFAULT CURRENT_TIMESTAMP, update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 is_deleted INT DEFAULT 0, INDEX idx_worker(owner_user_id,starts), INDEX idx_resident(elder_id,starts),
 INDEX idx_late(status,late_due), UNIQUE KEY uq_emergency(alert_id)
);
CREATE TABLE IF NOT EXISTS care_checkin (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL, kind VARCHAR(8) NOT NULL, actor_id BIGINT NOT NULL,
 reason VARCHAR(500), create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0, UNIQUE KEY uq_clock(visit_id,kind)
);
CREATE TABLE IF NOT EXISTS care_visit_item (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL, item VARCHAR(24) NOT NULL, status VARCHAR(24),
 note VARCHAR(1000), recorded_at DATETIME, create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0,
 UNIQUE KEY uq_item(visit_id,item)
);
CREATE TABLE IF NOT EXISTS care_observation (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL UNIQUE, elder_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
 mental VARCHAR(24), food VARCHAR(24), sleep_quality VARCHAR(24), mobility VARCHAR(24), mood VARCHAR(24),
 medication VARCHAR(24), discomfort VARCHAR(24), severity VARCHAR(24) NOT NULL, note VARCHAR(1000),
 create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0, INDEX idx_observation(elder_id,create_time)
);
CREATE TABLE IF NOT EXISTS care_photo (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL, item VARCHAR(24) NOT NULL, actor_id BIGINT NOT NULL,
 storage_key VARCHAR(64) NOT NULL, mime VARCHAR(32), create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0,
 UNIQUE KEY uq_photo(visit_id,item,storage_key)
);
CREATE TABLE IF NOT EXISTS care_consent (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, elder_id BIGINT NOT NULL, family_user_id BIGINT NOT NULL DEFAULT 0,
 item VARCHAR(24) NOT NULL, granted TINYINT NOT NULL, actor_id BIGINT NOT NULL, evidence VARCHAR(500) NOT NULL,
 create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0, INDEX idx_consent(elder_id,family_user_id,item,id)
);
CREATE TABLE IF NOT EXISTS care_exception (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL, kind VARCHAR(32) NOT NULL, reason VARCHAR(1000),
 reviewer_id BIGINT, reviewed_at DATETIME, conclusion VARCHAR(1000), create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
 is_deleted INT DEFAULT 0, UNIQUE KEY uq_exception(visit_id,kind)
);
CREATE TABLE IF NOT EXISTS care_feedback (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, visit_id BIGINT NOT NULL, family_user_id BIGINT NOT NULL,
 rating INT, feedback VARCHAR(1000), confirmed_at DATETIME, rated_at DATETIME,
 create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0, UNIQUE KEY uq_feedback(visit_id,family_user_id)
);
CREATE TABLE IF NOT EXISTS risk_assessment (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, elder_id BIGINT NOT NULL, score INT, grade VARCHAR(20) NOT NULL,
 basis JSON NOT NULL, version VARCHAR(64) NOT NULL, create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
 is_deleted INT DEFAULT 0, INDEX idx_assessment(elder_id,id)
);
CREATE TABLE IF NOT EXISTS risk_review (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, elder_id BIGINT NOT NULL, assessment_id BIGINT,
 kind VARCHAR(20) NOT NULL, reviewer_id BIGINT, opinion VARCHAR(1000), measures VARCHAR(1000), next_date DATE,
 verified_data JSON, reviewed_at DATETIME, create_time DATETIME DEFAULT CURRENT_TIMESTAMP, is_deleted INT DEFAULT 0,
 open_elder BIGINT GENERATED ALWAYS AS (IF(kind='REVIEW' AND reviewed_at IS NULL AND is_deleted=0,elder_id,NULL)) STORED,
 UNIQUE KEY uq_open_review(open_elder), INDEX idx_review(elder_id,kind,id)
);

-- Authoritative scope. Never infer a primary from row order. A conflicting community needs explicit assignment.
CREATE OR REPLACE SQL SECURITY INVOKER VIEW care_active_relation AS
 SELECT r.id,r.elder_id,r.caregiver_id,r.is_primary,c.name,c.user_id,c.community,c.phone
 FROM elder_caregiver r JOIN caregiver c ON r.caregiver_id=c.id JOIN user u ON c.user_id=u.id
 WHERE r.is_deleted=0 AND r.status IN ('ACTIVE','有效','服务中') AND c.status IN ('ACTIVE','在职')
 AND (r.start_date IS NULL OR r.start_date<=NOW()) AND (r.end_date IS NULL OR r.end_date>=NOW())
 AND u.role='caregiver' AND u.status='active' AND u.deleted=0
 AND (NULLIF(u.community,'') IS NULL OR u.community=c.community);
CREATE OR REPLACE SQL SECURITY INVOKER VIEW care_resident AS
 SELECT e.id,e.name,e.address,e.phone,e.age,e.birth_date,e.residence_type,
 COALESCE(NULLIF(e.care_community,''),NULLIF(u.community,''),r.community) community
 FROM elder e LEFT JOIN user u ON u.id=e.user_id AND u.deleted=0
 LEFT JOIN (SELECT elder_id,IF(COUNT(DISTINCT community)=1,MAX(community),NULL) community
 FROM care_active_relation GROUP BY elder_id) r ON r.elder_id=e.id WHERE e.deleted=0;
CREATE OR REPLACE SQL SECURITY INVOKER VIEW care_primary AS
 SELECT p.* FROM care_active_relation p JOIN care_resident e ON e.id=p.elder_id
 WHERE p.is_primary=1 AND p.community=e.community;
