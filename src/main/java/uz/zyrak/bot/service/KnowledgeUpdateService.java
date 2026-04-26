package uz.zyrak.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uz.zyrak.gemini.GeminiKeyPool;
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

@Service
@Slf4j
public class KnowledgeUpdateService {

    private final MemberKnowledgeService memberKnowledgeService;
    private final ChatContextBuffer      contextBuffer;
    private final ObjectMapper           objectMapper;
    private final GeminiService          geminiService;
    private final StringRedisTemplate    redis;
    private final String                 modelId;

    private static final int      UPDATE_EVERY_N_MESSAGES = 50;
    private static final String   COUNTER_KEY_PREFIX      = "bot:knowledge_count:";
    private static final Duration COUNTER_TTL             = Duration.ofHours(24);

    public KnowledgeUpdateService(
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer,
            ObjectMapper objectMapper,
            GeminiService geminiService,
            StringRedisTemplate redis,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer          = contextBuffer;
        this.objectMapper           = objectMapper;
        this.geminiService          = geminiService;
        this.redis                  = redis;
        this.modelId                = modelId;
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
            extractAndPersist(groupId, chatId);
        }
    }

    private void extractAndPersist(Long groupId, String chatId) {
        try {
            List<String> messages = contextBuffer.getRecentMessages(chatId, 80);
            if (messages.isEmpty()) return;

            String prompt = buildPrompt(messages);
            GenerateContentResponse response = geminiService.callBackground(
                    modelId, prompt, buildConfig());
            if (response == null) return; // circuit breaker open

            JsonNode json = objectMapper.readTree(response.text());

            int memberCount = 0;
            int loreCount   = 0;

            JsonNode members = json.path("members");
            if (members.isArray()) {
                for (JsonNode m : members) {
                    String name = m.path("name").asText(null);
                    if (name == null || name.isBlank()) continue;

                    Long syntheticUserId = (long) name.toLowerCase().hashCode();

                    memberKnowledgeService.upsertMember(
                            groupId,
                            syntheticUserId,
                            name,
                            null, // username — not available from message text extraction
                            nullIfBlank(m.path("traits").asText(null)),
                            nullIfBlank(m.path("bot_attitude").asText(null)),
                            nullIfBlank(m.path("speech_style").asText(null)),
                            nullIfBlank(m.path("catchphrases").asText(null)),
                            nullIfBlank(m.path("joke_patterns").asText(null))
                    );

                    String quote = nullIfBlank(m.path("characteristic_quote").asText(null));
                    if (quote != null) {
                        memberKnowledgeService.addQuote(groupId, syntheticUserId, quote);
                    }

                    memberCount++;
                }
            }

            JsonNode loreArray = json.path("lore");
            if (loreArray.isArray()) {
                for (JsonNode l : loreArray) {
                    String key     = nullIfBlank(l.path("key").asText(null));
                    String summary = nullIfBlank(l.path("summary").asText(null));
                    String type    = nullIfBlank(l.path("type").asText(null));
                    if (key == null || summary == null) continue;
                    memberKnowledgeService.upsertLore(groupId, key, summary, type);
                    loreCount++;
                }
            }

            log.info("[Knowledge] Updated group={}: members={} lore={}", groupId, memberCount, loreCount);

        } catch (Exception e) {
            log.warn("[Knowledge] Extraction failed for group={}: {}", groupId, e.getMessage());
        }
    }


    private String buildPrompt(List<String> messages) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                You are analysing a Telegram group chat to build a detailed profile of its members
                and the group's shared culture. The messages are from a close-knit Uzbek friend
                group who speak mixed Uzbek/Russian street slang.
                
                Extract ONLY things you actually observed in these messages.
                Omit members you saw nothing new about. Be concise and specific.
                
                For "speech_style": describe HOW they write — sentence length, punctuation habits,
                language mixing, use of caps, emoji patterns. Be specific, not generic.
                  Good: "Very short bursts. Mixes Russian every other sentence. Almost no punctuation."
                  Bad: "Casual and informal."
                
                For "catchphrases": extract their actual recurring words/phrases as a JSON array.
                  Example: ["bro","davay","nima gap bro","malades"]
                  Only include phrases that appeared multiple times. Empty array if none.
                
                For "joke_patterns": describe the TYPE of humor they use.
                  Good: "Self-deprecating. Uses silence as punchline. References past group drama."
                  Bad: "Has a sense of humor."
                
                For "characteristic_quote": pick ONE verbatim message that best captures how they
                talk. Must be word-for-word from the messages above. Null if nothing stands out.
                
                For lore "type": pick one of INSIDE_JOKE, RECURRING_DRAMA, CATCHPHRASE, GROUP_DYNAMIC.
                
                Messages:
                """);

        messages.forEach(m -> sb.append(m).append("\n"));

        sb.append("""
                
                If nothing notable was observed: {"members": [], "lore": []}
                """);

        return sb.toString();
    }

    private GenerateContentConfig buildConfig() {
        Schema memberSchema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "name",                Schema.builder().type("string").build(),
                        "traits",              Schema.builder().type("string").build(),
                        "bot_attitude",        Schema.builder().type("string").build(),
                        "speech_style",        Schema.builder().type("string").build(),
                        "catchphrases",        Schema.builder().type("array")
                                .items(Schema.builder().type("string").build()).build(),
                        "joke_patterns",       Schema.builder().type("string").build(),
                        "characteristic_quote",Schema.builder().type("string").build()
                ))
                .required(java.util.List.of("name"))
                .build();

        Schema loreSchema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "key",     Schema.builder().type("string").build(),
                        "summary", Schema.builder().type("string").build(),
                        "type",    Schema.builder().type("string")
                                .enum_(java.util.List.of(
                                        "INSIDE_JOKE","RECURRING_DRAMA","CATCHPHRASE","GROUP_DYNAMIC")).build()
                ))
                .required(java.util.List.of("key","summary","type"))
                .build();

        Schema schema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "members", Schema.builder().type("array").items(memberSchema).build(),
                        "lore",    Schema.builder().type("array").items(loreSchema).build()
                ))
                .required(java.util.List.of("members","lore"))
                .build();

        return GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .responseSchema(schema)
                .build();
    }

    private String nullIfBlank(String s) {
        return (s == null || s.isBlank() || s.equals("null")) ? null : s;
    }
}