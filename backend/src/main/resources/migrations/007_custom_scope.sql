SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='custom_config' AND column_name='scope_key'),
    'SELECT 1', 'ALTER TABLE custom_config ADD scope_key VARCHAR(100) NULL');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='custom_config' AND column_name='config_version'),
    'SELECT 1', 'ALTER TABLE custom_config ADD config_version INT NULL');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='custom_config' AND index_name='uq_custom_scope'),
    'SELECT 1', 'ALTER TABLE custom_config ADD UNIQUE uq_custom_scope(config_type,scope_key)');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
