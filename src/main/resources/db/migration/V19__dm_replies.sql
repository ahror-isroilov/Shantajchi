-- Enables white-label business bots to respond in private DMs.
-- Available from Business plan and above. Off by default.
ALTER TABLE registered_bots
    ADD COLUMN IF NOT EXISTS dm_replies_enabled BOOLEAN NOT NULL DEFAULT FALSE;