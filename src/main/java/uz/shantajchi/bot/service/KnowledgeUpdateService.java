package uz.shantajchi.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import uz.shantajchi.service.ChatContextBuffer;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
@Slf4j
public class KnowledgeUpdateService {
    private final MemberKnowledgeService memberKnowledgeService;
    private final ChatContextBuffer contextBuffer;
    private final ObjectMapper objectMapper;
    private final Client geminiClient;
    private final String modelId;

    private final ConcurrentHashMap<Long, AtomicInteger> counters = new ConcurrentHashMap<>();

    private static final int UPDATE_EVERY_N_MESSAGES = 50;

    public KnowledgeUpdateService(
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer = contextBuffer;
        this.objectMapper = objectMapper;
        this.modelId = modelId;
        this.geminiClient = Client.builder().apiKey(apiKey).build();
    }

    /**
     * Increments per-group counter. Triggers async extraction every N messages.
     *
     * @param groupId  PostgreSQL group ID (== Telegram chat ID for groups)
     * @param chatId   string form of Telegram chat ID for Redis keys
     * @param userId   sender's Telegram user ID — used to anchor observations
     * @param userName sender display name
     */
    @Async("botBackgroundExecutor")
    public void maybeUpdate(Long groupId, String chatId, Long userId, String userName) {
        AtomicInteger counter = counters.computeIfAbsent(groupId, k -> new AtomicInteger(0));
        int count = counter.incrementAndGet();

        if (count >= UPDATE_EVERY_N_MESSAGES) {
            counter.set(0);
            extractAndPersist(groupId, chatId);
        }
    }

    private void extractAndPersist(Long groupId, String chatId) {
        try {
            // Use last 50 msgs for knowledge extraction — wider window than mood
            List<String> messages = contextBuffer.getRecentMessages(chatId, 50);
            if (messages.isEmpty()) return;

            String prompt = buildPrompt(messages);
            GenerateContentResponse response = geminiClient.models
                    .generateContent(modelId, prompt, GenerateContentConfig.builder().build());

            String raw = response.text().strip();
            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode json = objectMapper.readTree(raw);

            JsonNode members = json.path("members");
            if (members.isArray()) {
                for (JsonNode member : members) {
                    String name = member.path("name").asText(null);
                    String traits = member.path("traits").asText(null);
                    String attitude = member.path("bot_attitude").asText(null);

                    if (name != null && !name.isBlank()) {
                        Long syntheticUserId = (long) name.toLowerCase().hashCode();
                        memberKnowledgeService.upsertMember(groupId, syntheticUserId,
                                name, traits, attitude);
                    }
                }
            }

            JsonNode loreArray = json.path("lore");
            if (loreArray.isArray()) {
                for (JsonNode lore : loreArray) {
                    String key = lore.path("key").asText(null);
                    String summary = lore.path("summary").asText(null);
                    if (key != null && summary != null
                            && !key.isBlank() && !summary.isBlank()) {
                        memberKnowledgeService.upsertLore(groupId, key, summary);
                    }
                }
            }

            log.info("[Knowledge] Updated group={}: members={} lore={}",
                    groupId,
                    members.isArray() ? members.size() : 0,
                    loreArray.isArray() ? loreArray.size() : 0);

        } catch (Exception e) {
            log.warn("[Knowledge] Extraction failed for group={}: {}", groupId, e.getMessage());
        }
    }

    private String buildPrompt(List<String> messages) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                You are analysing a Telegram group chat to extract knowledge about its members
                and the group's shared history. The messages are from a close-knit Uzbek group
                who speak in mixed Uzbek/Russian street slang.
                
                Extract ONLY things you actually observed in these messages.
                Omit members or lore you saw nothing new about.
                Be concise — 1 short sentence per trait, 1 sentence per lore entry.
                
                Messages:
                """);

        messages.forEach(m -> sb.append(m).append("\n"));

        sb.append("""
                
                Reply ONLY with valid JSON, no markdown, no backticks:
                {
                  "members": [
                    {
                      "name": "display name as it appears in chat",
                      "traits": "personality in 1 sentence, or null if nothing new",
                      "bot_attitude": "how the bot should treat them in 1 sentence, or null"
                    }
                  ],
                  "lore": [
                    {
                      "key": "snake_case_key e.g. inside_joke or drama_cs2",
                      "summary": "1 sentence summary"
                    }
                  ]
                }
                
                If nothing notable was observed, return: {"members": [], "lore": []}
                """);

        return sb.toString();
    }
}
