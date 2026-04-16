package uz.zyrak.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.gemini.GeminiKeyPool;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Decision engine for white-label business bots.
 * <p>
 * Two-pass per message:
 * <p>
 * Pass 1 — fast rule-based filter (synchronous, no I/O)
 * Drops obvious noise: per-user cooldown, too-short messages,
 * pure emoji, member-to-member side conversations.
 * <p>
 * Pass 2 — Gemini lite intent classifier (virtual thread, non-blocking)
 * Classifies intent: QUESTION / COMPLAINT / BUY_INTENT / CHIT_CHAT / IGNORE.
 * Only QUESTION, COMPLAINT, and BUY_INTENT trigger a reply.
 * <p>
 * Note: Pass 2 is dispatched via Thread.ofVirtual() rather than @Async to
 * avoid Spring proxy self-invocation issues when calling from within the same bean.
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

    private static final String OFFTOPIC_PREFIX = "biz:offtopic:";
    private static final Duration OFFTOPIC_TTL = Duration.ofMinutes(5);
    private static final int OFFTOPIC_CUTOFF_THRESHOLD = 2;
    private static final String STIFF_COOLDOWN_PREFIX = "biz:stiff:";
    private static final Duration STIFF_COOLDOWN_TTL = Duration.ofMinutes(15);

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
            
            Respond ONLY with valid JSON, no markdown:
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
     * Entry point called from DecisionEngine when ctx.isBusinessPersona() is true
     * OR when ctx.isWhiteLabel() is true (catches bots with ZYRAK default persona).
     * Pass 1 runs synchronously; Pass 2 dispatches on a virtual thread.
     */
    public void onMessage(Long groupId, String chatId, Message msg, BotContext ctx) {
        if (!passesFilter(msg, chatId)) return;

        log.info("[BizDecision] Pass 1 passed. Dispatching classifier. chat={} group={}", chatId, groupId);

        Thread.ofVirtual().start(() -> classifyAndReply(groupId, chatId, msg, ctx));
    }

    /**
     * Synchronously decides whether to reply to a direct engagement (direct mention or reply-to-bot)
     * on a white-label bot. Returns REPLY to proceed, DROP_SILENT to ignore, or CUTOFF when the user
     * crosses the chit-chat threshold and should be put into stiff cooldown with a single public
     * notice message.
     *
     * Runs the same intent classifier used for Pass 2 but with stricter post-processing:
     * legitimate intents (QUESTION / COMPLAINT / BUY_INTENT) reset the offtopic counter;
     * CHIT_CHAT / IGNORE / !relevant increment it and, above threshold, trigger CUTOFF.
     */
    public DirectEngagementDecision decideForDirectEngagement(Long groupId, String chatId,
                                                              Message msg, BotContext ctx) {
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        if (userId == null || !msg.hasText()) return DirectEngagementDecision.REPLY;

        if (isInStiffCooldown(chatId, userId)) {
            log.info("[BizDecision] User {} in stiff cooldown, dropping direct engagement in chat={}",
                    userId, chatId);
            return DirectEngagementDecision.DROP_SILENT;
        }

        try {
            List<String> recent = contextBuffer.getRecentMessages(chatId, 5);
            StringBuilder prompt = new StringBuilder();
            if (!recent.isEmpty()) {
                prompt.append("Recent group messages for context:\n");
                recent.forEach(m -> prompt.append(m).append("\n"));
                prompt.append("\n");
            }
            prompt.append("New message to classify: \"").append(msg.getText()).append("\"");

            GenerateContentResponse response = callClassifier(prompt.toString());
            if (response == null || response.text() == null || response.text().isBlank()) {
                return DirectEngagementDecision.REPLY;
            }

            JsonNode json = objectMapper.readTree(response.text().strip());
            boolean relevant = json.path("relevant").asBoolean(false);
            String intent = json.path("intent").asText("IGNORE");

            log.info("[BizDecision][Direct] chat={} user={} intent={} relevant={} text=\"{}\"",
                    chatId, userId, intent, relevant, truncate(msg.getText(), 60));

            boolean isOffTopic = !relevant || "IGNORE".equals(intent) || "CHIT_CHAT".equals(intent);

            if (!isOffTopic) {
                resetOfftopicCounter(chatId, userId);
                return DirectEngagementDecision.REPLY;
            }

            int count = incrementOfftopicCounter(chatId, userId);
            if (count >= OFFTOPIC_CUTOFF_THRESHOLD) {
                setStiffCooldown(chatId, userId);
                log.info("[BizDecision] User {} crossed offtopic threshold in chat={}, entering stiff cooldown",
                        userId, chatId);
                return DirectEngagementDecision.CUTOFF;
            }

            return DirectEngagementDecision.DROP_SILENT;

        } catch (Exception e) {
            log.warn("[BizDecision] decideForDirectEngagement failed for chat={}: {}",
                    chatId, e.getMessage());
            return DirectEngagementDecision.REPLY;
        }
    }

    // Pass 1 — fast rule-based filter

    private boolean passesFilter(Message msg, String chatId) {
        if (!msg.hasText()) return false;

        String text = msg.getText().trim();
        if (text.isBlank()) return false;

        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        if (userId != null && isUserInCooldown(chatId, userId)) {
            log.debug("[BizDecision] User {} in cooldown for chat={}", userId, chatId);
            return false;
        }

        // Drop pure emoji / symbol lines — no alphabetic characters
        if (text.chars().noneMatch(Character::isLetter)) {
            log.debug("[BizDecision] Dropped emoji-only message in chat={}", chatId);
            return false;
        }

        // Drop very short messages with no question mark
        long wordCount = text.chars().filter(c -> c == ' ').count() + 1;
        if (wordCount < MIN_WORD_COUNT && !text.contains("?")) {
            log.debug("[BizDecision] Dropped short no-question message in chat={}", chatId);
            return false;
        }

        // Drop member-to-member replies (side conversations)
        if (msg.isReply() && msg.getReplyToMessage() != null) {
            var from = msg.getReplyToMessage().getFrom();
            if (from != null && !from.getIsBot()) {
                log.debug("[BizDecision] Dropped member-to-member reply in chat={}", chatId);
                return false;
            }
        }

        return true;
    }

    // Pass 2 — Gemini intent classifier

    private void classifyAndReply(Long groupId, String chatId, Message msg, BotContext ctx) {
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
            String intent = json.path("intent").asText("IGNORE");
            String urgency = json.path("urgency").asText("NORMAL");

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
                        "intent", Schema.builder().type("string")
                                .enum_(List.of("QUESTION", "COMPLAINT", "BUY_INTENT", "CHIT_CHAT", "IGNORE"))
                                .build(),
                        "urgency", Schema.builder().type("string")
                                .enum_(List.of("HIGH", "NORMAL", "LOW"))
                                .build()
                ))
                .required(List.of("relevant", "intent", "urgency"))
                .build();
    }

    private boolean isUserInCooldown(String chatId, Long userId) {
        return redis.hasKey(cooldownKey(chatId, userId));
    }

    private void setUserCooldown(String chatId, Long userId) {
        redis.opsForValue().set(cooldownKey(chatId, userId), "1", USER_COOLDOWN);
    }

    private String cooldownKey(String chatId, Long userId) {
        return COOLDOWN_PREFIX + chatId + ":" + userId;
    }

    private boolean isInStiffCooldown(String chatId, Long userId) {
        return redis.hasKey(stiffCooldownKey(chatId, userId));
    }

    private void setStiffCooldown(String chatId, Long userId) {
        redis.opsForValue().set(stiffCooldownKey(chatId, userId), "1", STIFF_COOLDOWN_TTL);
        redis.delete(offtopicKey(chatId, userId));
    }

    private int incrementOfftopicCounter(String chatId, Long userId) {
        String key = offtopicKey(chatId, userId);
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1) redis.expire(key, OFFTOPIC_TTL);
        return count == null ? 0 : count.intValue();
    }

    private void resetOfftopicCounter(String chatId, Long userId) {
        redis.delete(offtopicKey(chatId, userId));
    }

    private String stiffCooldownKey(String chatId, Long userId) {
        return STIFF_COOLDOWN_PREFIX + chatId + ":" + userId;
    }

    private String offtopicKey(String chatId, Long userId) {
        return OFFTOPIC_PREFIX + chatId + ":" + userId;
    }

    private String truncate(String s, int max) {
        return s == null ? "" : (s.length() <= max ? s : s.substring(0, max) + "\u2026");
    }

    public enum DirectEngagementDecision {
        REPLY,
        DROP_SILENT,
        CUTOFF
    }
}