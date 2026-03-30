package uz.shantajchi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import com.google.genai.types.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.shantajchi.admin.bots.BotContext;
import uz.shantajchi.gemini.GeminiKeyPool;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Decision engine for white-label business bots.
 *
 * Two-pass per message:
 *
 * Pass 1 — fast rule-based filter (no Gemini, synchronous)
 *   Drops obvious noise: per-user cooldown, too-short messages,
 *   pure emoji, side conversations between members, etc.
 *
 * Pass 2 — Gemini lite intent classifier (async virtual thread)
 *   Classifies intent: QUESTION / COMPLAINT / BUY_INTENT / CHIT_CHAT / IGNORE.
 *   Only QUESTION, COMPLAINT, and BUY_INTENT trigger a reply.
 *
 * Uses per-user cooldown (not per-chat) so the bot never double-fires on
 * rapid consecutive messages from the same person, but can still serve two
 * different users back-to-back without waiting.
 */
@Slf4j
@Service
public class BusinessDecisionEngine {

    private final GeminiKeyPool keyPool;
    private final BotResponseService botResponseService;
    private final ChatContextBuffer contextBuffer;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redis;
    private final String liteModelId;

    private static final Duration USER_COOLDOWN = Duration.ofSeconds(20);
    private static final String COOLDOWN_PREFIX = "biz:cooldown:";
    private static final int MIN_WORD_COUNT = 3;

    private static final String CLASSIFIER_SYSTEM = """
            You are a relevance filter for a business's Telegram group bot.
            A message arrived in the group. Decide if the bot should respond.

            Respond if the message:
            - Asks about products, services, prices, availability, hours, or delivery
            - Expresses a complaint or problem the business should handle
            - Shows purchase intent ("qancha", "buyurtma", "olsa bo'ladimi", "how much", "can I order")
            - Asks a question a business representative would typically answer
            - Is addressed to the group generally in a way the bot could usefully answer

            Do NOT respond if:
            - Members are clearly talking to each other about something unrelated to the business
            - It is a greeting between members with no question
            - It is pure banter, jokes, or reactions between members
            - The complaint or topic is unrelated to this business

            Respond ONLY with valid JSON:
            { "relevant": true, "intent": "QUESTION", "urgency": "NORMAL" }
            """;

    public BusinessDecisionEngine(
            GeminiKeyPool keyPool,
            BotResponseService botResponseService,
            ChatContextBuffer contextBuffer,
            ObjectMapper objectMapper,
            StringRedisTemplate redis,
            @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModelId
    ) {
        this.keyPool = keyPool;
        this.botResponseService = botResponseService;
        this.contextBuffer = contextBuffer;
        this.objectMapper = objectMapper;
        this.redis = redis;
        this.liteModelId = liteModelId;
    }

    /**
     * Entry point called from DecisionEngine when ctx.isBusinessPersona() is true.
     * Pass 1 runs synchronously on the webhook thread (no I/O).
     * Pass 2 is dispatched asynchronously on a virtual thread.
     */
    public void onMessage(Long groupId, String chatId, Message msg, BotContext ctx) {
        if (!passesFilter(msg, chatId)) return;
        classifyAndMaybeReply(groupId, chatId, msg, ctx);
    }

    // Pass 1 — fast rule-based filter

    private boolean passesFilter(Message msg, String chatId) {
        if (!msg.hasText()) return false;

        String text = msg.getText().trim();
        if (text.isBlank()) return false;

        // Drop if per-user cooldown is active
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        if (userId != null && isUserInCooldown(chatId, userId)) {
            log.debug("[BizDecision] User {} in cooldown for chat={}", userId, chatId);
            return false;
        }

        // Drop pure emoji / symbol lines (no alphabetic characters at all)
        if (!text.chars().anyMatch(Character::isLetter)) {
            log.debug("[BizDecision] Dropped emoji-only message in chat={}", chatId);
            return false;
        }

        // Drop very short messages with no question mark — too low signal
        long wordCount = text.chars().filter(c -> c == ' ').count() + 1;
        if (wordCount < MIN_WORD_COUNT && !text.contains("?")) {
            log.debug("[BizDecision] Dropped short no-question message in chat={}", chatId);
            return false;
        }

        // Drop messages that are replies to another member (not the bot) — side conversations
        if (msg.isReply() && msg.getReplyToMessage() != null) {
            var from = msg.getReplyToMessage().getFrom();
            if (from != null && !Boolean.TRUE.equals(from.getIsBot())) {
                log.debug("[BizDecision] Dropped member-to-member reply in chat={}", chatId);
                return false;
            }
        }

        return true;
    }

    // Pass 2 — Gemini intent classifier

    @Async("botBackgroundExecutor")
    public void classifyAndMaybeReply(Long groupId, String chatId, Message msg, BotContext ctx) {
        String text = msg.getText();
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;

        try {
            List<String> recent = contextBuffer.getRecentMessages(chatId, 5);
            StringBuilder prompt = new StringBuilder();

            if (!recent.isEmpty()) {
                prompt.append("Recent group messages for context:\n");
                recent.forEach(m -> prompt.append(m).append("\n"));
                prompt.append("\n");
            }

            prompt.append("New message to classify: \"").append(text).append("\"");

            GenerateContentResponse response = callClassifier(prompt.toString());
            if (response == null) return;

            String raw = response.text();
            if (raw == null || raw.isBlank()) return;

            JsonNode json = objectMapper.readTree(raw.strip());
            boolean relevant = json.path("relevant").asBoolean(false);
            String intent    = json.path("intent").asText("IGNORE");
            String urgency   = json.path("urgency").asText("NORMAL");

            log.info("[BizDecision] chat={} intent={} urgency={} relevant={} text=\"{}\"",
                    chatId, intent, urgency, relevant, truncate(text, 60));

            if (!relevant || "IGNORE".equals(intent) || "CHIT_CHAT".equals(intent)) return;

            botResponseService.handleDirectReply(groupId, msg, ctx);

            if (userId != null) {
                setUserCooldown(chatId, userId);
            }

        } catch (Exception e) {
            log.warn("[BizDecision] Classifier failed for chat={}: {}", chatId, e.getMessage());
        }
    }

    private GenerateContentResponse callClassifier(String prompt) {
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(CLASSIFIER_SYSTEM)))
                        .build())
                .responseMimeType("application/json")
                .responseSchema(buildSchema())
                .build();

        com.google.genai.Client client = keyPool.acquire();
        try {
            return client.models.generateContent(liteModelId, prompt, config);
        } catch (Exception e) {
            if (e.getMessage() != null && (e.getMessage().contains("429")
                    || e.getMessage().toLowerCase().contains("rate"))) {
                keyPool.reportRateLimit(client);
            }
            throw e;
        } finally {
            keyPool.release(client);
        }
    }

    private Schema buildSchema() {
        return Schema.builder()
                .type("object")
                .properties(Map.of(
                        "relevant", Schema.builder().type("boolean").build(),
                        "intent",   Schema.builder().type("string")
                                .enum_(List.of("QUESTION", "COMPLAINT", "BUY_INTENT", "CHIT_CHAT", "IGNORE"))
                                .build(),
                        "urgency",  Schema.builder().type("string")
                                .enum_(List.of("HIGH", "NORMAL", "LOW"))
                                .build()
                ))
                .required(List.of("relevant", "intent", "urgency"))
                .build();
    }

    // Per-user cooldown helpers

    private boolean isUserInCooldown(String chatId, Long userId) {
        return Boolean.TRUE.equals(redis.hasKey(cooldownKey(chatId, userId)));
    }

    private void setUserCooldown(String chatId, Long userId) {
        redis.opsForValue().set(cooldownKey(chatId, userId), "1", USER_COOLDOWN);
    }

    private String cooldownKey(String chatId, Long userId) {
        return COOLDOWN_PREFIX + chatId + ":" + userId;
    }

    private String truncate(String s, int max) {
        return s == null ? "" : (s.length() <= max ? s : s.substring(0, max) + "\u2026");
    }
}