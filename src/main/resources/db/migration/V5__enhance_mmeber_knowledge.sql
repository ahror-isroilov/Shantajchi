ALTER TABLE member_profiles
    ADD COLUMN IF NOT EXISTS speech_style  TEXT,
    ADD COLUMN IF NOT EXISTS catchphrases  TEXT,
    ADD COLUMN IF NOT EXISTS joke_patterns TEXT;

CREATE TYPE lore_type AS ENUM (
    'INSIDE_JOKE',
    'RECURRING_DRAMA',
    'CATCHPHRASE',
    'GROUP_DYNAMIC'
    );

ALTER TABLE group_lore
    ADD COLUMN IF NOT EXISTS type lore_type NOT NULL DEFAULT 'INSIDE_JOKE';

CREATE TABLE IF NOT EXISTS member_quotes
(
    id          BIGSERIAL PRIMARY KEY,
    group_id    BIGINT      NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    user_id     BIGINT      NOT NULL,
    quote       TEXT        NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_member_quotes_profile
        FOREIGN KEY (group_id, user_id)
            REFERENCES member_profiles (group_id, user_id)
            ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_member_quotes_group_user
    ON member_quotes (group_id, user_id, recorded_at DESC);

CREATE TABLE IF NOT EXISTS conversation_snapshots
(
    group_id        BIGINT      NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    state           VARCHAR(30) NOT NULL,
    momentum        SMALLINT    NOT NULL DEFAULT 0 CHECK (momentum BETWEEN 0 AND 100),
    topic           TEXT,
    hot_participant VARCHAR(100),
    bot_should_join BOOLEAN     NOT NULL DEFAULT FALSE,
    join_reason     TEXT,
    captured_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    PRIMARY KEY (group_id)
);