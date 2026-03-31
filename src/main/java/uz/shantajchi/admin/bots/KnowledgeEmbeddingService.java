package uz.shantajchi.admin.bots;

import com.google.genai.types.EmbedContentConfig;
import com.google.genai.types.EmbedContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import uz.shantajchi.gemini.GeminiKeyPool;

import java.util.List;

/**
 * Generates and stores embeddings for knowledge base items using gemini-embedding-001.
 * <p>
 * Triggered on every upsertItem() call in BotKnowledgeService.
 * Runs async so it never adds latency to the admin API response.
 * <p>
 * The embedded text is "key: value" — combining both fields gives the
 * model enough semantic context to match against customer questions
 * that may reference either the label or the content.
 */
@Slf4j
@Service
public class KnowledgeEmbeddingService {

    private final GeminiKeyPool keyPool;
    private final BotKnowledgeItemRepository itemRepo;
    private final String embeddingModel;

    private static final int EMBEDDING_DIMENSIONS = 768;

    private static final EmbedContentConfig DOCUMENT_CONFIG = EmbedContentConfig.builder()
            .taskType("RETRIEVAL_DOCUMENT")
            .outputDimensionality(EMBEDDING_DIMENSIONS)
            .build();

    private static final EmbedContentConfig QUERY_CONFIG = EmbedContentConfig.builder()
            .taskType("RETRIEVAL_QUERY")
            .outputDimensionality(EMBEDDING_DIMENSIONS)
            .build();

    public KnowledgeEmbeddingService(
            GeminiKeyPool keyPool,
            BotKnowledgeItemRepository itemRepo,
            @Value("${bot.gemini.embedding-model:gemini-embedding-001}") String embeddingModel
    ) {
        this.keyPool = keyPool;
        this.itemRepo = itemRepo;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Generates and persists an embedding for a single KB item.
     * Called async after every upsert — never blocks the admin API.
     */
    @Async("botBackgroundExecutor")
    public void embedItemAsync(BotKnowledgeItem item) {
        try {
            String text = item.getItemKey() + ": " + item.getItemValue();
            float[] vector = embed(text, DOCUMENT_CONFIG);
            itemRepo.updateEmbedding(item.getId(), toPgLiteral(vector));
            log.debug("[KBEmbed] Embedded item id={} bot={}", item.getId(), item.getRegisteredBotId());
        } catch (Exception e) {
            log.warn("[KBEmbed] Failed to embed item id={}: {}", item.getId(), e.getMessage());
        }
    }

    /**
     * Embeds the customer query for similarity search.
     * Called synchronously on the virtual thread handling the message.
     */
    public float[] embedQuery(String query) {
        return embed(query, QUERY_CONFIG);
    }

    private float[] embed(String text, EmbedContentConfig config) {
        com.google.genai.Client client = keyPool.acquire();
        try {
            EmbedContentResponse response = client.models.embedContent(embeddingModel, text, config);
            List<Float> values = response.embeddings()
                    .orElseThrow(() -> new IllegalStateException("Empty embedding response"))
                    .getFirst()
                    .values()
                    .orElseThrow(() -> new IllegalStateException("No values in embedding"));

            float[] result = new float[values.size()];
            for (int i = 0; i < values.size(); i++) result[i] = values.get(i);
            return result;
        } catch (Exception e) {
            if (e.getMessage() != null && (e.getMessage().contains("429")
                    || e.getMessage().toLowerCase().contains("rate"))) {
                keyPool.reportRateLimit(client);
            }
            throw new RuntimeException("Embedding failed: " + e.getMessage(), e);
        } finally {
            keyPool.release(client);
        }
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
}