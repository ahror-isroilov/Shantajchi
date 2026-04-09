package uz.zyrak.admin.bots;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * Retrieves the most semantically relevant KB items for a given customer query
 * using pgvector cosine similarity.
 * <p>
 * Two-stage filtering:
 * 1. Cosine similarity >= threshold (default 0.70) — hard relevance gate
 * 2. Top-N by score — caps context size injected into Gemini
 * <p>
 * Falls back gracefully (returns empty list) if embeddings are unavailable,
 * letting the caller fall through to full KB injection — no regression.
 */
@Slf4j
@Service
public class SemanticKnowledgeRetriever {

    private final JdbcTemplate jdbc;
    private final KnowledgeEmbeddingService embeddingService;
    private final BotKnowledgeItemRepository itemRepo;
    private final double similarityThreshold;
    private final int topN;

    public SemanticKnowledgeRetriever(
            JdbcTemplate jdbc,
            KnowledgeEmbeddingService embeddingService,
            BotKnowledgeItemRepository itemRepo,
            @Value("${bot.knowledge.similarity-threshold:0.70}") double similarityThreshold,
            @Value("${bot.knowledge.top-n:5}") int topN
    ) {
        this.jdbc = jdbc;
        this.embeddingService = embeddingService;
        this.itemRepo = itemRepo;
        this.similarityThreshold = similarityThreshold;
        this.topN = topN;
    }

    /**
     * Returns the top-N most relevant KB items for the given customer query.
     * Returns empty list if nothing clears the similarity threshold — caller
     * should then fall back to full KB injection.
     */
    public List<BotKnowledgeItem> findRelevant(Long registeredBotId, String query) {
        try {
            float[] queryVector = embeddingService.embedQuery(query);
            String pgVector = toPgLiteral(queryVector);

            List<Long> ids = jdbc.queryForList(
                    """
                            SELECT id
                            FROM   bot_knowledge_items
                            WHERE  registered_bot_id = ?
                              AND  active = true
                              AND  embedding IS NOT NULL
                              AND  (expires_at IS NULL OR expires_at > NOW())
                              AND  1 - (embedding <=> ?::vector) >= ?
                            ORDER BY embedding <=> ?::vector
                            LIMIT  ?
                            """,
                    Long.class,
                    registeredBotId, pgVector, similarityThreshold, pgVector, topN
            );

            if (ids.isEmpty()) {
                log.debug("[KBSearch] No match above threshold={} for bot={} query=\"{}\"",
                        similarityThreshold, registeredBotId, truncate(query, 60));
                return Collections.emptyList();
            }

            List<BotKnowledgeItem> items = itemRepo.findAllById(ids);
            log.info("[KBSearch] bot={} matched={} for query=\"{}\"",
                    registeredBotId, items.size(), truncate(query, 60));
            return items;

        } catch (Exception e) {
            log.warn("[KBSearch] Vector search failed bot={}: {}", registeredBotId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Returns true if this bot has at least one embedded item.
     * Used to decide whether semantic retrieval is available.
     */
    public boolean hasEmbeddings(Long registeredBotId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bot_knowledge_items " +
                        "WHERE registered_bot_id = ? AND active = true AND embedding IS NOT NULL " +
                        "AND (expires_at IS NULL OR expires_at > NOW())",
                Integer.class, registeredBotId);
        return count != null && count > 0;
    }

    private String toPgLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    private String truncate(String s, int max) {
        return s == null ? "" : (s.length() <= max ? s : s.substring(0, max) + "…");
    }
}