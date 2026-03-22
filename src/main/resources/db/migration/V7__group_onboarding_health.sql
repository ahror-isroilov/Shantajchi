ALTER TABLE groups
    ADD COLUMN onboarding_status VARCHAR(20) NOT NULL DEFAULT 'pending'
        CHECK (onboarding_status IN ('pending', 'healthy', 'warning', 'blocked')),
    ADD COLUMN onboarding_notes TEXT,
    ADD COLUMN last_verified_at TIMESTAMPTZ;

CREATE INDEX idx_groups_onboarding ON groups (onboarding_status)
    WHERE active = true;