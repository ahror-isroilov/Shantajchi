CREATE TABLE registered_bots
(
    id             BIGSERIAL PRIMARY KEY,
    owner_id       BIGINT       NOT NULL,        -- links to admin_users.owner_id (Telegram user ID)
    bot_token_enc  TEXT         NOT NULL UNIQUE, -- AES-256-GCM encrypted token, base64-encoded
    bot_username   VARCHAR(100) NOT NULL,        -- @TheirBrandBot (no @)
    bot_name       VARCHAR(200) NOT NULL,        -- "Alomir Cafe Assistant"
    webhook_secret VARCHAR(64)  NOT NULL UNIQUE, -- random slug used in /webhook/{secret}
    personality    TEXT,                         -- custom system prompt override (nullable)
    active         BOOLEAN      NOT NULL DEFAULT true,
    registered_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_username_no_at CHECK (bot_username NOT LIKE '@%')
);

CREATE TABLE bot_group_assignments
(
    id                BIGSERIAL PRIMARY KEY,
    registered_bot_id BIGINT      NOT NULL REFERENCES registered_bots (id) ON DELETE CASCADE,
    group_id          BIGINT      NOT NULL, -- Telegram group ID
    group_title       VARCHAR(255),
    onboarding_status VARCHAR(20) NOT NULL DEFAULT 'pending'
        CHECK (onboarding_status IN ('pending', 'healthy', 'warning', 'blocked')),
    onboarding_notes  TEXT,                 -- human-readable explanation of issues
    last_checked_at   TIMESTAMPTZ,
    active            BOOLEAN     NOT NULL DEFAULT true,
    added_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (registered_bot_id, group_id)
);

-- Indexes
CREATE INDEX idx_registered_bots_owner_id ON registered_bots (owner_id);
CREATE INDEX idx_registered_bots_active ON registered_bots (active) WHERE active = true;
CREATE INDEX idx_bot_group_assignments_bot ON bot_group_assignments (registered_bot_id);
CREATE INDEX idx_bot_group_assignments_grp ON bot_group_assignments (group_id);
CREATE INDEX idx_bot_group_health ON bot_group_assignments (onboarding_status)
    WHERE active = true;

COMMENT ON TABLE registered_bots IS
    'White-label bot registrations. Each row is a bot token owned by a business. '
        'One token can be assigned to many groups via bot_group_assignments.';

COMMENT ON COLUMN registered_bots.bot_token_enc IS
    'AES-256-GCM encrypted Telegram bot token. Encrypt/decrypt via TokenEncryptionService.';

COMMENT ON COLUMN registered_bots.webhook_secret IS
    'Random 32-char hex slug. Webhook URL: /webhook/{secret}. '
        'Registered with Telegram via setWebhook on creation.';

COMMENT ON TABLE bot_group_assignments IS
    'Links a registered_bot to a specific Telegram group. '
        'Onboarding health is checked on assignment and on demand.';