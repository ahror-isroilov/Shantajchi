package uz.shantajchi.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.shantajchi.bot.service.OwnerDirectiveService.DirectiveIntent;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OwnerIntentClassifier {

    private final Client                geminiClient;
    private final OwnerDirectiveService directiveService;
    private final ObjectMapper          objectMapper;
    private final String                modelId;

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

    private static final String SYSTEM_PROMPT = """
            You are a classifier for a Telegram group bot.
            The group owner sent a message directly to the bot (via mention or reply).
            Decide if it is a behavioral instruction (directive), or just normal chatting.
            
            INTENT values:
            - ADD       — owner is giving the bot a new behavioral rule
            - REVOKE    — owner is cancelling a specific previous rule
            - CLEAR_ALL — owner wants to wipe all previous rules and start fresh
            - NONE      — not a directive, owner is just chatting
            
            ADD examples:
            - "stop roasting everyone"
            - "be nicer to Asadbek"
            - "don't respond so often today"
            - "ignore Matjon for a while"
            - "be more aggressive now"
            - "only speak Uzbek"
            
            REVOKE examples:
            - "ok you can roast again"
            - "stop being quiet, you can respond normally now"
            - "forget what I said about Asadbek"
            
            CLEAR_ALL examples:
            - "forget all my previous instructions"
            - "reset everything, behave normally"
            - "hammasi bekor, oddiy bo'l"
            - "avvalgi hamma buyruqlarni o'chir"
            - "start fresh"
            - "ignore everything I told you before"
            
            NONE examples:
            - "ha bu yaxshi ekan"
            - "davron sen nimaga shunday qilasan"
            - "kim oshga boradi"
            - "bro kecha nima bo'ldi"
            - "??"
            - "salom"
            
            conflict_keywords: list of semantic concept words touched by the new directive.
            Used to find contradicting existing directives. Be specific.
            Examples:
            - "stop roasting" → ["roast", "insult", "aggressive"]
            - "be nicer to Asadbek" → ["Asadbek", "nice", "polite"]
            - "respond less often" → ["respond", "frequency", "often", "quiet"]
            - "only speak Uzbek" → ["language", "uzbek", "russian"]
            
            Reply ONLY with valid JSON, no markdown, no backticks:
            {
              "intent": "ADD | REVOKE | CLEAR_ALL | NONE",
              "directive": "normalized English instruction, or null",
              "conflict_keywords": ["keyword1", "keyword2"],
              "revocation_keyword": "single keyword for REVOKE matching, or null",
              "expires_in_hours": number or null
            }
            """;

    /**
     * Classifies the owner's message (text or voice transcription).
     * Handles the full flow: conflict resolution, save, clear, revoke, confirmation.
     *
     * Only called when the owner's message is a mention of or direct reply to the bot.
     *
     * @param groupId  the group this came from
     * @param ownerId  owner's Telegram user ID
     * @param chatId   chat ID as string (for sending confirmation)
     * @param text     raw text or voice transcription
     * @param botResponseService injected to send confirmation back to group
     * @return true if a directive was processed (caller should skip normal flow)
     */
    public boolean classify(Long groupId, Long ownerId, String chatId,
                            String text,
                            uz.shantajchi.service.BotResponseService botResponseService) {
        if (text == null || text.isBlank()) return false;

        try {
            String fullPrompt = SYSTEM_PROMPT + "\n\nOwner message: \"" + text + "\"";

            GenerateContentResponse response = geminiClient.models
                    .generateContent(modelId, fullPrompt, null);

            String raw = response.text().strip();
            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode json = objectMapper.readTree(raw);
            String intentRaw = json.path("intent").asText("NONE").toUpperCase();

            if (intentRaw.equals("NONE")) return false;

            DirectiveIntent intent;
            try {
                intent = DirectiveIntent.valueOf(intentRaw);
            } catch (IllegalArgumentException e) {
                log.warn("[Classifier] Unknown intent '{}' — treating as NONE", intentRaw);
                return false;
            }

            List<String> deactivated = List.of();

            switch (intent) {

                case CLEAR_ALL -> {
                    int count = directiveService.deactivateAll(groupId);
                    log.info("[Classifier] CLEAR_ALL — removed {} directives in group {}", count, groupId);
                    deactivated = List.of();
                    sendConfirmation(botResponseService, chatId, intent, deactivated);
                    return true;
                }

                case REVOKE -> {
                    String keyword = json.path("revocation_keyword").asText(null);
                    if (keyword != null && !keyword.isBlank()) {
                        deactivated = directiveService.revokeByKeyword(groupId, keyword);
                        log.info("[Classifier] REVOKE keyword='{}' removed {} in group {}",
                                keyword, deactivated.size(), groupId);
                    }
                    sendConfirmation(botResponseService, chatId, intent, deactivated);
                    return true;
                }

                case ADD -> {
                    String directive = json.path("directive").asText(null);
                    if (directive == null || directive.isBlank()) return false;

                    List<String> conflictKeywords = parseStringArray(json.path("conflict_keywords"));

                    Integer expiresInHours = json.path("expires_in_hours").isNull()
                            ? null : json.path("expires_in_hours").asInt();
                    OffsetDateTime expiresAt = expiresInHours != null
                            ? OffsetDateTime.now().plusHours(expiresInHours) : null;

                    deactivated = directiveService.saveWithConflictResolution(
                            groupId, ownerId, text, directive, conflictKeywords, expiresAt);

                    log.info("[Classifier] ADD '{}' in group {} (conflicts removed: {})",
                            directive, groupId, deactivated.size());

                    sendConfirmation(botResponseService, chatId, intent, deactivated);
                    return true;
                }
            }

            return false;

        } catch (Exception e) {
            log.warn("[Classifier] Failed for group {} — treating as normal message: {}",
                    groupId, e.getMessage());
            return false;
        }
    }

    private void sendConfirmation(uz.shantajchi.service.BotResponseService botResponseService,
                                  String chatId, DirectiveIntent intent,
                                  List<String> deactivated) {
        try {
            String msg = directiveService.buildConfirmation(intent, deactivated);
            botResponseService.sendText(chatId, msg, null);
        } catch (Exception e) {
            log.warn("[Classifier] Failed to send confirmation: {}", e.getMessage());
        }
    }

    private List<String> parseStringArray(JsonNode node) {
        List<String> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(n -> {
                String s = n.asText(null);
                if (s != null && !s.isBlank()) result.add(s);
            });
        }
        return result;
    }
}