package uz.shantajchi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uz.shantajchi.gemini.GeminiKeyPool;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
public class ConversationStateService {

    private final ChatContextBuffer contextBuffer;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;
    private final GeminiKeyPool keyPool;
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
            
            momentum — integer 0-100
            topic — 1 short phrase. Be specific. E.g. "Davron's failed CS2 bet"
            hot_participant — name driving energy most, or null
            bot_should_join — true only for ROAST_BATTLE (momentum>50), JOINT_LAUGH, BUILDING (momentum>65)
            join_reason — 1 sentence why, or null
            """;

    public ConversationStateService(
            ChatContextBuffer contextBuffer,
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            GeminiKeyPool keyPool,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.contextBuffer = contextBuffer;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.modelId = modelId;
        this.keyPool = keyPool;
    }

    // ── Trigger ───────────────────────────────────────────────────────────────

    @Async("botBackgroundExecutor")
    public void maybeSnapshot(Long groupId, String chatId) {
        AtomicInteger counter = counters.computeIfAbsent(groupId, k -> new AtomicInteger(0));
        if (counter.incrementAndGet() >= SNAPSHOT_EVERY_N_MESSAGES) {
            counter.set(0);
            takeSnapshot(groupId, chatId);
        }
    }

    public ConversationState getCurrent(Long groupId) {
        String json = redis.opsForValue().get(STATE_KEY_PREFIX + groupId);

        if (json == null) {
            json = recoverFromDb(groupId);
        }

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

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(
                        modelId,
                        SNAPSHOT_PROMPT + "\n\n" + prompt,
                        buildConfig()
                );
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }

            String raw = response.text().strip();
            JsonNode node = objectMapper.readTree(raw);
            String state = node.path("state").asText("CASUAL");
            int momentum = node.path("momentum").asInt(0);

            redis.opsForValue().set(STATE_KEY_PREFIX + groupId, raw, SNAPSHOT_TTL);

            persistToDb(groupId, node);

            log.info("[ConvState] Snapshot: group={} state={} momentum={} join={}",
                    groupId, state, momentum,
                    node.path("bot_should_join").asBoolean(false));

        } catch (Exception e) {
            log.warn("[ConvState] Snapshot failed for group={}: {}", groupId, e.getMessage());
        }
    }


    private void persistToDb(Long groupId, JsonNode node) {
        try {
            jdbc.update("""
                            INSERT INTO conversation_snapshots
                                (group_id, state, momentum, topic, hot_participant, bot_should_join, join_reason, captured_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                            ON CONFLICT (group_id) DO UPDATE SET
                                state           = EXCLUDED.state,
                                momentum        = EXCLUDED.momentum,
                                topic           = EXCLUDED.topic,
                                hot_participant = EXCLUDED.hot_participant,
                                bot_should_join = EXCLUDED.bot_should_join,
                                join_reason     = EXCLUDED.join_reason,
                                captured_at     = NOW()
                            """,
                    groupId,
                    node.path("state").asText("CASUAL"),
                    (short) node.path("momentum").asInt(0),
                    nullIfEmpty(node.path("topic").asText(null)),
                    nullIfEmpty(node.path("hot_participant").asText(null)),
                    node.path("bot_should_join").asBoolean(false),
                    nullIfEmpty(node.path("join_reason").asText(null))
            );
        } catch (Exception e) {
            log.warn("[ConvState] DB persist failed for group={}: {}", groupId, e.getMessage());
        }
    }

    private String recoverFromDb(Long groupId) {
        try {
            return jdbc.queryForObject("""
                    SELECT row_to_json(s)::text
                    FROM (
                        SELECT state, momentum, topic, hot_participant, bot_should_join, join_reason
                        FROM conversation_snapshots
                        WHERE group_id = ?
                    ) s
                    """, String.class, groupId);
        } catch (Exception e) {
            return null; // no row or DB unavailable — fall through to default
        }
    }

    private String nullIfEmpty(String s) {
        return (s == null || s.isBlank() || s.equals("null")) ? null : s;
    }

    private GenerateContentConfig buildConfig() {
        Schema schema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "state",           Schema.builder().type("string")
                                .enum_(java.util.List.of(
                                        "ROAST_BATTLE","JOINT_LAUGH","DEBATE","CASUAL","DEAD","BUILDING")).build(),
                        "momentum",        Schema.builder().type("integer").build(),
                        "topic",           Schema.builder().type("string").build(),
                        "hot_participant", Schema.builder().type("string").build(),
                        "bot_should_join", Schema.builder().type("boolean").build(),
                        "join_reason",     Schema.builder().type("string").build()
                ))
                .required(java.util.List.of("state","momentum","bot_should_join"))
                .build();
        return GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .responseSchema(schema)
                .build();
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