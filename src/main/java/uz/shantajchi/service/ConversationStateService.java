package uz.shantajchi.service;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Produces a lightweight Gemini-powered snapshot of what is happening
 * in the conversation right now.
 * <p>
 * Fires every SNAPSHOT_EVERY_N_MESSAGES messages (async, never blocks the
 * update handler). Result is written to Redis with a 10-minute TTL so
 * DecisionEngine can read it instantly with zero latency.
 * <p>
 * Snapshot fields:
 * state           — ROAST_BATTLE | JOINT_LAUGH | DEBATE | CASUAL | DEAD | BUILDING
 * momentum        — 0-100, how fast the energy is rising
 * topic           — what they're talking about right now
 * hot_participant — whoever is driving the energy (or null)
 * bot_should_join — Gemini's opinion on whether the bot should jump in
 * join_reason     — why (or null)
 */
@Slf4j
@Service
public class ConversationStateService {

    private final ChatContextBuffer contextBuffer;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Client geminiClient;
    private final String modelId;

    private final ConcurrentHashMap<Long, AtomicInteger> counters = new ConcurrentHashMap<>();

    private static final int SNAPSHOT_EVERY_N_MESSAGES = 15;
    private static final Duration SNAPSHOT_TTL = Duration.ofMinutes(10);
    private static final String STATE_KEY_PREFIX = "bot:conv_state:";

    private static final String SNAPSHOT_PROMPT = """
            You are analysing a live Telegram group chat to determine the current
            conversational state. The group is a close-knit Uzbek friend group.
            
            Read the recent messages carefully and output a snapshot.
            
            state — pick exactly one:
              ROAST_BATTLE  : two or more people actively going at each other with insults
              JOINT_LAUGH   : whole group laughing together at the same thing
              DEBATE        : genuine argument about a topic (not personal)
              CASUAL        : normal low-energy chatter, no clear direction
              DEAD          : conversation has basically stopped
              BUILDING      : energy is rising, conversation is accelerating toward something
            
            momentum — integer 0-100:
              How fast is the energy changing? 0 = static, 100 = exploding right now.
            
            topic — 1 short phrase describing what they are talking about. Be specific.
              Good: "Davron's failed bet on CS2 match"
              Bad: "general conversation"
            
            hot_participant — name of whoever is driving the energy most right now.
              Null if it is evenly distributed or nobody is notable.
            
            bot_should_join — true if the bot jumping in would feel natural and funny right now.
              Be selective. True only for ROAST_BATTLE (momentum > 50), JOINT_LAUGH,
              or BUILDING (momentum > 65). False for CASUAL and DEAD.
            
            join_reason — 1 short sentence explaining WHY the bot should join, or null.
            
            Reply ONLY with valid JSON, no markdown, no backticks:
            {
              "state": "...",
              "momentum": 0-100,
              "topic": "...",
              "hot_participant": "name or null",
              "bot_should_join": true or false,
              "join_reason": "reason or null"
            }
            """;

    public ConversationStateService(
            ChatContextBuffer contextBuffer,
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.light-model-id:gemini-2.0-flash}") String modelId
    ) {
        this.contextBuffer = contextBuffer;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.modelId = modelId;
        this.geminiClient = Client.builder().apiKey(apiKey).build();
    }


    /**
     * Called by TelegramUpdateListener on every message.
     * Fires the async snapshot every SNAPSHOT_EVERY_N_MESSAGES messages.
     */
    @Async("botBackgroundExecutor")
    public void maybeSnapshot(Long groupId, String chatId) {
        AtomicInteger counter = counters.computeIfAbsent(groupId, k -> new AtomicInteger(0));
        if (counter.incrementAndGet() >= SNAPSHOT_EVERY_N_MESSAGES) {
            counter.set(0);
            takeSnapshot(groupId, chatId);
        }
    }


    /**
     * Returns the current conversation state from Redis.
     * Returns a CASUAL/0 default if no snapshot exists yet.
     * Never calls Gemini — Redis only.
     */
    public ConversationState getCurrent(Long groupId) {
        String key = STATE_KEY_PREFIX + groupId;
        String json = redis.opsForValue().get(key);
        if (json == null) return ConversationState.defaultState();

        try {
            JsonNode node = objectMapper.readTree(json);
            return new ConversationState(
                    node.path("state").asText("CASUAL"),
                    node.path("momentum").asInt(0),
                    node.path("topic").asText(null),
                    node.path("hot_participant").asText(null),
                    node.path("bot_should_join").asBoolean(false),
                    node.path("join_reason").asText(null)
            );
        } catch (Exception e) {
            log.warn("[ConvState] Failed to parse cached state for group={}: {}", groupId, e.getMessage());
            return ConversationState.defaultState();
        }
    }

    private void takeSnapshot(Long groupId, String chatId) {
        try {
            List<String> recent = contextBuffer.getRecentMessages(chatId, 20);
            if (recent.isEmpty()) return;

            StringBuilder prompt = new StringBuilder("Recent messages:\n");
            recent.forEach(m -> prompt.append(m).append("\n"));
            prompt.append("\nNow produce the snapshot.");

            GenerateContentResponse response = geminiClient.models.generateContent(
                    modelId,
                    SNAPSHOT_PROMPT + "\n\n" + prompt,
                    GenerateContentConfig.builder().build()
            );

            String raw = response.text().strip();
            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode node = objectMapper.readTree(raw);
            String state = node.path("state").asText("CASUAL");

            redis.opsForValue().set(STATE_KEY_PREFIX + groupId, raw, SNAPSHOT_TTL);

            log.info("[ConvState] Snapshot: group={} state={} momentum={} join={}",
                    groupId, state,
                    node.path("momentum").asInt(0),
                    node.path("bot_should_join").asBoolean(false));

        } catch (Exception e) {
            log.warn("[ConvState] Snapshot failed for group={}: {}", groupId, e.getMessage());
        }
    }

    public record ConversationState(
            String state,
            int momentum,
            String topic,
            String hotParticipant,
            boolean botShouldJoin,
            String joinReason
    ) {
        public static ConversationState defaultState() {
            return new ConversationState("CASUAL", 0, null, null, false, null);
        }

        public boolean is(String s) {
            return state.equalsIgnoreCase(s);
        }

        public boolean isHot() {
            return momentum >= 60;
        }

        public boolean isExploding() {
            return momentum >= 80;
        }
    }
}
