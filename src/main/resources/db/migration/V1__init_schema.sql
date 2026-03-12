CREATE TABLE groups (
                        id             BIGSERIAL    PRIMARY KEY,
                        group_id       BIGINT       NOT NULL UNIQUE,
                        owner_id       BIGINT       NOT NULL,
                        title          VARCHAR(255),
                        language       VARCHAR(10)  NOT NULL DEFAULT 'uz',
                        active         BOOLEAN      NOT NULL DEFAULT TRUE,
                        added_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
                        last_active_at TIMESTAMPTZ
);

CREATE TABLE group_config (
                              id            BIGSERIAL    PRIMARY KEY,
                              group_id      BIGINT       NOT NULL UNIQUE REFERENCES groups (group_id) ON DELETE CASCADE,
                              bot_name      VARCHAR(100) NOT NULL DEFAULT 'Shantajchi',
                              base_mood     VARCHAR(50)  NOT NULL DEFAULT 'neutral',
                              response_rate SMALLINT     NOT NULL DEFAULT 50 CHECK (response_rate BETWEEN 0 AND 100),
                              custom_prompt TEXT,
                              updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE bot_mood (
                          id         BIGSERIAL    PRIMARY KEY,
                          group_id   BIGINT       NOT NULL UNIQUE REFERENCES groups (group_id) ON DELETE CASCADE,
                          mood       VARCHAR(50)  NOT NULL DEFAULT 'neutral',
                          energy     SMALLINT     NOT NULL DEFAULT 60 CHECK (energy BETWEEN 0 AND 100),
                          reason     TEXT,
                          updated_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE owner_directives (
                                  id         BIGSERIAL    PRIMARY KEY,
                                  group_id   BIGINT       NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
                                  owner_id   BIGINT       NOT NULL,
                                  raw_text   TEXT         NOT NULL,
                                  directive  TEXT         NOT NULL,
                                  active     BOOLEAN      NOT NULL DEFAULT TRUE,
                                  issued_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
                                  expires_at TIMESTAMPTZ,
                                  revoked_at TIMESTAMPTZ
);

CREATE INDEX idx_owner_directives_group_active
    ON owner_directives (group_id, active)
    WHERE active = TRUE;

CREATE TABLE member_profiles (
                                 group_id     BIGINT       NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
                                 user_id      BIGINT       NOT NULL,
                                 name         VARCHAR(100),
                                 traits       TEXT,
                                 bot_attitude VARCHAR(50)  NOT NULL DEFAULT 'neutral',
                                 last_updated TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
                                 PRIMARY KEY (group_id, user_id)
);

CREATE TABLE group_lore (
                            group_id     BIGINT       NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
                            key          VARCHAR(100) NOT NULL,
                            summary      TEXT         NOT NULL,
                            last_updated TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
                            PRIMARY KEY (group_id, key)
);