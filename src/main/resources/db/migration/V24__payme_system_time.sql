ALTER TABLE payme_transactions
    ADD COLUMN payme_system_time BIGINT;

UPDATE payme_transactions SET payme_system_time = payme_time WHERE payme_system_time IS NULL;

ALTER TABLE payme_transactions
    ALTER COLUMN payme_system_time SET NOT NULL;
