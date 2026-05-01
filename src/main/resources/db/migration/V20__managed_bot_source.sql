-- Tracks bots created via the Telegram Managed Bots flow (Bot API 9.6).
-- managed_bot_source = true  → created via native Telegram UI, token fetched by @zyrakuzbot
-- managed_bot_source = false → registered manually by pasting a BotFather token
-- telegram_creator_id        → Telegram user ID of the admin who triggered creation
ALTER TABLE registered_bots
    ADD COLUMN IF NOT EXISTS managed_bot_source   BOOLEAN  NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS telegram_creator_id  BIGINT;