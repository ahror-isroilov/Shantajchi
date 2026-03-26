ALTER TABLE admin_users
    ADD COLUMN locale VARCHAR(5) NOT NULL DEFAULT 'uz'
        CHECK (locale IN ('uz', 'ru'));

CREATE TABLE subscriptions (
                               id           BIGSERIAL PRIMARY KEY,
                               owner_id     BIGINT       NOT NULL,
                               plan         VARCHAR(20)  NOT NULL
                                   CHECK (plan IN ('FREE','PRO','BUSINESS','ENTERPRISE')),
                               status       VARCHAR(20)  NOT NULL DEFAULT 'active'
                                   CHECK (status IN ('active','expired','cancelled')),
                               started_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
                               expires_at   TIMESTAMPTZ,
                               notes        TEXT,
                               created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX idx_subscriptions_active_owner
    ON subscriptions (owner_id)
    WHERE status = 'active';

CREATE INDEX idx_subscriptions_owner ON subscriptions (owner_id);

-- Seed FREE plan for all existing owners
INSERT INTO subscriptions (owner_id, plan, status)
SELECT DISTINCT owner_id, 'FREE', 'active'
FROM admin_users
WHERE owner_id IS NOT NULL
  AND role = 'OWNER';