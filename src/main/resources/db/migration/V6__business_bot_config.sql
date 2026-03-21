ALTER TABLE registered_bots
    ADD COLUMN business_name        VARCHAR(200),
    ADD COLUMN business_description TEXT,
    ADD COLUMN escalation_contact   VARCHAR(200),
    ADD COLUMN custom_instructions  TEXT;

CREATE TABLE bot_knowledge_items
(
    id                BIGSERIAL PRIMARY KEY,
    registered_bot_id BIGINT       NOT NULL REFERENCES registered_bots (id) ON DELETE CASCADE,
    category          VARCHAR(20)  NOT NULL
        CHECK (category IN ('PRODUCT', 'FAQ', 'POLICY', 'CONTACT', 'HOURS')),
    item_key          VARCHAR(300) NOT NULL,
    item_value        TEXT         NOT NULL,
    active            BOOLEAN      NOT NULL DEFAULT true,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    UNIQUE (registered_bot_id, item_key)
);

CREATE INDEX idx_knowledge_bot_active
    ON bot_knowledge_items (registered_bot_id, active)
    WHERE active = true;

ALTER TABLE registered_bots
    ADD COLUMN communication_style VARCHAR(30);