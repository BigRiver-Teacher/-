CREATE TABLE IF NOT EXISTS resident_voice_request (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  elder_id BIGINT NOT NULL,
  request_kind VARCHAR(24) NOT NULL,
  transcript VARCHAR(240) NOT NULL,
  alert_id BIGINT NULL,
  task_id BIGINT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_resident_voice_alert (alert_id),
  KEY idx_resident_voice_task (task_id),
  KEY idx_resident_voice_person (elder_id, id)
);
