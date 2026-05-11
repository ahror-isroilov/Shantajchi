CREATE TABLE payme_transactions (
    id           BIGSERIAL PRIMARY KEY,
    payme_id     VARCHAR(24) UNIQUE NOT NULL,
    user_id      BIGINT NOT NULL,
    plan         VARCHAR(20) NOT NULL,
    amount_tiyin BIGINT NOT NULL,
    state        INTEGER NOT NULL DEFAULT 1,
    reason       INTEGER,
    payme_time   BIGINT NOT NULL,
    perform_time BIGINT,
    cancel_time  BIGINT,
    created_at   TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_payme_tx_user  ON payme_transactions(user_id);
CREATE INDEX idx_payme_tx_time  ON payme_transactions(payme_time);
CREATE INDEX idx_payme_tx_state ON payme_transactions(state);
