ALTER TABLE group_config
    DROP CONSTRAINT IF EXISTS group_config_group_id_fkey,
    ADD CONSTRAINT group_config_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;


ALTER TABLE bot_mood
    DROP CONSTRAINT IF EXISTS bot_mood_group_id_fkey,
    ADD CONSTRAINT bot_mood_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;


ALTER TABLE owner_directives
    DROP CONSTRAINT IF EXISTS owner_directives_group_id_fkey,
    ADD CONSTRAINT owner_directives_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;


ALTER TABLE member_profiles
    DROP CONSTRAINT IF EXISTS member_profiles_group_id_fkey,
    ADD CONSTRAINT member_profiles_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;


ALTER TABLE group_lore
    DROP CONSTRAINT IF EXISTS group_lore_group_id_fkey,
    ADD CONSTRAINT group_lore_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;

ALTER TABLE member_quotes
    DROP CONSTRAINT IF EXISTS member_quotes_group_id_fkey,
    ADD CONSTRAINT member_quotes_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;


ALTER TABLE conversation_snapshots
    DROP CONSTRAINT IF EXISTS conversation_snapshots_group_id_fkey,
    ADD CONSTRAINT conversation_snapshots_group_id_fkey
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE;