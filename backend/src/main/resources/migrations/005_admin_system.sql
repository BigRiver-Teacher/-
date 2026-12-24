SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='avatar'),
    'SELECT 1', 'ALTER TABLE user ADD avatar VARCHAR(100) NULL');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
CREATE TABLE IF NOT EXISTS notification_publication (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, publisher_id BIGINT NOT NULL, title VARCHAR(150) NOT NULL,
 kind VARCHAR(20) NOT NULL, target VARCHAR(30) NOT NULL, recipients INT NOT NULL,
 result VARCHAR(16) NOT NULL, published_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX ix_publisher(publisher_id,published_at)
);
CREATE TABLE IF NOT EXISTS backup_plan (
 id INT PRIMARY KEY, frequency VARCHAR(10) NOT NULL, run_time CHAR(5) NOT NULL,
 run_day INT NOT NULL, retention INT NOT NULL, next_run DATETIME, updated_by BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS backup_run (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, scheduled_at DATETIME NOT NULL UNIQUE,
 started_at DATETIME NOT NULL, finished_at DATETIME, status VARCHAR(16) NOT NULL,
 backup_id BIGINT, file_name VARCHAR(255), failure VARCHAR(500), cleaned_at DATETIME
);
