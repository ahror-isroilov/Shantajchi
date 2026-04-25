package uz.zyrak.gemini;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.subscription.SubscriptionPlan;

import java.time.Duration;

/**
 * Tracks Gemini token usage in Redis and enforces per-scope daily token budgets.
 *
 * Redis key scheme:
 *   gemini:tokens:key:{keyHash}:prompt  — 24h rolling prompt token total per API key
 *   gemini:tokens:key:{keyHash}:output  — 24h rolling output token total per API key
 *   gemini:tokens:group:{groupId}       — 24h rolling token total for a Zyrak group
 *   gemini:tokens:bot:{botId}           — 24h rolling token total for a white-label bot
 *   gemini:cooldown:group:{groupId}     — presence = group in 1h token cooldown
 *   gemini:cooldown:bot:{botId}         — presence = bot in 1h token cooldown
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsageTracker {

    private static final String KEY_PROMPT  = "gemini:tokens:key:%s:prompt";
    private static final String KEY_OUTPUT  = "gemini:tokens:key:%s:output";
    private static final String GROUP_TOKENS = "gemini:tokens:group:%d";
    private static final String BOT_TOKENS   = "gemini:tokens:bot:%d";
    private static final String GROUP_COOLDOWN = "gemini:cooldown:group:%d";
    private static final String BOT_COOLDOWN   = "gemini:cooldown:bot:%d";

    private static final Duration TOKEN_TTL    = Duration.ofHours(24);
    private static final Duration COOLDOWN_TTL = Duration.ofHours(1);

    private final StringRedisTemplate redis;

    /**
     * Records token usage from a Gemini response.
     * Increments per-key, per-group, and per-bot counters.
     * Enforces the scope budget and sets a cooldown if exceeded.
     *
     * @param keyHash      API key identifier
     * @param groupId      Zyrak group ID (null for white-label only calls)
     * @param botId        white-label bot ID (null for Zyrak calls)
     * @param plan         subscription plan of the scope owner (for budget lookup)
     * @param promptTokens prompt token count from response metadata
     * @param outputTokens output token count from response metadata
     */
    public void recordUsage(String keyHash, Long groupId, Long botId,
                            SubscriptionPlan plan,
                            int promptTokens, int outputTokens) {
        int total = promptTokens + outputTokens;
        if (total <= 0) return;

        // Per-key counters
        incrementWithTtl(KEY_PROMPT.formatted(keyHash), promptTokens, TOKEN_TTL);
        incrementWithTtl(KEY_OUTPUT.formatted(keyHash), outputTokens, TOKEN_TTL);

        // Per-scope counters + budget check
        long budget = plan != null ? plan.dailyTokenBudget() : SubscriptionPlan.FREE.dailyTokenBudget();

        if (groupId != null) {
            long used = incrementWithTtl(GROUP_TOKENS.formatted(groupId), total, TOKEN_TTL);
            if (used >= budget && !isGroupInCooldown(groupId)) {
                setGroupCooldown(groupId);
                log.warn("[TokenTracker] Group={} hit daily token budget ({} tokens). Cooldown for 1h.", groupId, used);
            }
        }

        if (botId != null) {
            long used = incrementWithTtl(BOT_TOKENS.formatted(botId), total, TOKEN_TTL);
            if (used >= budget && !isBotInCooldown(botId)) {
                setBotCooldown(botId);
                log.warn("[TokenTracker] Bot={} hit daily token budget ({} tokens). Cooldown for 1h.", botId, used);
            }
        }
    }

    public boolean isGroupInCooldown(Long groupId) {
        return groupId != null && Boolean.TRUE.equals(redis.hasKey(GROUP_COOLDOWN.formatted(groupId)));
    }

    public boolean isBotInCooldown(Long botId) {
        return botId != null && Boolean.TRUE.equals(redis.hasKey(BOT_COOLDOWN.formatted(botId)));
    }

    public void setGroupCooldown(Long groupId) {
        redis.opsForValue().set(GROUP_COOLDOWN.formatted(groupId), "1", COOLDOWN_TTL);
    }

    public void setBotCooldown(Long botId) {
        redis.opsForValue().set(BOT_COOLDOWN.formatted(botId), "1", COOLDOWN_TTL);
    }

    public long getGroupTokensUsed(Long groupId) {
        return getLong(GROUP_TOKENS.formatted(groupId));
    }

    public long getBotTokensUsed(Long botId) {
        return getLong(BOT_TOKENS.formatted(botId));
    }

    public long getKeyPromptTokens(String keyHash) {
        return getLong(KEY_PROMPT.formatted(keyHash));
    }

    public long getKeyOutputTokens(String keyHash) {
        return getLong(KEY_OUTPUT.formatted(keyHash));
    }

    public long getGroupCooldownRemainingMs(Long groupId) {
        return cooldownRemainingMs(GROUP_COOLDOWN.formatted(groupId));
    }

    public long getBotCooldownRemainingMs(Long botId) {
        return cooldownRemainingMs(BOT_COOLDOWN.formatted(botId));
    }

    private long incrementWithTtl(String key, long amount, Duration ttl) {
        Long result = redis.opsForValue().increment(key, amount);
        if (result != null && result == amount) {
            redis.expire(key, ttl);
        }
        return result != null ? result : amount;
    }

    private long getLong(String key) {
        String val = redis.opsForValue().get(key);
        if (val == null) return 0L;
        try { return Long.parseLong(val); } catch (NumberFormatException e) { return 0L; }
    }

    private long cooldownRemainingMs(String key) {
        Long ttl = redis.getExpire(key);
        if (ttl == null || ttl < 0) return 0L;
        return ttl * 1000L;
    }
}