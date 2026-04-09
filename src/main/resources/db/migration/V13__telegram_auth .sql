ALTER TABLE admin_users
    ADD COLUMN telegram_id   BIGINT UNIQUE,
    ADD COLUMN telegram_name VARCHAR(200);

ALTER TABLE admin_users
    ALTER COLUMN password_hash DROP NOT NULL;

CREATE INDEX idx_admin_users_telegram_id ON admin_users (telegram_id)
    WHERE telegram_id IS NOT NULL;