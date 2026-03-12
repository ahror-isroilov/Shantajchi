package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.shantajchi.bot.service.BotMoodService;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaStore;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Decides what the bot does for every message.
 *
 * Heat scoring is done by Gemini asynchronously — no static word lists.
 * Each incoming message is scored in the background; the score accumulates
 * in Redis and decays over time. When heat crosses a threshold, the bot
 * is more likely to jump in.
 *
 * Actions:
 *   IGNORE          — say and do nothing
 *   REACT_ONLY      — emoji reaction on the message, no text
 *   MEDIA_ONLY      — drop a sticker or GIF silently, no Gemini call
 *   REPLY_ONLY      — text reply (may include a media tag from Gemini)
 *   REPLY_AND_REACT — text reply + emoji reaction
 */
@Slf4j
@Service
public class DecisionEngine {

    private final StringRedisTemplate redis;
    private final BotResponseService  botResponseService;
    private final ReactionService     reactionService;
    private final BotMoodService      botMoodService;
    private final Client              geminiClient;
    private final String              modelId;
    private final ChatContextBuffer   contextBuffer;
    private final MediaStore mediaStore;

    private static final int    MSG_TARGET_MIN      = 15;
    private static final int    MSG_TARGET_MAX      = 80;
    private static final long   SILENCE_MIN_SEC     = 60L * 30;
    private static final long   SILENCE_MAX_SEC     = 60L * 60L * 48;
    private static final long   COOLDOWN_MIN_SEC    = 60L * 2;
    private static final long   COOLDOWN_MAX_SEC    = 60L * 20;
    private static final int    HEAT_FIRE_THRESHOLD = 55;
    private static final int    HEAT_DECAY_PER_MSG  = 3;
    private static final double HEAT_MAX_REPLY_PROB = 0.55;
    private static final double HEAT_MAX_REACT_PROB = 0.85;
    private static final int    LOW_ENERGY_THRESHOLD = 25;

    // Chance that a "reply" slot silently becomes a sticker/GIF drop instead
    private static final double MEDIA_ONLY_PROB = 0.20;

    private static final String HEAT_SCORER_PROMPT = """
            You are a heat scorer for a Telegram group chat.
            Analyze the message and return a single integer from 0 to 30 representing
            how much "drama heat" it adds to the conversation.

            High heat (15-30): direct insults, heated arguments, provocations, someone
            getting personally attacked, strong disagreement, visible anger, roasting
            that has gone too far, someone defending themselves aggressively.

            Medium heat (5-14): mild teasing, light banter, competitive trash talk,
            someone being dismissed, a controversial opinion, sarcasm with an edge.

            Low heat (0-4): normal conversation, questions, greetings, neutral topics,
            jokes without a target, sharing links, agreeing with each other.

            Context of last few messages will be provided. Judge based on the FULL context,
            not just the last message in isolation.

            Reply with ONLY a single integer. Nothing else.
            """;

    public DecisionEngine(
            StringRedisTemplate redis,
            BotResponseService botResponseService,
            ReactionService reactionService,
            BotMoodService botMoodService,
            ChatContextBuffer contextBuffer,
            MediaStore mediaStore,
            Client geminiClient,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.redis             = redis;
        this.botResponseService = botResponseService;
        this.reactionService   = reactionService;
        this.botMoodService    = botMoodService;
        this.contextBuffer     = contextBuffer;
        this.mediaStore        = mediaStore;
        this.geminiClient      = geminiClient;
        this.modelId           = modelId;
    }

    // ── Main entry point ──────────────────────────────────────────────────────

    /**
     * Called for every regular message that isn't a direct mention or reply chain.
     * Heat scoring fires async and never blocks this path.
     */
    public void onMessage(Long groupId, String chatId, Message msg) {
        scoreHeatAsync(chatId, msg.getText());

        if (isInCooldown(chatId)) return;

        increment(chatId, "msg_count");
        if (get(chatId, "msg_target") == null) set(chatId, "msg_target", randomMsgTarget());

        BotAction action = decide(groupId, chatId);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.IGNORE) return;

        if (action == BotAction.REACT_ONLY || action == BotAction.REPLY_AND_REACT) {
            reactionService.reactRandom(chatId, msg.getMessageId());
        }

        switch (action) {
            case REPLY_ONLY, REPLY_AND_REACT -> {
                TriggerReason reason = resolveReason(chatId);
                botResponseService.generateAndSend(groupId, chatId, reason);
                resetTriggers(chatId);
            }
            case MEDIA_ONLY -> {
                MediaGroup group = resolveMediaGroupFromHeat(chatId);
                botResponseService.sendMediaOnly(chatId, group);
                resetTriggers(chatId);
            }
            default -> { /* IGNORE, REACT_ONLY already handled above */ }
        }
    }

    /**
     * Silence waker — called by BotScheduler every 5 minutes per active group.
     */
    public void onSilenceCheck(Long groupId, String chatId) {
        if (isInCooldown(chatId)) return;

        long now      = Instant.now().getEpochSecond();
        long wakeTime = getLong(chatId, "silence_target",
                now + randomLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC));

        if (now >= wakeTime) {
            log.info("[DecisionEngine] Silence waker fired for group={}", groupId);
            botResponseService.generateAndSend(groupId, chatId, TriggerReason.SILENCE_WAKER);
            resetTriggers(chatId);
        }
    }

    // ── Async heat scoring ────────────────────────────────────────────────────

    @Async("botBackgroundExecutor")
    public void scoreHeatAsync(String chatId, String text) {
        if (text == null || text.isBlank()) return;

        try {
            List<String> recent = contextBuffer.getRecentMessages(chatId, 20);
            StringBuilder prompt = new StringBuilder("Recent messages:\n");
            recent.forEach(m -> prompt.append(m).append("\n"));
            prompt.append("\nScore the heat added by the last message above.");

            GenerateContentConfig config = GenerateContentConfig.builder()
                    .systemInstruction(Content.builder()
                            .role("system")
                            .parts(ImmutableList.of(Part.fromText(HEAT_SCORER_PROMPT)))
                            .build())
                    .build();

            GenerateContentResponse response = geminiClient.models.generateContent(
                    modelId,
                    List.of(Content.builder()
                            .role("user")
                            .parts(List.of(Part.fromText(prompt.toString())))
                            .build()),
                    config
            );

            String raw   = response.text().trim();
            int    score = Integer.parseInt(raw.replaceAll("[^0-9]", ""));
            score = Math.min(30, Math.max(0, score));

            int current = getInt(chatId, "heat", 0);
            int newHeat = Math.min(100, Math.max(0, current - HEAT_DECAY_PER_MSG) + score);
            set(chatId, "heat", newHeat);

            log.debug("[DecisionEngine] Heat scored: chatId={} score={} total={}", chatId, score, newHeat);

        } catch (NumberFormatException e) {
            int current = getInt(chatId, "heat", 0);
            set(chatId, "heat", Math.max(0, current - HEAT_DECAY_PER_MSG));
            log.debug("[DecisionEngine] Heat score parse failed for chatId={}, decaying only", chatId);
        } catch (Exception e) {
            log.warn("[DecisionEngine] Heat scoring failed for chatId={}: {}", chatId, e.getMessage());
        }
    }

    // ── Decision logic ────────────────────────────────────────────────────────

    private BotAction decide(Long groupId, String chatId) {
        int energy = botMoodService.getMood(groupId).getEnergy();

        if (energy < LOW_ENERGY_THRESHOLD) {
            return ThreadLocalRandom.current().nextDouble() < 0.05
                    ? BotAction.REACT_ONLY
                    : BotAction.IGNORE;
        }

        int    heat      = getInt(chatId, "heat", 0);
        int    count     = getInt(chatId, "msg_count", 0);
        int    target    = getInt(chatId, "msg_target", randomMsgTarget());
        double energyMod = energy / 100.0;

        if (heat >= HEAT_FIRE_THRESHOLD) {
            double heatRatio = (double)(heat - HEAT_FIRE_THRESHOLD) / (100 - HEAT_FIRE_THRESHOLD);
            double replyProb = HEAT_MAX_REPLY_PROB * heatRatio * energyMod;
            double reactProb = HEAT_MAX_REACT_PROB * heatRatio * energyMod;
            double roll      = ThreadLocalRandom.current().nextDouble();

            if (roll < replyProb)             return maybeMediaOnly(BotAction.REPLY_AND_REACT);
            if (roll < replyProb + reactProb) return BotAction.REACT_ONLY;
        }

        if (count >= target) {
            if (energy >= 60) return maybeMediaOnly(BotAction.REPLY_ONLY);
            return ThreadLocalRandom.current().nextDouble() < 0.5
                    ? maybeMediaOnly(BotAction.REPLY_ONLY)
                    : BotAction.REACT_ONLY;
        }

        // Small random chance — occasionally drop a sticker with no other action
        if (ThreadLocalRandom.current().nextDouble() < 0.04 * energyMod) {
            return ThreadLocalRandom.current().nextDouble() < 0.30
                    ? BotAction.MEDIA_ONLY
                    : BotAction.REACT_ONLY;
        }

        return BotAction.IGNORE;
    }

    /**
     * Randomly promotes a text-reply action to MEDIA_ONLY.
     * Falls back gracefully if the resolved group ends up empty in MediaStore.
     */
    private BotAction maybeMediaOnly(BotAction intended) {
        return ThreadLocalRandom.current().nextDouble() < MEDIA_ONLY_PROB
                ? BotAction.MEDIA_ONLY
                : intended;
    }

    /**
     * Maps current heat to a contextually appropriate MediaGroup.
     * High heat → spicy groups. Low heat → ambient/chill groups.
     */
    private MediaGroup resolveMediaGroupFromHeat(String chatId) {
        int heat = getInt(chatId, "heat", 0);

        if (heat >= HEAT_FIRE_THRESHOLD) {
            MediaGroup[] spicy = {
                    MediaGroup.lmao, MediaGroup.roast, MediaGroup.clown,
                    MediaGroup.wtf,  MediaGroup.lmao,  MediaGroup.cringe
            };
            return spicy[ThreadLocalRandom.current().nextInt(spicy.length)];
        }

        MediaGroup[] chill = {
                MediaGroup.npc,    MediaGroup.aura,    MediaGroup.agree,
                MediaGroup.weird,  MediaGroup.malades, MediaGroup.fire,
                MediaGroup.excited
        };
        return chill[ThreadLocalRandom.current().nextInt(chill.length)];
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private TriggerReason resolveReason(String chatId) {
        int heat   = getInt(chatId, "heat", 0);
        int count  = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());
        if (heat >= HEAT_FIRE_THRESHOLD) return TriggerReason.DRAMA_HEAT;
        if (count >= target)             return TriggerReason.MESSAGE_COUNTER;
        return TriggerReason.MESSAGE_COUNTER;
    }

    private void resetTriggers(String chatId) {
        long now = Instant.now().getEpochSecond();
        set(chatId, "last_spoke",     now);
        set(chatId, "msg_count",      0);
        set(chatId, "msg_target",     randomMsgTarget());
        set(chatId, "heat",           0);
        set(chatId, "silence_target", now + randomLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC));
        set(chatId, "cooldown_until", now + randomLong(COOLDOWN_MIN_SEC, COOLDOWN_MAX_SEC));
    }

    private boolean isInCooldown(String chatId) {
        return Instant.now().getEpochSecond() < getLong(chatId, "cooldown_until", 0L);
    }

    private String key(String chatId, String field)              { return "bot:" + chatId + ":" + field; }
    private String get(String chatId, String field)               { return redis.opsForValue().get(key(chatId, field)); }
    private void   set(String chatId, String field, Object value) { redis.opsForValue().set(key(chatId, field), String.valueOf(value)); }
    private void   increment(String chatId, String field)         { redis.opsForValue().increment(key(chatId, field)); }
    private int    getInt (String chatId, String field, int  def) { String v = get(chatId, field); return v == null ? def : Integer.parseInt(v);  }
    private long   getLong(String chatId, String field, long def) { String v = get(chatId, field); return v == null ? def : Long.parseLong(v);    }
    private int    randomMsgTarget()                              { return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1); }
    private long   randomLong(long min, long max)                 { return ThreadLocalRandom.current().nextLong(min, max + 1); }

    public enum BotAction {
        IGNORE,
        REACT_ONLY,
        MEDIA_ONLY,
        REPLY_ONLY,
        REPLY_AND_REACT
    }

    public enum TriggerReason {
        DRAMA_HEAT,
        MESSAGE_COUNTER,
        SILENCE_WAKER,
        NONE
    }
}