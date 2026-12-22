SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='caregiver' AND column_name='gender'),
    'SELECT 1', 'ALTER TABLE caregiver ADD gender VARCHAR(12) NULL');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='fall_record' AND column_name='recovery_date'),
    'SELECT 1', 'ALTER TABLE fall_record ADD recovery_date DATE NULL');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
