package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.shantajchi.bot.service.BotMoodService;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Replaces BotTriggerService. Decides what the bot does for every message:
 *
 *   IGNORE          — say and do nothing
 *   REACT_ONLY      — leave an emoji reaction, no text reply
 *   REPLY_ONLY      — send a text reply, no reaction
 *   REPLY_AND_REACT — both
 *
 * All Redis state is namespaced by chatId — multi-tenant safe.
 * Keys: bot:{chatId}:heat, bot:{chatId}:msg_count, etc.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecisionEngine {
    private final StringRedisTemplate redis;
    private final BotResponseService   botResponseService;
    private final ReactionService      reactionService;
    private final ChatContextBuffer    contextBuffer;
    private final BotMoodService botMoodService;

    private static final int    MSG_TARGET_MIN      = 15;
    private static final int    MSG_TARGET_MAX       = 80;
    private static final long   SILENCE_MIN_SEC      = 60L * 30;
    private static final long   SILENCE_MAX_SEC      = 60L * 60L * 48;
    private static final long   COOLDOWN_MIN_SEC     = 60L * 2;
    private static final long   COOLDOWN_MAX_SEC     = 60L * 20;
    private static final int    HEAT_DECAY_PER_MSG   = 2;
    private static final int    HEAT_FIRE_THRESHOLD  = 55;
    private static final double HEAT_MAX_REPLY_PROB  = 0.55;
    private static final double HEAT_MAX_REACT_PROB  = 0.85;

    private static final int    LOW_ENERGY_THRESHOLD = 25;

    private static final List<String> HEAT_WORDS = List.of(
            "bla", "bля", "бля", "sokin", "ahmo", "tentak", "qovoq",
            "it", "eshak", "jinni", "nomard", "yolg'on",
            "sen nima", "siz nima", "o'zing", "gapirma", "bilmaysan",
            "noto'g'ri", "xato", "yolg'onchi",
            "asadbek", "mutalib", "siyosat", "kvartira",
            "cs2", "faceit", "rank",
            "jang", "urishma", "baqir", "bahs"
    );

    private static final Map<String, Integer> HEAT_WEIGHT = new HashMap<>() {{
        put("blja", 15); put("bля", 15); put("бля", 15);
        put("sokin", 18); put("ahmo", 12); put("tentak", 10);
        put("nomard", 14); put("yolg'onchi", 13);
        put("asadbek", 6); put("mutalib", 6);
        put("jang", 10); put("baqir", 10); put("bahs", 7);
    }};

    /**
     * Main decision point. Called for every regular message that isn't
     * a direct mention or reply chain (those always reply).
     */
    public void onMessage(Long groupId, String chatId, Message msg) {
        if (isInCooldown(chatId)) {
            tickHeat(chatId, msg.getText());
            return;
        }

        tickCounterAndHeat(chatId, msg.getText());

        BotAction action = decide(groupId, chatId);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.IGNORE) return;

        if (action == BotAction.REACT_ONLY || action == BotAction.REPLY_AND_REACT) {
            reactionService.reactRandom(chatId, msg.getMessageId());
        }

        if (action == BotAction.REPLY_ONLY || action == BotAction.REPLY_AND_REACT) {
            List<String> context = contextBuffer.getRecentMessages(chatId, 20);
            TriggerReason reason = resolveReason(chatId);
            botResponseService.generateAndSend(groupId, chatId, context, reason);
            resetTriggers(chatId);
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
            List<String> context = contextBuffer.getRecentMessages(chatId, 20);
            botResponseService.generateAndSend(groupId, chatId, context, TriggerReason.SILENCE_WAKER);
            resetTriggers(chatId);
        }
    }

    private BotAction decide(Long groupId, String chatId) {
        int energy = botMoodService.getMood(groupId).getEnergy();

        if (energy < LOW_ENERGY_THRESHOLD) {
            return ThreadLocalRandom.current().nextDouble() < 0.05
                    ? BotAction.REACT_ONLY
                    : BotAction.IGNORE;
        }

        int heat  = getInt(chatId, "heat", 0);
        int count = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());

        double energyMod = energy / 100.0;

        if (heat >= HEAT_FIRE_THRESHOLD) {
            double heatRatio = (double)(heat - HEAT_FIRE_THRESHOLD) / (100 - HEAT_FIRE_THRESHOLD);
            double replyProb  = HEAT_MAX_REPLY_PROB  * heatRatio * energyMod;
            double reactProb  = HEAT_MAX_REACT_PROB  * heatRatio * energyMod;
            double roll = ThreadLocalRandom.current().nextDouble();

            if (roll < replyProb)            return BotAction.REPLY_AND_REACT;
            if (roll < replyProb + reactProb) return BotAction.REACT_ONLY;
        }

        if (count >= target) {
            if (energy >= 60) return BotAction.REPLY_ONLY;
            return ThreadLocalRandom.current().nextDouble() < 0.5
                    ? BotAction.REPLY_ONLY
                    : BotAction.REACT_ONLY;
        }

        if (ThreadLocalRandom.current().nextDouble() < 0.04 * energyMod) {
            return BotAction.REACT_ONLY;
        }

        return BotAction.IGNORE;
    }

    private TriggerReason resolveReason(String chatId) {
        int heat  = getInt(chatId, "heat", 0);
        int count = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());
        if (heat >= HEAT_FIRE_THRESHOLD) return TriggerReason.DRAMA_HEAT;
        if (count >= target)             return TriggerReason.MESSAGE_COUNTER;
        return TriggerReason.MESSAGE_COUNTER;
    }

    private void tickCounterAndHeat(String chatId, String text) {
        increment(chatId, "msg_count");
        if (get(chatId, "msg_target") == null) set(chatId, "msg_target", randomMsgTarget());
        tickHeat(chatId, text);
    }

    private void tickHeat(String chatId, String text) {
        int heat = getInt(chatId, "heat", 0);
        heat = Math.max(0, heat - HEAT_DECAY_PER_MSG);

        if (text != null) {
            String lower = text.toLowerCase();
            for (String word : HEAT_WORDS) {
                if (lower.contains(word)) {
                    heat = Math.min(100, heat + HEAT_WEIGHT.getOrDefault(word, 5));
                }
            }
        }
        set(chatId, "heat", heat);
        log.debug("[DecisionEngine] chatId={} heat={} count={}/{}",
                chatId, heat, get(chatId, "msg_count"), get(chatId, "msg_target"));
    }

    private void resetTriggers(String chatId) {
        long now = Instant.now().getEpochSecond();

        set(chatId, "last_spoke", now);
        set(chatId, "msg_count", 0);
        set(chatId, "msg_target", randomMsgTarget());
        set(chatId, "heat", 0);
        set(chatId, "silence_target", now + randomLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC));
        set(chatId, "cooldown_until", now + randomLong(COOLDOWN_MIN_SEC, COOLDOWN_MAX_SEC));
    }

    private boolean isInCooldown(String chatId) {
        return Instant.now().getEpochSecond() < getLong(chatId, "cooldown_until", 0L);
    }

    private String key(String chatId, String field) {
        return "bot:" + chatId + ":" + field;
    }

    private String get(String chatId, String field) {
        return redis.opsForValue().get(key(chatId, field));
    }

    private void set(String chatId, String field, Object value) {
        redis.opsForValue().set(key(chatId, field), String.valueOf(value));
    }

    private void increment(String chatId, String field) {
        redis.opsForValue().increment(key(chatId, field));
    }

    private int getInt(String chatId, String field, int def) {
        String v = get(chatId, field);
        return v == null ? def : Integer.parseInt(v);
    }

    private long getLong(String chatId, String field, long def) {
        String v = get(chatId, field);
        return v == null ? def : Long.parseLong(v);
    }

    private int randomMsgTarget() {
        return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1);
    }

    private long randomLong(long min, long max) {
        return ThreadLocalRandom.current().nextLong(min, max + 1);
    }
    public enum BotAction {
        IGNORE,
        REACT_ONLY,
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
