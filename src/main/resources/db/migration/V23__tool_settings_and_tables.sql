-- V23: Add tool settings to group_config + new tables for warn log and reminders

-- Tool settings columns on group_config
ALTER TABLE group_config
    ADD COLUMN IF NOT EXISTS moderation_enabled      BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS delete_spam_enabled      BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS delete_sensitive_enabled  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS reminders_enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS summarize_enabled         BOOLEAN NOT NULL DEFAULT TRUE;

-- User warn log
CREATE TABLE IF NOT EXISTS user_warn_log (
    id         BIGSERIAL PRIMARY KEY,
    group_id   BIGINT       NOT NULL,
    user_id    BIGINT       NOT NULL,
    reason     TEXT,
    warned_at  TIMESTAMP    NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMP    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_warn_log_group_user
    ON user_warn_log (group_id, user_id, expires_at);

-- Scheduled reminders
CREATE TABLE IF NOT EXISTS scheduled_reminders (
    id               BIGSERIAL PRIMARY KEY,
    group_id         BIGINT       NOT NULL,
    requested_by     BIGINT       NOT NULL,
    target_user_id   BIGINT,
    chat_id          VARCHAR(64)  NOT NULL,
    text             TEXT         NOT NULL,
    trigger_at       TIMESTAMP    NOT NULL,
    recurring        BOOLEAN      NOT NULL DEFAULT FALSE,
    recurrence_rule  TEXT,
    fired            BOOLEAN      NOT NULL DEFAULT FALSE,
    cancelled        BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_reminders_pending
    ON scheduled_reminders (fired, cancelled, trigger_at)
    WHERE fired = FALSE AND cancelled = FALSE;
