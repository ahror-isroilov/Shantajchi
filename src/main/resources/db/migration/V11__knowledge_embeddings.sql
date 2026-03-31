CREATE EXTENSION IF NOT EXISTS vector;

ALTER TABLE bot_knowledge_items
    ADD COLUMN embedding vector(3072);

CREATE INDEX idx_knowledge_embedding
    ON bot_knowledge_items
        USING ivfflat (embedding vector_cosine_ops)
    WITH (lists = 50)
    WHERE active = true;