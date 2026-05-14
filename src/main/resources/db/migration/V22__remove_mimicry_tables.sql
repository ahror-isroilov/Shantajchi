-- Remove human-mimicry architecture: dead tables and dead columns

DROP TABLE IF EXISTS conversation_snapshots;
DROP TABLE IF EXISTS member_quotes;
DROP TABLE IF EXISTS bot_mood;

ALTER TABLE member_profiles DROP COLUMN IF EXISTS bot_attitude;
ALTER TABLE member_profiles DROP COLUMN IF EXISTS speech_style;
ALTER TABLE member_profiles DROP COLUMN IF EXISTS catchphrases;
ALTER TABLE member_profiles DROP COLUMN IF EXISTS joke_patterns;
