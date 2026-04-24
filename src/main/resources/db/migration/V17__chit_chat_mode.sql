ALTER TABLE registered_bots
    ADD COLUMN chit_chat_mode BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN response_rate  SMALLINT NOT NULL DEFAULT 50
        CONSTRAINT chk_response_rate CHECK (response_rate BETWEEN 0 AND 100);

COMMENT ON COLUMN registered_bots.chit_chat_mode IS
    'When true (CUSTOM persona only), the bot behaves like Zyrak: probabilistic replies,'
    'mood system, conversation state, silence waker. When false, behaves like a business assistant.';

COMMENT ON COLUMN registered_bots.response_rate IS
    'Reply probability cap (0-100) for chit-chat custom bots. '
    'Mirrors GroupConfig.response_rate for Zyrak groups.';