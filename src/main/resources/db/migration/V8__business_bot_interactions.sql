CREATE TABLE bot_interactions
(
    id                BIGSERIAL PRIMARY KEY,
    registered_bot_id BIGINT      NOT NULL REFERENCES registered_bots (id) ON DELETE CASCADE,
    group_id          BIGINT      NOT NULL,
    user_id           BIGINT,
    user_name         VARCHAR(255),
    message_text      TEXT        NOT NULL,
    intent            VARCHAR(20) NOT NULL DEFAULT 'OTHER'
        CHECK (intent IN ('QUESTION', 'COMPLAINT', 'BUY_INTENT', 'CHIT_CHAT', 'OTHER')),
    sentiment         VARCHAR(20) NOT NULL DEFAULT 'NEUTRAL'
        CHECK (sentiment IN ('POSITIVE', 'NEUTRAL', 'NEGATIVE', 'FRUSTRATED')),
    was_answered      BOOLEAN     NOT NULL DEFAULT true,
    confidence        VARCHAR(10) NOT NULL DEFAULT 'HIGH'
        CHECK (confidence IN ('HIGH', 'LOW')),
    needs_handoff     BOOLEAN     NOT NULL DEFAULT false,
    occurred_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_interactions_bot_occurred ON bot_interactions (registered_bot_id, occurred_at DESC);
CREATE INDEX idx_interactions_unanswered ON bot_interactions (registered_bot_id, occurred_at DESC) WHERE was_answered = false OR confidence = 'LOW';
CREATE INDEX idx_interactions_handoff ON bot_interactions (registered_bot_id, needs_handoff, occurred_at DESC) WHERE needs_handoff = true;
CREATE INDEX idx_interactions_sentiment ON bot_interactions (registered_bot_id, sentiment, occurred_at DESC);