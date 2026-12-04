CREATE TABLE IF NOT EXISTS companion_conversation (
  id VARCHAR(36) PRIMARY KEY,
  student_id VARCHAR(64) NOT NULL,
  active_generation_id VARCHAR(36),
  version BIGINT NOT NULL DEFAULT 0
);
