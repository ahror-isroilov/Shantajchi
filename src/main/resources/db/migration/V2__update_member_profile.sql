ALTER TABLE member_profiles
    ADD COLUMN IF NOT EXISTS username TEXT;

CREATE INDEX IF NOT EXISTS idx_member_profiles_username
    ON member_profiles (group_id, username)
    WHERE username IS NOT NULL;

ALTER TABLE owner_directives
    ADD COLUMN IF NOT EXISTS target_user_id BIGINT;