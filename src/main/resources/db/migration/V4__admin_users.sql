CREATE TABLE admin_users
(
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(100) NOT NULL UNIQUE,
    password_hash TEXT         NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'OWNER'
        CHECK (role IN ('SUPER_ADMIN', 'OWNER')),
    owner_id      BIGINT,
    active        BOOLEAN      NOT NULL DEFAULT true,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_admin_users_owner_id ON admin_users (owner_id)
    WHERE owner_id IS NOT NULL;

COMMENT ON TABLE admin_users IS
    'Dashboard login accounts. SUPER_ADMIN sees all groups. '
        'OWNER sees only groups where groups.owner_id matches their owner_id.';

COMMENT ON COLUMN admin_users.owner_id IS
    'Telegram user ID of the group creator this account manages. '
        'NULL for SUPER_ADMIN.';