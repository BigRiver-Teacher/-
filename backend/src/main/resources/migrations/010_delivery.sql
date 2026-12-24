-- Nullable fields leave existing messages and failure snapshots intact.
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='due_at'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD due_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='notice_type'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD notice_type VARCHAR(50)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='source_kind'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD source_kind VARCHAR(20)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='recipient_elder'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD recipient_elder BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='scene'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD scene VARCHAR(100)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='notice_level'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD notice_level VARCHAR(20)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='delivery_key'),
    'SELECT 1', 'ALTER TABLE push_log ADD delivery_key VARCHAR(200)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='recipient'),
    'SELECT 1', 'ALTER TABLE push_log ADD recipient VARCHAR(255)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='recipient_user'),
    'SELECT 1', 'ALTER TABLE push_log ADD recipient_user BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='recipient_elder'),
    'SELECT 1', 'ALTER TABLE push_log ADD recipient_elder BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='due_at'),
    'SELECT 1', 'ALTER TABLE push_log ADD due_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='claimed_at'),
    'SELECT 1', 'ALTER TABLE push_log ADD claimed_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='provider_request_id'),
    'SELECT 1', 'ALTER TABLE push_log ADD provider_request_id VARCHAR(128)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='first_failure'),
    'SELECT 1', 'ALTER TABLE push_log ADD first_failure VARCHAR(1000)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='requested_by'),
    'SELECT 1', 'ALTER TABLE push_log ADD requested_by BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='push_log' AND column_name='source_kind'),
    'SELECT 1', 'ALTER TABLE push_log ADD source_kind VARCHAR(20)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='push_log' AND index_name='uq_notice_key'),
    'SELECT 1', 'ALTER TABLE push_log ADD UNIQUE INDEX uq_notice_key (delivery_key)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='push_log' AND index_name='idx_delivery_due'),
    'SELECT 1', 'ALTER TABLE push_log ADD  INDEX idx_delivery_due (status,due_at)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='care_delivery' AND index_name='idx_notice_due'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD  INDEX idx_notice_due (delivered_at,due_at)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='content' AND data_type='varchar'),
    'ALTER TABLE care_delivery MODIFY content TEXT', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
