ALTER TABLE subscriptions
    ADD COLUMN reminder_3d_sent_at TIMESTAMPTZ,
    ADD COLUMN reminder_2d_sent_at TIMESTAMPTZ,
    ADD COLUMN reminder_1d_sent_at TIMESTAMPTZ;

CREATE INDEX idx_subscriptions_expiring
    ON subscriptions (expires_at)
    WHERE status = 'active' AND expires_at IS NOT NULL;
