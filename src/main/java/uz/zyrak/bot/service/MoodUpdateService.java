package uz.zyrak.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import uz.zyrak.service.ChatContextBuffer;
import uz.zyrak.service.GeminiService;

import java.time.Duration;
import java.util.List;

@Slf4j
@Service
public class MoodUpdateService {
    private final BotMoodService      botMoodService;
    private final ChatContextBuffer   contextBuffer;
    private final ObjectMapper        objectMapper;
    private final GeminiService       geminiService;
    private final StringRedisTemplate redis;
    private final String              modelId;

    private static final int      UPDATE_EVERY_N_MESSAGES = 30;
    private static final int      ENERGY_DECAY_PER_CYCLE  = 5;
    private static final String   COUNTER_KEY_PREFIX      = "bot:mood_count:";
    private static final Duration COUNTER_TTL             = Duration.ofHours(24);

    public MoodUpdateService(
            BotMoodService botMoodService,
            ChatContextBuffer contextBuffer,
            ObjectMapper objectMapper,
            GeminiService geminiService,
            StringRedisTemplate redis,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.botMoodService = botMoodService;
        this.contextBuffer  = contextBuffer;
        this.objectMapper   = objectMapper;
        this.geminiService  = geminiService;
        this.redis          = redis;
        this.modelId        = modelId;
    }

    @Async("botBackgroundExecutor")
    public void maybeUpdate(Long groupId, String chatId) {
        String counterKey = COUNTER_KEY_PREFIX + groupId;
        Long count = redis.opsForValue().increment(counterKey);
        if (count != null && count == 1) {
            redis.expire(counterKey, COUNTER_TTL);
        }
        if (count != null && count >= UPDATE_EVERY_N_MESSAGES) {
            redis.opsForValue().set(counterKey, "0");
            evaluateMood(groupId, chatId);
        }
    }

    private void evaluateMood(Long groupId, String chatId) {
        try {
            List<String> recentMessages = contextBuffer.getRecentMessages(chatId, 20);

            if (recentMessages.isEmpty()) {
                botMoodService.decayEnergy(groupId, ENERGY_DECAY_PER_CYCLE);
                return;
            }

            String currentMood   = botMoodService.getMood(groupId).getMood();
            int    currentEnergy = botMoodService.getMood(groupId).getEnergy();

            String prompt = buildPrompt(recentMessages, currentMood, currentEnergy);

            GenerateContentResponse response = geminiService.callBackground(
                    modelId, prompt, buildConfig());
            if (response == null) return; // circuit breaker open or no headroom


            JsonNode json = objectMapper.readTree(response.text());

            String newMood   = json.path("mood").asText(currentMood);
            int    newEnergy = json.path("energy").asInt(currentEnergy);
            String reason    = json.path("reason").asText("");

            botMoodService.updateMood(groupId, newMood, newEnergy, reason);

        } catch (Exception e) {
            log.warn("[MoodUpdate] Evaluation failed for group {} — skipping: {}", groupId, e.getMessage());
            botMoodService.decayEnergy(groupId, ENERGY_DECAY_PER_CYCLE);
        }
    }

    private String buildPrompt(List<String> messages, String currentMood, int currentEnergy) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                You are evaluating the mood of a bot in a Telegram group chat.
                The bot's current mood is: %s (energy: %d/100)
                
                Mood options: neutral, amused, engaged, bored, annoyed, tired
                Energy range: 0-100
                
                Guidelines:
                - amused/engaged + higher energy: funny banter, interesting debate, active chat
                - bored/tired + lower energy: repetitive topics, one-word replies, long gaps
                - annoyed: someone being persistently dumb or the conversation going in circles
                - neutral: normal chat, nothing remarkable
                - Energy recovers when chat is interesting, decays when it's dull
                - Don't make big jumps — mood should shift gradually
                
                Recent messages:
                """.formatted(currentMood, currentEnergy));

        messages.forEach(m -> sb.append(m).append("\n"));

        return sb.toString();
    }

    private GenerateContentConfig buildConfig() {
        Schema schema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "mood",   Schema.builder().type("string")
                                .enum_(java.util.List.of("neutral","amused","engaged","bored","annoyed","tired")).build(),
                        "energy", Schema.builder().type("integer").build(),
                        "reason", Schema.builder().type("string").build()
                ))
                .required(java.util.List.of("mood","energy","reason"))
                .build();
        return GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .responseSchema(schema)
                .build();
    }
}