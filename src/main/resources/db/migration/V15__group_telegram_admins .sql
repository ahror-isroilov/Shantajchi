CREATE TABLE group_telegram_admins
(
    group_id         BIGINT      NOT NULL,
    telegram_user_id BIGINT      NOT NULL,
    role             VARCHAR(20) NOT NULL CHECK (role IN ('creator', 'administrator')),
    synced_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id, telegram_user_id)
);

CREATE INDEX idx_gta_telegram_user ON group_telegram_admins (telegram_user_id);
CREATE INDEX idx_gta_group ON group_telegram_admins (group_id);

COMMENT
ON TABLE group_telegram_admins IS
    'Mirrors the Telegram group admin list. Synced automatically when the bot is added '
    'to a group and kept up-to-date via chat_member updates. '
    'telegram_user_id has no FK to admin_users — the user may not have a dashboard account yet.';