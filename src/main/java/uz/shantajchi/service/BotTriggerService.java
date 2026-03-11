package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Smart Trigger Algorithm
 * <p>
 * Three independent trigger systems run in parallel:
 * 1. DramaDetector   — heat-based probabilistic jump-in
 * 2. MessageCounter  — dynamic random Nth-message threshold
 * 3. SilenceWaker    — chaotic dead-chat revival
 * <p>
 * Any trigger that fires calls BotResponseService to generate + send a message,
 * then ALL three systems are reset to new random states.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotTriggerService {

    private final StringRedisTemplate redis;
    private final BotResponseService botResponseService;
    private final ChatContextBuffer contextBuffer;

    // ─── Redis key constants ───────────────────────────────────────────────────
    private static final String KEY_MSG_COUNT = "bot:msg_count";
    private static final String KEY_MSG_TARGET = "bot:msg_target";
    private static final String KEY_LAST_BOT_SPOKE = "bot:last_spoke_epoch";
    private static final String KEY_SILENCE_TARGET = "bot:silence_target";
    private static final String KEY_DRAMA_HEAT = "bot:drama_heat";
    private static final String KEY_COOLDOWN_UNTIL = "bot:cooldown_until";

    // ─── Tuning constants ─────────────────────────────────────────────────────

    // Message counter: bot speaks somewhere between every MIN and MAX messages
    private static final int MSG_TARGET_MIN = 15;
    private static final int MSG_TARGET_MAX = 80;

    // Silence waker: random wake window in seconds (30 min → 72 hours)
    private static final long SILENCE_MIN_SEC = 60L * 30;           //  30 min
    private static final long SILENCE_MAX_SEC = 60L * 60L * 72;     //  72 hours

    // After speaking the bot goes quiet for at least this many seconds
    private static final long COOLDOWN_MIN_SEC = 60L * 2;           //   2 min
    private static final long COOLDOWN_MAX_SEC = 60L * 30;          //  30 min

    // Drama heat decay per message (heat evaporates if chat cools down)
    private static final int HEAT_DECAY_PER_MSG = 3;

    // Heat threshold above which bot may jump in
    private static final int HEAT_FIRE_THRESHOLD = 55;

    // At max heat (100) this is the jump-in probability; scales linearly from threshold
    private static final double HEAT_MAX_JUMP_PROB = 0.70;

    /**
     * Slang / heat words the bot monitors.
     * Sorted loosely: heavy slang → political names → group lore
     */
    private static final List<String> HEAT_WORDS = List.of(
            "bля", "бля", "sokin", "sokin", "ahmo", "tentak", "qovoq", "qovoqbosh",
            "it", "eshak", "jinni", "lo'li", "past", "nomard", "yolg'on",
            // Roast / drama signals
            "sen nima", "siz nima", "o'zing", "o'zing bil", "gapirma", "bilmaysan",
            "noto'g'ri", "xato", "yolg'onchi", "gapini qara",
            // Group-specific heat
            "asadbek", "mutalib", "qori aka", "siyosat", "fohi", "kvartira",
            "qo'shni", "suv oq", "cs2", "faceit", "rank", "reel",
            // Escalation words
            "jang", "urishma", "baqir", "bahs", "janjalchi"
    );

    // Per-word heat contribution (heavier slang = more heat)
    private static final Map<String, Integer> HEAT_WEIGHT = new HashMap<>() {{
        put("bля", 15);
        put("бля", 15);
        put("sokin", 18);
        put("ahmo", 12);
        put("tentak", 10);
        put("jinni", 8);
        put("nomard", 14);
        put("yolg'onchi", 13);
        put("asadbek", 6);
        put("mutalib", 6);
        put("siyosat", 5);
        put("jang", 10);
        put("baqir", 10);
        put("bahs", 7);
    }};

    // ──────────────────────────────────────────────────────────────────────────
    // PUBLIC API — called by your Telegram Update listener
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Main entry point. Call this for every non-command, non-bot-mention message.
     *
     * @param message the raw text of the incoming Telegram message
     * @param chatId  Telegram chat ID (for sending the reply)
     */
    public void onNewMessage(String message, String chatId) {
        // 0. Never fire while in cooldown
        if (isInCooldown()) {
            tickCounterAndHeat(message);
            return;
        }

        // 1. Update rolling state
        tickCounterAndHeat(message);

        // 2. Evaluate all three triggers in priority order
        TriggerReason reason = evaluateTriggers(message);

        if (reason != TriggerReason.NONE) {
            log.info("[BotTrigger] Firing! Reason={}", reason);
            fireBot(chatId, reason);
        }
    }

    /**
     * Scheduled check for silence-waker trigger.
     * Run this every 5 minutes from your @Scheduled task.
     *
     * @param chatId Telegram chat ID
     */
    public void onScheduledSilenceCheck(List<String> chatIds) {
        if (isInCooldown()) return;

        long now = Instant.now().getEpochSecond();
        long wakeTime = getLong(KEY_SILENCE_TARGET, now + randomSilenceDelay());

        if (now >= wakeTime) {
            log.info("[BotTrigger] Silence waker fired after {}s of quiet",
                    now - getLong(KEY_LAST_BOT_SPOKE, now));
            chatIds.forEach(id -> fireBot(id, TriggerReason.SILENCE_WAKER));
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // TRIGGER EVALUATION
    // ──────────────────────────────────────────────────────────────────────────

    private TriggerReason evaluateTriggers(String message) {

        // ── Trigger 1: Drama / Roast Detector ────────────────────────────────
        int heat = getInt(KEY_DRAMA_HEAT, 0);
        if (heat >= HEAT_FIRE_THRESHOLD) {
            double jumpProb = HEAT_MAX_JUMP_PROB
                    * ((double) (heat - HEAT_FIRE_THRESHOLD) / (100 - HEAT_FIRE_THRESHOLD));
            if (ThreadLocalRandom.current().nextDouble() < jumpProb) {
                return TriggerReason.DRAMA_HEAT;
            }
        }

        // ── Trigger 2: Dynamic Message Counter ───────────────────────────────
        int count = getInt(KEY_MSG_COUNT, 0);
        int target = getInt(KEY_MSG_TARGET, randomMsgTarget());
        if (count >= target) {
            return TriggerReason.MESSAGE_COUNTER;
        }

        return TriggerReason.NONE;
    }

    // ──────────────────────────────────────────────────────────────────────────
    // STATE MUTATIONS
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Increments message counter and updates drama heat score.
     */
    private void tickCounterAndHeat(String message) {
        // Increment raw counter
        redis.opsForValue().increment(KEY_MSG_COUNT);

        // Ensure a target exists
        if (redis.opsForValue().get(KEY_MSG_TARGET) == null) {
            setInt(KEY_MSG_TARGET, randomMsgTarget());
        }

        // Update drama heat
        int heat = getInt(KEY_DRAMA_HEAT, 0);

        // Natural decay: chat cools over time
        heat = Math.max(0, heat - HEAT_DECAY_PER_MSG);

        // Add heat from this message
        String lower = message.toLowerCase();
        for (String word : HEAT_WORDS) {
            if (lower.contains(word)) {
                heat = Math.min(100, heat + HEAT_WEIGHT.getOrDefault(word, 5));
            }
        }

        setInt(KEY_DRAMA_HEAT, heat);
        log.debug("[BotTrigger] heat={} counter={}/{}", heat,
                redis.opsForValue().get(KEY_MSG_COUNT),
                redis.opsForValue().get(KEY_MSG_TARGET));
    }

    /**
     * Fires the bot: generates a response, sends it, then resets ALL trigger state.
     */
    private void fireBot(String chatId, TriggerReason reason) {
        try {
            // Build context from the sliding window buffer
            List<String> recentMessages = contextBuffer.getRecentMessages(chatId, 20);
            botResponseService.generateAndSend(chatId, recentMessages, reason);
        } catch (Exception e) {
            log.error("[BotTrigger] Failed to fire bot", e);
            return; // Don't reset — try again next trigger
        }

        resetAllTriggers();
    }

    /**
     * The heart of unpredictability.
     * Every time the bot speaks, EVERYTHING is re-randomised.
     */
    private void resetAllTriggers() {
        long now = Instant.now().getEpochSecond();

        // 1. Mark last spoke time
        redis.opsForValue().set(KEY_LAST_BOT_SPOKE, String.valueOf(now));

        // 2. Reset message counter and assign a fresh random target
        redis.opsForValue().set(KEY_MSG_COUNT, "0");
        redis.opsForValue().set(KEY_MSG_TARGET, String.valueOf(randomMsgTarget()));

        // 3. Reset drama heat completely
        redis.opsForValue().set(KEY_DRAMA_HEAT, "0");

        // 4. Reset silence waker to a brand-new random future epoch
        long nextWake = now + randomSilenceDelay();
        redis.opsForValue().set(KEY_SILENCE_TARGET, String.valueOf(nextWake));

        // 5. Enter cooldown so the bot doesn't spam immediately after
        long cooldownUntil = now + randomCooldown();
        redis.opsForValue().set(KEY_COOLDOWN_UNTIL, String.valueOf(cooldownUntil));

        log.info("[BotTrigger] Reset complete. nextMsgTarget={}, nextWakeIn={}h, cooldownFor={}min",
                redis.opsForValue().get(KEY_MSG_TARGET),
                Duration.ofSeconds(nextWake - now).toHours(),
                Duration.ofSeconds(cooldownUntil - now).toMinutes());
    }

    // ──────────────────────────────────────────────────────────────────────────
    // HELPERS
    // ──────────────────────────────────────────────────────────────────────────

    private boolean isInCooldown() {
        long now = Instant.now().getEpochSecond();
        long cooldown = getLong(KEY_COOLDOWN_UNTIL, 0L);
        return now < cooldown;
    }

    private int randomMsgTarget() {
        return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1);
    }

    private long randomSilenceDelay() {
        return ThreadLocalRandom.current().nextLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC + 1);
    }

    private long randomCooldown() {
        return ThreadLocalRandom.current().nextLong(COOLDOWN_MIN_SEC, COOLDOWN_MAX_SEC + 1);
    }

    private int getInt(String key, int defaultVal) {
        String v = redis.opsForValue().get(key);
        return v == null ? defaultVal : Integer.parseInt(v);
    }

    private long getLong(String key, long defaultVal) {
        String v = redis.opsForValue().get(key);
        return v == null ? defaultVal : Long.parseLong(v);
    }

    private void setInt(String key, int value) {
        redis.opsForValue().set(key, String.valueOf(value));
    }

    // ──────────────────────────────────────────────────────────────────────────
    // ENUMS
    // ──────────────────────────────────────────────────────────────────────────

    public enum TriggerReason {
        DRAMA_HEAT,       // jumped in because roast/drama heat exceeded threshold
        MESSAGE_COUNTER,  // reached the random Nth-message threshold
        SILENCE_WAKER,    // woke up after random silence period
        NONE
    }
}