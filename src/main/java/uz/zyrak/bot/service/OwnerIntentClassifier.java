package uz.zyrak.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uz.zyrak.gemini.GeminiKeyPool;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.bot.service.OwnerDirectiveService.DirectiveIntent;
import uz.zyrak.group.GroupConfigService;
import uz.zyrak.service.BotResponseService;
import uz.zyrak.admin.subscription.SubscriptionService;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OwnerIntentClassifier {

    private final GeminiKeyPool         keyPool;
    private final OwnerDirectiveService directiveService;
    private final GroupConfigService    groupConfigService;
    private final SubscriptionService   subscriptionService;
    private final ObjectMapper          objectMapper;
    private final String                modelId;

    public OwnerIntentClassifier(
            OwnerDirectiveService directiveService,
            GroupConfigService groupConfigService,
            SubscriptionService subscriptionService,
            ObjectMapper objectMapper,
            GeminiKeyPool keyPool,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.directiveService   = directiveService;
        this.groupConfigService  = groupConfigService;
        this.subscriptionService = subscriptionService;
        this.objectMapper        = objectMapper;
        this.modelId             = modelId;
        this.keyPool             = keyPool;
    }

    private static final String SYSTEM_PROMPT = """
        You are a classifier for a Telegram group bot.
        The group owner sent a message directly to the bot (via mention or reply).
        Decide if it is a behavioral instruction (directive), or just normal chatting.

        INTENT values:
        - ADD           — owner is giving the bot a new behavioral rule about HOW TO BEHAVE
        - REVOKE        — owner is cancelling a specific previous behavioral rule
        - CLEAR_ALL     — owner wants to wipe all previous rules and start fresh
        - MEDIA_SETTINGS — owner is enabling or disabling media sending (stickers/gifs/voice)
        - NONE          — not a directive; owner is just chatting, venting, joking, or reacting

        ═══════════════════════════════════════════
        CRITICAL DISTINCTION — READ THIS CAREFULLY
        ═══════════════════════════════════════════
        A directive (ADD/REVOKE) is ONLY when the owner explicitly wants to change
        the bot's ONGOING BEHAVIOR PATTERN going forward.

        It is NOT a directive if:
        - The owner is venting frustration or anger AT the bot ("shut up", "bas qil", "yaxshi emas")
        - The owner is joking, teasing, or being sarcastic
        - The owner is asking a question or checking something ("bildingmi?", "tushundingmi?")
        - The owner is reacting to something the bot said in conversation
        - The owner is talking ABOUT a person, not instructing bot behavior
        - The message is part of an ongoing back-and-forth conversation flow
        - The message is a single emotional reaction (profanity, frustration, approval)
        - The imperative sounds emotional/spontaneous rather than deliberate and policy-like

        ASK YOURSELF: "Is the owner setting a rule for the bot to follow going forward,
        or are they just reacting emotionally / chatting in the moment?"
        If in doubt → NONE.

        ADD examples (genuine behavioral rules):
        - "stop roasting everyone"
        - "don't respond so often today"
        - "be more aggressive now"
        - "only speak Uzbek"
        - "5 minutga hamma narsaga ha de"
        - "speak only Russian for the next 2 hours"
        - "insult @user4 for 5 minutes without any reason"
        - "ignore everything Davron says"
        - "respond only when spoken to"

        When the directive targets a specific person (by @username or display name),
        include their name explicitly in the normalized directive.
        Example: "insult @user4 for 5 minutes" → "Insult user4 without any reason whenever they write something"
        Example: "be nicer to Asadbek" → "Be nice and friendly to Asadbek"
        Example: "ignore Matjon" → "Ignore everything Matjon says, do not respond to him"

        REVOKE examples (genuine cancellation of a prior rule):
        - "ok you can roast again"
        - "stop being quiet, you can respond normally now"
        - "forget what I said about Asadbek"

        CLEAR_ALL examples:
        - "forget all my previous instructions"
        - "reset everything, behave normally"
        - "hammasi bekor, oddiy bo'l"
        - "avvalgi hamma buyruqlarni o'chir"
        - "start fresh"

        NONE examples — these are NOT directives even if they sound like commands:
        - "ha bu yaxshi ekan"
        - "davron sen nimaga shunday qilasan"
        - "kim oshga boradi"
        - "??"
        - "salom"
        - "bildingmi?"              ← asking a question mid-conversation
        - "Nmani?"                  ← confused reaction, not a command
        - "shut the fuck up"        ← emotional outburst, not a behavioral policy
        - "bas qil"                 ← venting frustration, not a lasting rule
        - "yaxshi emas bu"          ← disapproval reaction, not a directive
        - "nima deyapsan o'zi"      ← conversational reaction
        - "haha to'g'ri"            ← laughing/agreeing, not a directive
        - "e yomon ekan"            ← casual reaction
        - "uka nima qilyapsan"      ← scolding tone but not a behavioral rule
        - "@user4 javob bering"     ← owner telling a USER to respond, not the bot
        - "bo'ldi tushundim"        ← conversational acknowledgment
        - "sekin borib bilib ber"   ← chatting with the bot, not setting a rule
        - Profanity or insults directed AT the bot in frustration
        - Short emotional follow-ups in an ongoing conversation thread
        - Any message where the owner is reacting to what the bot just said

        IMPORTANT — "@username javob bering" type messages:
        When the owner says "@someuser javob bering" or tells another GROUP MEMBER
        (not the bot) to do something, that is NONE — the owner is talking in the group,
        not commanding the bot.

        conflict_keywords: semantic concept words of the new directive for finding contradictions.

        expires_in_minutes: how long the directive should last, in WHOLE MINUTES.
        CRITICAL rules for expires_in_minutes:
        - Always return a whole integer (no decimals)
        - "5 minutes" → 5
        - "2 hours" → 120
        - "1 hour" → 60
        - "30 minutes" → 30
        - "half an hour" → 30
        - "bir soat" → 60
        - "5 daqiqa" → 5
        - "yarim soat" → 30
        - If no duration is mentioned → null

        MEDIA_SETTINGS examples:
        - "sticker yuborma" → stickers=false, gifs=true,  voice=true
        - "gif yuborma"     → stickers=true,  gifs=false, voice=true
        - "ovoz yuborma"    → stickers=true,  gifs=true,  voice=false
        - "media yuborma"   → stickers=false, gifs=false, voice=false
        - "hech qanday media" → stickers=false, gifs=false, voice=false
        - "faqat matn"      → stickers=false, gifs=false, voice=false
        - "sticker yubor"   → stickers=true,  gifs=true,  voice=true  (re-enable)
        - "media yubor"     → stickers=true,  gifs=true,  voice=true  (re-enable all)
        - "only text"       → stickers=false, gifs=false, voice=false
        - "send stickers again" → stickers=true, gifs=true, voice=true

        Reply ONLY with valid JSON, no markdown, no backticks:
        {
          "intent": "ADD | REVOKE | CLEAR_ALL | MEDIA_SETTINGS | NONE",
          "directive": "normalized English instruction, or null",
          "conflict_keywords": ["keyword1", "keyword2"],
          "revocation_keyword": "single keyword for REVOKE matching, or null",
          "expires_in_minutes": integer or null,
          "media_settings": {
            "stickers": true or false,
            "gifs": true or false,
            "voice": true or false
          }
        }
        Note: media_settings is only present when intent is MEDIA_SETTINGS, null otherwise.
        """;

    public boolean classify(Long groupId, Long ownerId, String chatId,
                            String text,
                            BotResponseService botResponseService) {
        if (text == null || text.isBlank()) return false;

        if (!subscriptionService.getActivePlan(ownerId).canUseDirectives()) {
            log.debug("[Classifier] Owner {} on FREE plan — directives not available", ownerId);
            return false;
        }

        try {
            String fullPrompt = SYSTEM_PROMPT + "\n\nOwner message: \"" + text + "\"";

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(modelId, fullPrompt, buildConfig());
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }


            JsonNode json      = objectMapper.readTree(response.text());
            String   intentRaw = json.path("intent").asText("NONE").toUpperCase();

            if (intentRaw.equals("NONE")) return false;

            DirectiveIntent intent;
            try {
                intent = DirectiveIntent.valueOf(intentRaw);
            } catch (IllegalArgumentException e) {
                log.warn("[Classifier] Unknown intent '{}' — treating as NONE", intentRaw);
                return false;
            }

            switch (intent) {

                case CLEAR_ALL -> {
                    int count = directiveService.deactivateAll(groupId);
                    log.info("[Classifier] CLEAR_ALL — removed {} directives in group {}", count, groupId);
                    sendConfirmation(botResponseService, chatId, intent, text, List.of());
                    return true;
                }

                case REVOKE -> {
                    String keyword = json.path("revocation_keyword").asText(null);
                    List<String> revoked = List.of();
                    if (keyword != null && !keyword.isBlank()) {
                        revoked = directiveService.revokeByKeyword(groupId, keyword);
                        log.info("[Classifier] REVOKE keyword='{}' removed {} in group {}",
                                keyword, revoked.size(), groupId);
                    }
                    sendConfirmation(botResponseService, chatId, intent, text, revoked);
                    return true;
                }

                case ADD -> {
                    String directive = json.path("directive").asText(null);
                    if (directive == null || directive.isBlank()) return false;

                    List<String> conflictKeywords = parseStringArray(json.path("conflict_keywords"));

                    // Use expires_in_minutes (integer) — never expires_in_hours which
                    // caused truncation bugs when Gemini returned fractional values
                    OffsetDateTime expiresAt = null;
                    JsonNode expiresNode = json.path("expires_in_minutes");
                    if (!expiresNode.isNull() && !expiresNode.isMissingNode()) {
                        int minutes = expiresNode.asInt(0);
                        if (minutes > 0) {
                            expiresAt = OffsetDateTime.now().plusMinutes(minutes);
                            log.info("[Classifier] Directive expires in {} minutes at {}", minutes, expiresAt);
                        }
                    }

                    List<String> deactivated = directiveService.saveWithConflictResolution(
                            groupId, ownerId, text, directive, conflictKeywords, expiresAt);

                    log.info("[Classifier] ADD '{}' in group {} expires={} conflicts={}",
                            directive, groupId, expiresAt, deactivated.size());
                    sendConfirmation(botResponseService, chatId, intent, text, deactivated);
                    return true;
                }

                case MEDIA_SETTINGS -> {
                    JsonNode ms = json.path("media_settings");
                    if (ms.isMissingNode() || ms.isNull()) return false;

                    boolean stickers = ms.path("stickers").asBoolean(true);
                    boolean gifs     = ms.path("gifs").asBoolean(true);
                    boolean voice    = ms.path("voice").asBoolean(true);

                    groupConfigService.updateMediaSettings(groupId, stickers, gifs, voice);
                    log.info("[Classifier] MEDIA_SETTINGS group={} ST={} GIF={} VOICE={}",
                            groupId, stickers, gifs, voice);
                    sendConfirmation(botResponseService, chatId, intent, text, List.of());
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

    private void sendConfirmation(BotResponseService botResponseService,
                                  String chatId, DirectiveIntent intent,
                                  String rawText, List<String> deactivated) {
        try {
            String msg = directiveService.buildConfirmation(intent, rawText, deactivated);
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

    private GenerateContentConfig buildConfig() {
        Schema mediaSettingsSchema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "stickers", Schema.builder().type("boolean").build(),
                        "gifs",     Schema.builder().type("boolean").build(),
                        "voice",    Schema.builder().type("boolean").build()
                ))
                .build();

        Schema schema = Schema.builder()
                .type("object")
                .properties(java.util.Map.of(
                        "intent",             Schema.builder().type("string")
                                .enum_(java.util.List.of("ADD","REVOKE","CLEAR_ALL","MEDIA_SETTINGS","NONE")).build(),
                        "directive",          Schema.builder().type("string").build(),
                        "conflict_keywords",  Schema.builder().type("array")
                                .items(Schema.builder().type("string").build()).build(),
                        "revocation_keyword", Schema.builder().type("string").build(),
                        "expires_in_minutes", Schema.builder().type("integer").build(),
                        "media_settings",     mediaSettingsSchema
                ))
                .required(java.util.List.of("intent"))
                .build();

        return GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .responseSchema(schema)
                .build();
    }
}