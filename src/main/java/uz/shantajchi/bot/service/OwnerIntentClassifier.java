package uz.shantajchi.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;

@Slf4j
@Service
public class OwnerIntentClassifier {
    private final Client               geminiClient;
    private final OwnerDirectiveService directiveService;
    private final ObjectMapper objectMapper;
    private final String               modelId;

    public OwnerIntentClassifier(
            OwnerDirectiveService directiveService,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.directiveService = directiveService;
        this.objectMapper     = objectMapper;
        this.modelId          = modelId;
        this.geminiClient     = Client.builder().apiKey(apiKey).build();
    }

    private static final String CLASSIFIER_SYSTEM_PROMPT = """
            You are a classifier for a Telegram group bot.
            The group owner sent a message. Decide if it is a behavioral instruction to the bot,
            or just normal chatting.
            
            DIRECTIVE examples (owner instructing the bot):
            - "stop roasting everyone"
            - "be nicer to Asadbek"
            - "don't respond so often today"
            - "ignore Matjon for a while"
            - "you can be more aggressive now"
            - "ok you can roast again"
            - "stop being so quiet"
            
            NON-DIRECTIVE examples (owner just chatting):
            - "ha bu yaxshi ekan"
            - "davron sen nimaga shunday qilasan"
            - "kim oshga boradi"
            - "bro kecha nima bo'ldi"
            - "??"
            
            Reply ONLY with valid JSON, no markdown, no backticks:
            {
              "is_directive": true or false,
              "directive": "normalized English instruction, or null if not a directive",
              "is_revocation": true or false,
              "revocation_keyword": "key word from the thing being revoked, or null",
              "expires_in_hours": number or null
            }
            """;

    /**
     * @param groupId   the group this message came from
     * @param ownerId   the owner's Telegram user ID
     * @param text      the raw message text
     * @return true if the message was a directive and should not be processed further
     */
    public boolean classify(Long groupId, Long ownerId, String text) {
        try {
            GenerateContentConfig config = GenerateContentConfig.builder()
                    .build();

            String fullPrompt = CLASSIFIER_SYSTEM_PROMPT + "\n\nOwner message: \"" + text + "\"";

            GenerateContentResponse response = geminiClient.models
                    .generateContent(modelId, fullPrompt, config);

            String raw = response.text().strip();

            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode json = objectMapper.readTree(raw);

            boolean isDirective = json.path("is_directive").asBoolean(false);
            if (!isDirective) return false;

            boolean isRevocation = json.path("is_revocation").asBoolean(false);

            if (isRevocation) {
                String keyword = json.path("revocation_keyword").asText(null);
                if (keyword != null) {
                    directiveService.revokeByKeyword(groupId, keyword);
                    log.info("[Classifier] Owner revoked directive keyword='{}' in group {}", keyword, groupId);
                }
                return true;
            }

            String directive = json.path("directive").asText(null);
            if (directive == null || directive.isBlank()) return false;

            Integer expiresInHours = json.path("expires_in_hours").isNull()
                    ? null
                    : json.path("expires_in_hours").asInt();

            OffsetDateTime expiresAt = expiresInHours != null
                    ? OffsetDateTime.now().plusHours(expiresInHours)
                    : null;

            directiveService.save(groupId, ownerId, text, directive, expiresAt);
            log.info("[Classifier] Detected directive in group {}: '{}'", groupId, directive);

            return true;

        } catch (Exception e) {
            log.warn("[Classifier] Classification failed for group {}, treating as normal message: {}",
                    groupId, e.getMessage());
            return false;
        }
    }
}
