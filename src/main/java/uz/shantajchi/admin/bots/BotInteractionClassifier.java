package uz.shantajchi.admin.bots;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uz.shantajchi.gemini.GeminiKeyPool;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.admin.bots.BotInteraction.Confidence;
import uz.shantajchi.admin.bots.BotInteraction.Intent;
import uz.shantajchi.admin.bots.BotInteraction.Sentiment;

@Slf4j
@Service
public class BotInteractionClassifier {

    private final GeminiKeyPool keyPool;
    private final BotInteractionRepository interactionRepo;
    private final RegisteredBotRepository botRepo;
    private final TelegramClient mainTelegramClient;
    private final ObjectMapper objectMapper;
    private final String liteModelId;

    private static final String PROMPT = """
            Analyze this customer message and the bot's reply. Return ONLY valid JSON, no markdown.

            Customer message: "%s"
            Bot reply: "%s"

            Classify:
            - intent: QUESTION | COMPLAINT | BUY_INTENT | CHIT_CHAT | OTHER
            - sentiment: POSITIVE | NEUTRAL | NEGATIVE | FRUSTRATED
            - was_answered: true if the bot gave a useful, substantive answer — false if it deflected, said it doesn't know, or gave a non-answer
            - confidence: HIGH | LOW — LOW if the bot seemed uncertain or gave a generic response
            - needs_handoff: true if the customer expressed frustration, explicitly asked for a human/manager, or the issue is too complex for a bot

            {
              "intent": "...",
              "sentiment": "...",
              "was_answered": true,
              "confidence": "HIGH",
              "needs_handoff": false
            }
            """;

    public BotInteractionClassifier(
            GeminiKeyPool keyPool,
            BotInteractionRepository interactionRepo,
            RegisteredBotRepository botRepo,
            TelegramClient mainTelegramClient,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModelId
    ) {
        this.keyPool = keyPool;
        this.interactionRepo = interactionRepo;
        this.botRepo = botRepo;
        this.mainTelegramClient = mainTelegramClient;
        this.objectMapper = objectMapper;
        this.liteModelId = liteModelId;
    }

    public void classifyAndSave(Long registeredBotId, Long groupId,
                                Long userId, String userName,
                                String messageText, String botReply,
                                Long messageId, String groupUsername) {
        Thread.ofVirtual().start(() -> {
            try {
                String prompt = PROMPT.formatted(
                        messageText.replace("\"", "'"),
                        botReply.replace("\"", "'"));

                com.google.genai.Client _client = keyPool.acquire();
                GenerateContentResponse response;
                try {
                    response = _client.models.generateContent(liteModelId, prompt, buildConfig());
                } catch (Exception _e) {
                    if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                    throw _e;
                } finally {
                    keyPool.release(_client);
                }

                JsonNode json = objectMapper.readTree(response.text());

                Intent intent = parseEnum(json, "intent", Intent.class, Intent.OTHER);
                Sentiment sentiment = parseEnum(json, "sentiment", Sentiment.class, Sentiment.NEUTRAL);
                boolean wasAnswered = json.path("was_answered").asBoolean(true);
                Confidence confidence = parseEnum(json, "confidence", Confidence.class, Confidence.HIGH);
                boolean needsHandoff = json.path("needs_handoff").asBoolean(false);

                BotInteraction interaction = BotInteraction.builder()
                        .registeredBotId(registeredBotId)
                        .groupId(groupId)
                        .userId(userId)
                        .userName(userName)
                        .messageText(messageText)
                        .intent(intent)
                        .sentiment(sentiment)
                        .wasAnswered(wasAnswered)
                        .confidence(confidence)
                        .needsHandoff(needsHandoff)
                        .messageId(messageId)
                        .groupUsername(groupUsername)
                        .build();

                interactionRepo.save(interaction);
                log.debug("[Classifier] Saved interaction botId={} intent={} sentiment={} handoff={}",
                        registeredBotId, intent, sentiment, needsHandoff);

                if (needsHandoff) {
                    sendHandoffDm(registeredBotId, userName, messageText);
                }

            } catch (Exception e) {
                log.warn("[Classifier] Classification failed for botId={}: {}", registeredBotId, e.getMessage());
            }
        });
    }

    private void sendHandoffDm(Long registeredBotId, String userName, String messageText) {
        try {
            RegisteredBot bot = botRepo.findById(registeredBotId).orElse(null);
            if (bot == null || bot.getOwnerId() == null) return;

            String text = "⚠️ *Handoff needed*\n\n"
                    + "*Bot:* @" + bot.getBotUsername() + "\n"
                    + "*Customer:* " + (userName != null ? userName : "Unknown") + "\n"
                    + "*Message:* " + messageText;

            mainTelegramClient.execute(SendMessage.builder()
                    .chatId(bot.getOwnerId())
                    .text(text)
                    .parseMode("Markdown")
                    .build());

            log.info("[Classifier] Handoff DM sent to owner={} for botId={}", bot.getOwnerId(), registeredBotId);
        } catch (Exception e) {
            log.warn("[Classifier] Handoff DM failed for botId={}: {}", registeredBotId, e.getMessage());
        }
    }

    private <T extends Enum<T>> T parseEnum(JsonNode json, String field,
                                            Class<T> enumClass, T defaultValue) {
        try {
            String val = json.path(field).asText(null);
            if (val == null || val.isBlank()) return defaultValue;
            return Enum.valueOf(enumClass, val.toUpperCase());
        } catch (IllegalArgumentException e) {
            return defaultValue;
        }
    }

    private GenerateContentConfig buildConfig() {
        Schema schema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "intent",       Schema.builder().type("string")
                                .enum_(java.util.List.of("QUESTION","COMPLAINT","BUY_INTENT","CHIT_CHAT","OTHER")).build(),
                        "sentiment",    Schema.builder().type("string")
                                .enum_(java.util.List.of("POSITIVE","NEUTRAL","NEGATIVE","FRUSTRATED")).build(),
                        "was_answered", Schema.builder().type("boolean").build(),
                        "confidence",   Schema.builder().type("string")
                                .enum_(java.util.List.of("HIGH","LOW")).build(),
                        "needs_handoff",Schema.builder().type("boolean").build()
                ))
                .required(java.util.List.of("intent","sentiment","was_answered","confidence","needs_handoff"))
                .build();
        return GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .responseSchema(schema)
                .build();
    }
}