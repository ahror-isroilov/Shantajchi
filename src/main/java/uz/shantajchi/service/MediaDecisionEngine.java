package uz.shantajchi.service;


import uz.shantajchi.gemini.GeminiKeyPool;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.shantajchi.media.MediaDecision;
import uz.shantajchi.media.MediaDecision.Mode;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaStore;
import uz.shantajchi.media.MediaType;
import uz.shantajchi.group.GroupConfigService;
import uz.shantajchi.service.ConversationStateService.ConversationState;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Decides what media, if any, to send alongside (or instead of) a text reply.
 * <p>
 * This is the ONLY place that picks media groups and modes. Gemini no longer
 * controls media — the [ST:x] / [GIF:x] / [VOICE:x] tag system is gone.
 * <p>
 * Two decision paths:
 * <p>
 * Path A — Rule-based (ConversationState + TriggerReason)
 * Fast, deterministic, no API call. Used for clear-cut states:
 * ROAST_BATTLE, JOINT_LAUGH, SILENCE_WAKER, and any state with
 * momentum >= 80.
 * <p>
 * Path B — Gemini sentiment scan (async, fires after text is sent)
 * For ambiguous states (CASUAL, BUILDING, DEBATE). Sends the bot's
 * own reply text + last 5 messages to a micro-prompt asking for a
 * single emotion label. Maps that label to a group + probability roll.
 * Uses the lite model — cheapest model, one-word output.
 * <p>
 * Callers:
 * BotResponseService.generateAndSend()   — proactive path, receives state
 * BotResponseService.handleDirectReply() — direct reply path, state may be null
 */
@Slf4j
@Service
public class MediaDecisionEngine {

    private final MediaStore         mediaStore;
    private final ChatContextBuffer  contextBuffer;
    private final GroupConfigService groupConfigService;
    private final GeminiKeyPool      keyPool;
    private final String             liteModel;


    // ROAST_BATTLE
    private static final double ROAST_MEDIA_ONLY_PROB = 0.25; // pure sticker, no text
    private static final double ROAST_TEXT_THEN_MEDIA = 0.55; // text + sticker after
    // JOINT_LAUGH
    private static final double LAUGH_MEDIA_ONLY_PROB = 0.20; // pure GIF drop
    private static final double LAUGH_TEXT_THEN_MEDIA = 0.45;
    // SILENCE_WAKER
    private static final double SILENCE_MEDIA_ONLY_PROB = 0.35; // voice or sticker wakeup
    // BUILDING
    private static final double BUILDING_TEXT_THEN_MEDIA = 0.30;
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

    /**
     * Proactive path — called before text generation.
     * Returns a decision synchronously so BotResponseService knows immediately
     * whether to skip Gemini (MEDIA_ONLY) or proceed with text generation.
     * <p>
     * For ambiguous states, returns TEXT_ONLY here and lets
     * decideAmbiguousAsync() fire after text is sent.
     */
    public MediaDecision decideProactive(ConversationState state, TriggerReason reason,
                                         Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();
        return switch (state.state()) {

            case "ROAST_BATTLE" -> {
                double roll = roll();
                if (roll < ROAST_MEDIA_ONLY_PROB) {
                    yield resolveIfEnabled(Mode.MEDIA_ONLY, pickRoastType(), pickRoastGroup(), 0, groupId);
                }
                if (roll < ROAST_MEDIA_ONLY_PROB + ROAST_TEXT_THEN_MEDIA) {
                    yield resolveIfEnabled(Mode.TEXT_THEN_MEDIA, pickRoastType(), pickRoastGroup(), shortDelay(), groupId);
                }
                yield MediaDecision.textOnly();
            }

            case "JOINT_LAUGH" -> {
                double roll = roll();
                if (roll < LAUGH_MEDIA_ONLY_PROB) {
                    yield resolveIfEnabled(Mode.MEDIA_ONLY, MediaType.GIF, MediaGroup.lmao, 0, groupId);
                }
                if (roll < LAUGH_MEDIA_ONLY_PROB + LAUGH_TEXT_THEN_MEDIA) {
                    MediaType t = roll() < 0.5 ? MediaType.ST : MediaType.GIF;
                    yield resolveIfEnabled(Mode.TEXT_THEN_MEDIA, t, MediaGroup.lmao, shortDelay(), groupId);
                }
                yield MediaDecision.textOnly();
            }

            case "SILENCE_WAKER" -> {
                if (roll() < SILENCE_MEDIA_ONLY_PROB) {
                    boolean useVoice = roll() < 0.4;
                    MediaType type   = useVoice ? MediaType.VOICE : MediaType.ST;
                    MediaGroup group = useVoice
                            ? pickFrom(MediaGroup.wtf, MediaGroup.awkward) : MediaGroup.npc;
                    yield resolveIfEnabled(Mode.MEDIA_ONLY, type, group, 0, groupId);
                }
                if (roll() < 0.30) {
                    yield resolveIfEnabled(Mode.TEXT_THEN_MEDIA, MediaType.ST,
                            pickFrom(MediaGroup.npc, MediaGroup.wtf), shortDelay(), groupId);
                }
                yield MediaDecision.textOnly();
            }

            case "BUILDING" -> {
                if (roll() < BUILDING_TEXT_THEN_MEDIA) {
                    yield resolveIfEnabled(Mode.TEXT_THEN_MEDIA, MediaType.ST,
                            pickFrom(MediaGroup.fire, MediaGroup.excited), shortDelay(), groupId);
                }
                yield MediaDecision.textOnly();
            }

            case "DEBATE" -> {
                if (roll() < 0.20) {
                    yield resolveIfEnabled(Mode.TEXT_THEN_MEDIA, MediaType.ST,
                            pickFrom(MediaGroup.aura, MediaGroup.politician, MediaGroup.respect),
                            shortDelay(), groupId);
                }
                yield MediaDecision.textOnly();
            }

            default -> MediaDecision.textOnly();
        };
    }

    /**
     * Direct-reply path — called after text is generated.
     * Low base probability; uses Gemini sentiment scan on the bot's reply text
     * to pick a contextually matching group.
     *
     * @param botReplyText the text the bot just sent (used as sentiment input)
     * @param chatId       for pulling context messages
     */
    public MediaDecision decideForDirectReply(String botReplyText, String chatId, Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();
        if (!groupConfigService.isMediaTypeEnabled(groupId, MediaType.ST)) return MediaDecision.textOnly();
        if (roll() >= DIRECT_MEDIA_PROB) return MediaDecision.textOnly();

        MediaGroup group = scanSentiment(botReplyText, chatId);
        if (group == null) return MediaDecision.textOnly();

        return resolve(Mode.TEXT_THEN_MEDIA, MediaType.ST, group, longDelay());
    }

    public MediaDecision decideAmbiguous(String botReplyText, String chatId,
                                         ConversationState state, Long groupId) {
        if (groupConfigService.isAllMediaDisabled(groupId)) return MediaDecision.textOnly();
        if (roll() >= SENTIMENT_MEDIA_PROB) return MediaDecision.textOnly();

        MediaGroup group = scanSentiment(botReplyText, chatId);
        if (group == null) return MediaDecision.textOnly();

        boolean preferGif = state.momentum() >= 50 && roll() < 0.3
                && groupConfigService.isMediaTypeEnabled(groupId, MediaType.GIF);
        MediaType type = preferGif ? MediaType.GIF : MediaType.ST;

        if (!groupConfigService.isMediaTypeEnabled(groupId, type)) return MediaDecision.textOnly();
        return resolve(Mode.TEXT_THEN_MEDIA, type, group, longDelay());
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


    /** Resolves media only if the type is enabled in group config. */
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
            // No media in library for this group — fall back to text only
            log.debug("[MediaDecision] No fileId for {}:{} — falling back to TEXT_ONLY", type, group);
            return MediaDecision.textOnly();
        }
        return new MediaDecision(mode, type, group, fileId, delayMs);
    }


    private MediaType pickRoastType() {
        double r = roll();
        if (r < 0.55) return MediaType.ST;
        if (r < 0.80) return MediaType.VOICE;
        return MediaType.GIF;
    }

    private MediaGroup pickRoastGroup() {
        return pickFrom(MediaGroup.roast, MediaGroup.clown, MediaGroup.lmao, MediaGroup.award);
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