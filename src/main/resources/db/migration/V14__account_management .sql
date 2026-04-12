ALTER TABLE admin_users
    ADD COLUMN display_name         VARCHAR(200),
    ADD COLUMN scheduled_delete_at  TIMESTAMPTZ;

CREATE INDEX idx_admin_users_scheduled_delete
    ON admin_users (scheduled_delete_at)
    WHERE scheduled_delete_at IS NOT NULL;