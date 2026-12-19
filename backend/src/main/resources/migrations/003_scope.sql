-- MySQL 8.0. Select the target schema first. Re-running preserves existing rows.

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='space_inspection' AND column_name='resident_id'),
    'SELECT 1', 'ALTER TABLE space_inspection ADD resident_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='space_inspection' AND index_name='idx_space_latest'),
    'SELECT 1', 'ALTER TABLE space_inspection ADD INDEX idx_space_latest (space_id,date,create_time,id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='gait_record' AND index_name='idx_gait_rolling'),
    'SELECT 1', 'ALTER TABLE gait_record ADD INDEX idx_gait_rolling (elder_id,date,id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='health_note' AND index_name='idx_health_rolling'),
    'SELECT 1', 'ALTER TABLE health_note ADD INDEX idx_health_rolling (elder_id,record_time,id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='fall_record' AND index_name='idx_fall_rolling'),
    'SELECT 1', 'ALTER TABLE fall_record ADD INDEX idx_fall_rolling (elder_id,fall_time,id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='care_delivery' AND column_name='last_attempt'),
    'SELECT 1', 'ALTER TABLE care_delivery ADD last_attempt DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='schedule_task' AND column_name='assigned_user_id'),
    'SELECT 1', 'ALTER TABLE schedule_task ADD assigned_user_id BIGINT NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
