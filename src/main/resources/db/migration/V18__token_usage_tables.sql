-- Per API-key, per-model daily token usage (persistent, survives Redis restart)
CREATE TABLE api_key_token_usage
(
    id                 BIGSERIAL PRIMARY KEY,
    key_hash           VARCHAR(20)    NOT NULL,
    model_id           VARCHAR(80)    NOT NULL,
    usage_date         DATE           NOT NULL DEFAULT CURRENT_DATE,
    prompt_tokens      BIGINT         NOT NULL DEFAULT 0,
    output_tokens      BIGINT         NOT NULL DEFAULT 0,
    search_tokens      BIGINT         NOT NULL DEFAULT 0,
    search_queries     INT            NOT NULL DEFAULT 0,
    call_count         INT            NOT NULL DEFAULT 0,
    estimated_cost_usd NUMERIC(12, 6) NOT NULL DEFAULT 0,
    CONSTRAINT uq_key_model_date UNIQUE (key_hash, model_id, usage_date)
);

CREATE INDEX idx_api_key_token_usage_date ON api_key_token_usage (usage_date DESC);
CREATE INDEX idx_api_key_token_usage_key  ON api_key_token_usage (key_hash, usage_date DESC);

-- Per scope (group or bot) daily token usage
CREATE TABLE scope_token_usage
(
    id             BIGSERIAL PRIMARY KEY,
    scope_type     VARCHAR(10) NOT NULL, -- 'group' or 'bot'
    scope_id       BIGINT      NOT NULL,
    model_id       VARCHAR(80) NOT NULL,
    usage_date     DATE        NOT NULL DEFAULT CURRENT_DATE,
    prompt_tokens  BIGINT      NOT NULL DEFAULT 0,
    output_tokens  BIGINT      NOT NULL DEFAULT 0,
    search_tokens  BIGINT      NOT NULL DEFAULT 0,
    call_count     INT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_scope_model_date UNIQUE (scope_type, scope_id, model_id, usage_date)
);

CREATE INDEX idx_scope_token_usage_scope ON scope_token_usage (scope_type, scope_id, usage_date DESC);
CREATE INDEX idx_scope_token_usage_date  ON scope_token_usage (usage_date DESC);

COMMENT ON TABLE api_key_token_usage IS
    'Daily token usage per API key per model. Persisted from Redis on every Gemini call. '
    'Survives Redis restarts and provides historical billing data.';

COMMENT ON TABLE scope_token_usage IS
    'Daily token usage per group or bot per model. '
    'Used for per-owner usage display on the dashboard.';