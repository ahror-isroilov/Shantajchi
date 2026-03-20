CREATE TABLE registered_bots
(
    id                BIGSERIAL PRIMARY KEY,
    owner_id          BIGINT       NOT NULL,
    bot_token_enc     TEXT         NOT NULL UNIQUE,
    bot_username      VARCHAR(100) NOT NULL,
    bot_name          VARCHAR(200) NOT NULL,
    webhook_secret    VARCHAR(64)  NOT NULL UNIQUE,
    persona_template  VARCHAR(30)  NOT NULL DEFAULT 'SHANTAJOR',
    personality       TEXT,

    group_id          BIGINT,
    group_title       VARCHAR(255),
    group_active      BOOLEAN      NOT NULL DEFAULT false,
    group_last_active TIMESTAMPTZ,

    onboarding_status VARCHAR(20)  NOT NULL DEFAULT 'pending'
        CHECK (onboarding_status IN ('pending', 'healthy', 'warning', 'blocked')),
    onboarding_notes  TEXT,
    last_verified_at  TIMESTAMPTZ,

    active            BOOLEAN      NOT NULL DEFAULT true,
    registered_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_username_no_at CHECK (bot_username NOT LIKE '@%')
);

CREATE INDEX idx_registered_bots_owner_id ON registered_bots (owner_id);
CREATE INDEX idx_registered_bots_active ON registered_bots (active) WHERE active = true;
CREATE INDEX idx_registered_bots_group_id ON registered_bots (group_id) WHERE group_id IS NOT NULL;
CREATE INDEX idx_registered_bots_webhook ON registered_bots (webhook_secret);
CREATE INDEX idx_registered_bots_onboarding ON registered_bots (onboarding_status)
    WHERE active = true AND group_id IS NOT NULL;

COMMENT ON COLUMN registered_bots.bot_token_enc IS
    'AES-256-GCM encrypted Telegram bot token. Encrypt/decrypt via TokenEncryptionService.';
COMMENT ON COLUMN registered_bots.webhook_secret IS
    'Random 32-char hex slug. Webhook URL: /webhook/{secret}. Registered with Telegram via setWebhook.';
COMMENT ON COLUMN registered_bots.persona_template IS
    'Persona type: SHANTAJOR | BUSINESS_ASSISTANT | COMMUNITY_MANAGER | CUSTOM';
COMMENT ON COLUMN registered_bots.group_id IS
    'Telegram chat ID of the single group this bot is assigned to. Null until bot is added to a group.';
COMMENT ON COLUMN registered_bots.onboarding_status IS
    'pending: not yet checked | healthy: receiving messages | warning: member but not admin | blocked: not in group';