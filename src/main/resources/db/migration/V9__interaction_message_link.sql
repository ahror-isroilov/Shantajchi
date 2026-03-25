ALTER TABLE bot_interactions
    ADD COLUMN message_id     BIGINT,
    ADD COLUMN group_username VARCHAR(100);