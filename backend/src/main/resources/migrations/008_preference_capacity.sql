-- 通知偏好的默认场景已经超过旧版 VARCHAR(500)。仅扩展较短列，不改写配置或联系人。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='channels' AND data_type IN ('varchar','char','tinytext')),
    'ALTER TABLE preference_config MODIFY COLUMN channels TEXT NULL COMMENT ''推送渠道配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='level_fiters' AND data_type IN ('varchar','char','tinytext')),
    'ALTER TABLE preference_config MODIFY COLUMN level_fiters TEXT NULL COMMENT ''级别过滤配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='scenes' AND data_type IN ('varchar','char','tinytext')),
    'ALTER TABLE preference_config MODIFY COLUMN scenes TEXT NULL COMMENT ''场景配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='silent_periods' AND data_type IN ('varchar','char','tinytext')),
    'ALTER TABLE preference_config MODIFY COLUMN silent_periods TEXT NULL COMMENT ''静默时段配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='templates' AND data_type IN ('varchar','char','tinytext')),
    'ALTER TABLE preference_config MODIFY COLUMN templates TEXT NULL COMMENT ''模板配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
    AND table_name='preference_config' AND column_name='receivers' AND data_type IN ('varchar','char','tinytext','text')),
    'ALTER TABLE preference_config MODIFY COLUMN receivers MEDIUMTEXT NULL COMMENT ''接收人配置''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
