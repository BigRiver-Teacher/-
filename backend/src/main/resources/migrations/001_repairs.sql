-- MySQL 8.0. Select the target schema first. Re-running preserves existing rows.

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='detection_task_id'),
    'SELECT 1', 'ALTER TABLE alert ADD detection_task_id VARCHAR(64) COLLATE utf8mb4_bin NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='event_id'),
    'SELECT 1', 'ALTER TABLE alert ADD event_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='confidence'),
    'SELECT 1', 'ALTER TABLE alert ADD confidence DOUBLE NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='model_version'),
    'SELECT 1', 'ALTER TABLE alert ADD model_version VARCHAR(100) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='video_id'),
    'SELECT 1', 'ALTER TABLE alert ADD video_id VARCHAR(255) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='start_frame'),
    'SELECT 1', 'ALTER TABLE alert ADD start_frame INT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='end_frame'),
    'SELECT 1', 'ALTER TABLE alert ADD end_frame INT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='alert' AND index_name='uq_detection_event'),
    'SELECT 1', 'ALTER TABLE alert ADD UNIQUE uq_detection_event (detection_task_id,event_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='space_inspection' AND column_name='request_id'),
    'SELECT 1', 'ALTER TABLE space_inspection ADD request_id VARCHAR(64) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='space_inspection' AND index_name='uq_inspection_request'),
    'SELECT 1', 'ALTER TABLE space_inspection ADD UNIQUE uq_inspection_request (space_id,request_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS inspection_attachment (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    inspection_id BIGINT NOT NULL,
    phase VARCHAR(8) NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(64) NOT NULL,
    storage_key VARCHAR(64) NOT NULL,
    uploaded_by BIGINT NOT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_inspection_file(inspection_id,phase,storage_key),
    FOREIGN KEY(inspection_id) REFERENCES space_inspection(id) ON DELETE CASCADE
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS alert_verification (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    alert_id BIGINT NOT NULL,
    review_result VARCHAR(32) NOT NULL,
    false_alarm_reason VARCHAR(1000),
    reviewer_id BIGINT NOT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_verification_alert (alert_id,id)
) ENGINE=InnoDB;
