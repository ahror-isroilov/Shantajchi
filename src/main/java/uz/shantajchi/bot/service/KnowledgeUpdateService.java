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
    private final ChatContextBuffer      contextBuffer;
    private final ObjectMapper           objectMapper;
    private final Client                 geminiClient;
    private final String                 modelId;

    private final ConcurrentHashMap<Long, AtomicInteger> counters = new ConcurrentHashMap<>();

    private static final int UPDATE_EVERY_N_MESSAGES = 50;

    public KnowledgeUpdateService(
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer          = contextBuffer;
        this.objectMapper           = objectMapper;
        this.modelId                = modelId;
        this.geminiClient           = Client.builder().apiKey(apiKey).build();
    }

    @Async("botBackgroundExecutor")
    public void maybeUpdate(Long groupId, String chatId) {
        AtomicInteger counter = counters.computeIfAbsent(groupId, k -> new AtomicInteger(0));
        if (counter.incrementAndGet() >= UPDATE_EVERY_N_MESSAGES) {
            counter.set(0);
            extractAndPersist(groupId, chatId);
        }
    }

    private void extractAndPersist(Long groupId, String chatId) {
        try {
            List<String> messages = contextBuffer.getRecentMessages(chatId, 80);
            if (messages.isEmpty()) return;

            String prompt = buildPrompt(messages);
            GenerateContentResponse response = geminiClient.models
                    .generateContent(modelId, prompt, GenerateContentConfig.builder().build());

            String raw = response.text().strip();
            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode json = objectMapper.readTree(raw);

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
                
                Reply ONLY with valid JSON, no markdown, no backticks:
                {
                  "members": [
                    {
                      "name": "display name exactly as it appears in chat",
                      "traits": "personality in 1 sentence, or null",
                      "bot_attitude": "how the bot should treat them, or null",
                      "speech_style": "how they write in 1-2 sentences, or null",
                      "catchphrases": ["word1", "phrase2"],
                      "joke_patterns": "type of humor in 1 sentence, or null",
                      "characteristic_quote": "verbatim message or null"
                    }
                  ],
                  "lore": [
                    {
                      "key": "snake_case_key",
                      "summary": "1 sentence",
                      "type": "INSIDE_JOKE | RECURRING_DRAMA | CATCHPHRASE | GROUP_DYNAMIC"
                    }
                  ]
                }
                
                If nothing notable was observed: {"members": [], "lore": []}
                """);

        return sb.toString();
    }

    private String nullIfBlank(String s) {
        return (s == null || s.isBlank() || s.equals("null")) ? null : s;
    }
}