-- 增量添加生命周期字段。历史状态、审核、日期及姓名不做推断。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='actual_start_time'),
    'SELECT 1', 'ALTER TABLE intervention ADD actual_start_time DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='paused_at'),
    'SELECT 1', 'ALTER TABLE intervention ADD paused_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='paused_days'),
    'SELECT 1', 'ALTER TABLE intervention ADD paused_days INT DEFAULT 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='summary'),
    'SELECT 1', 'ALTER TABLE intervention ADD summary TEXT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='completed_at'),
    'SELECT 1', 'ALTER TABLE intervention ADD completed_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='completed_by'),
    'SELECT 1', 'ALTER TABLE intervention ADD completed_by BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='termination_reason'),
    'SELECT 1', 'ALTER TABLE intervention ADD termination_reason VARCHAR(1000)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='terminated_at'),
    'SELECT 1', 'ALTER TABLE intervention ADD terminated_at DATETIME');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention' AND column_name='terminated_by'),
    'SELECT 1', 'ALTER TABLE intervention ADD terminated_by BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='intervention_record' AND column_name='elder_id'),
    'SELECT 1', 'ALTER TABLE intervention_record ADD elder_id BIGINT');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS intervention_review (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    intervention_id BIGINT NOT NULL,
    status VARCHAR(12) NOT NULL,
    review_note VARCHAR(1000),
    reviewer_id BIGINT NOT NULL,
    reviewer_name VARCHAR(100),
    reviewed_at DATETIME NOT NULL,
    INDEX idx_plan_review(intervention_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
