CREATE EXTENSION IF NOT EXISTS vector;

ALTER TABLE bot_knowledge_items
    ADD COLUMN embedding vector(768);

CREATE INDEX idx_knowledge_embedding
    ON bot_knowledge_items
        USING hnsw (embedding vector_cosine_ops)
    WHERE active = true;