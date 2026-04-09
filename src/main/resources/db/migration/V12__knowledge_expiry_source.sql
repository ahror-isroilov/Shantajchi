ALTER TABLE bot_knowledge_items
    ADD COLUMN expires_at TIMESTAMPTZ,
    ADD COLUMN source     VARCHAR(20) NOT NULL DEFAULT 'MANUAL';

CREATE INDEX idx_knowledge_expiry
    ON bot_knowledge_items (registered_bot_id, expires_at)
    WHERE active = true AND expires_at IS NOT NULL;