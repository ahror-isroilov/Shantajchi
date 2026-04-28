package uz.zyrak.gemini;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.subscription.SubscriptionPlan;

import java.time.Duration;
import java.util.List;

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
 *
 * Read operations for the dashboard use Redis pipelines to batch all GETs
 * for a scope into a single round-trip instead of 3 sequential calls.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsageTracker {

    private static final String KEY_PROMPT    = "gemini:tokens:key:%s:prompt";
    private static final String KEY_OUTPUT    = "gemini:tokens:key:%s:output";
    private static final String GROUP_TOKENS  = "gemini:tokens:group:%d";
    private static final String BOT_TOKENS    = "gemini:tokens:bot:%d";
    private static final String GROUP_COOLDOWN = "gemini:cooldown:group:%d";
    private static final String BOT_COOLDOWN   = "gemini:cooldown:bot:%d";

    private static final Duration TOKEN_TTL    = Duration.ofHours(24);
    private static final Duration COOLDOWN_TTL = Duration.ofHours(1);

    private final StringRedisTemplate redis;

    /**
     * Records token usage from a Gemini response.
     * Increments per-key, per-group, and per-bot counters atomically.
     * Enforces the scope budget and sets a cooldown if exceeded.
     */
    public void recordUsage(String keyHash, Long groupId, Long botId,
                            SubscriptionPlan plan,
                            int promptTokens, int outputTokens) {
        int total = promptTokens + outputTokens;
        if (total <= 0) return;

        incrementWithTtl(KEY_PROMPT.formatted(keyHash), promptTokens, TOKEN_TTL);
        incrementWithTtl(KEY_OUTPUT.formatted(keyHash), outputTokens, TOKEN_TTL);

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
        return groupId != null && redis.hasKey(GROUP_COOLDOWN.formatted(groupId));
    }

    public boolean isBotInCooldown(Long botId) {
        return botId != null && redis.hasKey(BOT_COOLDOWN.formatted(botId));
    }

    public void setGroupCooldown(Long groupId) {
        redis.opsForValue().set(GROUP_COOLDOWN.formatted(groupId), "1", COOLDOWN_TTL);
        // Reset the token counter at the same time so when the cooldown
        // expires in 1h the budget is fully restored — prevents immediate re-trigger
        // where the 24h token counter is still above budget.
        redis.opsForValue().set(GROUP_TOKENS.formatted(groupId), "0", TOKEN_TTL);
    }

    public void setBotCooldown(Long botId) {
        redis.opsForValue().set(BOT_COOLDOWN.formatted(botId), "1", COOLDOWN_TTL);
        redis.opsForValue().set(BOT_TOKENS.formatted(botId), "0", TOKEN_TTL);
    }

    /**
     * Returns a fully populated TokenScopeSnapshot for a group in a single
     * Redis pipeline round-trip (3 commands, 1 network call).
     * Used by the dashboard list endpoint to avoid 3 sequential Redis calls per group.
     */
    public TokenScopeSnapshot getGroupSnapshot(Long groupId) {
        if (groupId == null) return TokenScopeSnapshot.zero();
        String tokensKey   = GROUP_TOKENS.formatted(groupId);
        String cooldownKey = GROUP_COOLDOWN.formatted(groupId);
        return fetchSnapshot(tokensKey, cooldownKey);
    }

    /**
     * Returns a fully populated TokenScopeSnapshot for a bot in a single
     * Redis pipeline round-trip.
     */
    public TokenScopeSnapshot getBotSnapshot(Long botId) {
        if (botId == null) return TokenScopeSnapshot.zero();
        String tokensKey   = BOT_TOKENS.formatted(botId);
        String cooldownKey = BOT_COOLDOWN.formatted(botId);
        return fetchSnapshot(tokensKey, cooldownKey);
    }

    private TokenScopeSnapshot fetchSnapshot(String tokensKey, String cooldownKey) {
        try {
            List<Object> results = redis.executePipelined((RedisConnection conn) -> {
                byte[] tk = tokensKey.getBytes();
                byte[] ck = cooldownKey.getBytes();
                conn.stringCommands().get(tk);     // [0] tokens used
                conn.keyCommands().exists(ck);     // [1] in cooldown bool
                conn.keyCommands().pTtl(ck);       // [2] cooldown TTL in ms
                return null;
            });

            long used = parseLong(results.get(0));
            boolean inCooldown = Boolean.TRUE.equals(results.get(1));
            long cooldownMs = inCooldown ? Math.max(0L, parseLong(results.get(2))) : 0L;
            return new TokenScopeSnapshot(used, inCooldown, cooldownMs);
        } catch (Exception e) {
            log.warn("[TokenTracker] Pipeline fetch failed for key={}: {}", tokensKey, e.getMessage());
            return TokenScopeSnapshot.zero();
        }
    }

    // Legacy single-key accessors — kept for non-list contexts (e.g. GeminiService checks)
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

    /**
     * Atomically increments a counter and sets the TTL on first write using a Lua script.
     * This eliminates the race condition where two concurrent threads both see count==amount
     * and both try to set the TTL — or where the TTL call fails and the key lives forever.
     *
     * The Lua script runs atomically on the Redis server:
     *   1. INCRBY the key
     *   2. If the result equals amount (first write), set the TTL
     *   3. Return the new value
     */
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> INCREMENT_SCRIPT =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    """
                    local val = redis.call('INCRBY', KEYS[1], ARGV[1])
                    if val == tonumber(ARGV[1]) then
                      redis.call('EXPIRE', KEYS[1], ARGV[2])
                    end
                    return val
                    """,
                    Long.class
            );

    private long incrementWithTtl(String key, long amount, Duration ttl) {
        return redis.execute(
                INCREMENT_SCRIPT,
                List.of(key),
                String.valueOf(amount),
                String.valueOf(ttl.getSeconds())
        );
    }

    private long getLong(String key) {
        String val = redis.opsForValue().get(key);
        if (val == null) return 0L;
        try { return Long.parseLong(val); } catch (NumberFormatException e) { return 0L; }
    }

    private long cooldownRemainingMs(String key) {
        long ttl = redis.getExpire(key);
        if (ttl < 0) return 0L;
        return ttl * 1000L;
    }

    private long parseLong(Object val) {
        if (val == null) return 0L;
        if (val instanceof Long l) return l;
        if (val instanceof String s) {
            try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
        }
        return 0L;
    }

    /** Snapshot of a single scope's token state — populated in one pipeline round-trip. */
    public record TokenScopeSnapshot(long tokensUsed, boolean inCooldown, long cooldownRemainingMs) {
        public static TokenScopeSnapshot zero() {
            return new TokenScopeSnapshot(0L, false, 0L);
        }
    }
}