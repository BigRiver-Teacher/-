SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='alert' AND column_name='eta_updated_at'),
    'SELECT 1', 'ALTER TABLE alert ADD eta_updated_at DATETIME NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

CREATE TABLE IF NOT EXISTS care_dispatch_location (
    alert_id BIGINT PRIMARY KEY,
    dispatch_version INT NOT NULL,
    owner_user_id BIGINT NOT NULL,
    session_id CHAR(36) NOT NULL,
    active TINYINT NOT NULL DEFAULT 1,
    longitude DOUBLE NULL,
    latitude DOUBLE NULL,
    accuracy_m DOUBLE NULL,
    measured_ms BIGINT NULL,
    updated_at DATETIME NULL,
    expires_at DATETIME NOT NULL,
    KEY idx_dispatch_location_expiry (expires_at)
);

CREATE TABLE IF NOT EXISTS care_navigation_destination (
    elder_id BIGINT PRIMARY KEY,
    address_snapshot VARCHAR(500) NOT NULL,
    gcj_longitude DECIMAL(9,6) NOT NULL,
    gcj_latitude DECIMAL(8,6) NOT NULL
);
