CREATE TABLE IF NOT EXISTS resident_account (
    user_id BIGINT NOT NULL PRIMARY KEY,
    elder_id BIGINT NOT NULL,
    UNIQUE KEY uq_resident_account_elder (elder_id)
);
