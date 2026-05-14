package uz.zyrak.service;

import uz.zyrak.gemini.GeminiKeyPool;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.media.MediaDecision;
import uz.zyrak.media.MediaDecision.Mode;
import uz.zyrak.media.MediaGroup;
import uz.zyrak.media.MediaStore;
import uz.zyrak.media.MediaType;
import uz.zyrak.group.GroupConfigService;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class MediaDecisionEngine {

    private final MediaStore         mediaStore;
    private final ChatContextBuffer  contextBuffer;
    private final GroupConfigService groupConfigService;
    private final GeminiKeyPool      keyPool;
    private final String             liteModel;

    // SILENCE_WAKER
    private static final double SILENCE_MEDIA_ONLY_PROB = 0.35;
    // Ambiguous states (Path B result)
    private static final double SENTIMENT_MEDIA_PROB = 0.40;
    // Direct replies
    private static final double DIRECT_MEDIA_PROB = 0.18;

    // Delay ranges (ms)
    private static final int DELAY_SHORT_MIN = 300;
    private static final int DELAY_SHORT_MAX = 800;
    private static final int DELAY_LONG_MIN = 900;
    private static final int DELAY_LONG_MAX = 1800;

    private static final String SENTIMENT_PROMPT = """
            You are classifying the emotional tone of a short chat excerpt.

            Read the messages and return EXACTLY ONE word from this list:
            lmao | roast | cringe | clown | fire | respect | award | aura |
            npc | malades | sad | wtf | awkward | excited | weird | agree |
            disgusted | disappointed | politician | none

            Pick the word that best matches the dominant emotion in the chat.
            Return "none" if no strong emotion is present.
            Output only the single word — nothing else, no punctuation.
            """;

    public MediaDecisionEngine(
            MediaStore mediaStore,
            ChatContextBuffer contextBuffer,
            GroupConfigService groupConfigService,
            GeminiKeyPool keyPool,
            @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModel
    ) {
        this.mediaStore         = mediaStore;
        this.contextBuffer      = contextBuffer;
        this.groupConfigService = groupConfigService;
        this.liteModel          = liteModel;
        this.keyPool            = keyPool;
    }

    public MediaDecision decideProactive(TriggerReason reason, Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();

        if (reason == TriggerReason.SILENCE_WAKER) {
            if (roll() < SILENCE_MEDIA_ONLY_PROB) {
                boolean useVoice = roll() < 0.4;
                MediaType type   = useVoice ? MediaType.VOICE : MediaType.ST;
                MediaGroup group = useVoice
                        ? pickFrom(MediaGroup.wtf, MediaGroup.awkward) : MediaGroup.npc;
                return resolveIfEnabled(Mode.MEDIA_ONLY, type, group, 0, groupId);
            }
            if (roll() < 0.30) {
                return resolveIfEnabled(Mode.TEXT_THEN_MEDIA, MediaType.ST,
                        pickFrom(MediaGroup.npc, MediaGroup.wtf), shortDelay(), groupId);
            }
        }

        return MediaDecision.textOnly();
    }

    public MediaDecision decideForDirectReply(String botReplyText, String chatId, Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();
        if (!groupConfigService.isMediaTypeEnabled(groupId, MediaType.ST)) return MediaDecision.textOnly();
        if (roll() >= DIRECT_MEDIA_PROB) return MediaDecision.textOnly();

        MediaGroup group = scanSentiment(botReplyText, chatId);
        if (group == null) return MediaDecision.textOnly();

        return resolve(Mode.TEXT_THEN_MEDIA, MediaType.ST, group, longDelay());
    }

    public MediaDecision decideAmbiguous(String botReplyText, String chatId, Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();
        if (roll() >= SENTIMENT_MEDIA_PROB) return MediaDecision.textOnly();

        MediaGroup group = scanSentiment(botReplyText, chatId);
        if (group == null) return MediaDecision.textOnly();

        if (!groupConfigService.isMediaTypeEnabled(groupId, MediaType.ST)) return MediaDecision.textOnly();
        return resolve(Mode.TEXT_THEN_MEDIA, MediaType.ST, group, longDelay());
    }

    private MediaGroup scanSentiment(String botReplyText, String chatId) {
        try {
            List<String> recent = contextBuffer.getRecentMessages(chatId, 5);
            StringBuilder sb = new StringBuilder();
            recent.forEach(m -> sb.append(m).append("\n"));
            if (botReplyText != null && !botReplyText.isBlank()) {
                sb.append("Bot: ").append(botReplyText).append("\n");
            }

            Content content = Content.fromParts(
                    Part.fromText(SENTIMENT_PROMPT + "\n\nMessages:\n" + sb)
            );
            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(liteModel, content, null);
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }

            String label = response.text() == null ? "none"
                    : response.text().strip().toLowerCase().replaceAll("[^a-z]", "");

            MediaGroup group = labelToGroup(label);
            log.debug("[MediaDecision] Sentiment scan → label={} group={}", label, group);
            return group;

        } catch (Exception e) {
            log.warn("[MediaDecision] Sentiment scan failed for chatId={}: {}", chatId, e.getMessage());
            return null;
        }
    }

    private MediaGroup labelToGroup(String label) {
        return switch (label) {
            case "lmao" -> MediaGroup.lmao;
            case "roast" -> MediaGroup.roast;
            case "cringe" -> MediaGroup.cringe;
            case "clown" -> MediaGroup.clown;
            case "fire" -> MediaGroup.fire;
            case "respect" -> MediaGroup.respect;
            case "award" -> MediaGroup.award;
            case "aura" -> MediaGroup.aura;
            case "npc" -> MediaGroup.npc;
            case "malades" -> MediaGroup.malades;
            case "sad" -> MediaGroup.sad;
            case "wtf" -> MediaGroup.wtf;
            case "awkward" -> MediaGroup.awkward;
            case "excited" -> MediaGroup.excited;
            case "weird" -> MediaGroup.weird;
            case "agree" -> MediaGroup.agree;
            case "disgusted" -> MediaGroup.disgusted;
            case "disappointed" -> MediaGroup.disappointed;
            case "politician" -> MediaGroup.politician;
            default -> null;
        };
    }

    private MediaDecision resolveIfEnabled(Mode mode, MediaType type, MediaGroup group,
                                           int delayMs, Long groupId) {
        if (!groupConfigService.isMediaTypeEnabled(groupId, type)) {
            log.debug("[MediaDecision] {} disabled for group={} — skipping", type, groupId);
            return MediaDecision.textOnly();
        }
        return resolve(mode, type, group, delayMs);
    }

    private MediaDecision resolve(Mode mode, MediaType type, MediaGroup group, int delayMs) {
        String fileId = mediaStore.randomFileId(type, group);
        if (fileId == null) {
            log.debug("[MediaDecision] No fileId for {}:{} — falling back to TEXT_ONLY", type, group);
            return MediaDecision.textOnly();
        }
        return new MediaDecision(mode, type, group, fileId, delayMs);
    }

    @SafeVarargs
    private <T> T pickFrom(T... options) {
        return options[ThreadLocalRandom.current().nextInt(options.length)];
    }

    private int shortDelay() {
        return ThreadLocalRandom.current().nextInt(DELAY_SHORT_MIN, DELAY_SHORT_MAX + 1);
    }

    private int longDelay() {
        return ThreadLocalRandom.current().nextInt(DELAY_LONG_MIN, DELAY_LONG_MAX + 1);
    }

    private double roll() {
        return ThreadLocalRandom.current().nextDouble();
    }
}
