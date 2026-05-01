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
 * Tracks Gemini token usage in Redis (real-time enforcement) and PostgreSQL
 * (persistent billing history, model breakdown, cost display).
 *
 * Redis key scheme (24h rolling window for budget enforcement):
 *   gemini:tokens:group:{groupId}       — budgetable tokens for a Zyrak group
 *   gemini:tokens:bot:{botId}           — budgetable tokens for a white-label bot
 *   gemini:cooldown:group:{groupId}     — presence = group in 1h token cooldown
 *   gemini:cooldown:bot:{botId}         — presence = bot in 1h token cooldown
 *   gemini:tokens:key:{hash}:{model}:prompt  — per-key per-model prompt tokens (display only)
 *   gemini:tokens:key:{hash}:{model}:output  — per-key per-model output tokens (display only)
 *
 * DB tables (permanent, date-partitioned):
 *   api_key_token_usage  — per key, per model, per day (includes cost)
 *   scope_token_usage    — per group/bot, per model, per day
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsageTracker {

    private static final String GROUP_TOKENS     = "gemini:tokens:group:%d";
    private static final String BOT_TOKENS       = "gemini:tokens:bot:%d";
    private static final String GROUP_COOLDOWN   = "gemini:cooldown:group:%d";
    private static final String BOT_COOLDOWN     = "gemini:cooldown:bot:%d";
    private static final String KEY_MODEL_PROMPT = "gemini:tokens:key:%s:%s:prompt";
    private static final String KEY_MODEL_OUTPUT = "gemini:tokens:key:%s:%s:output";

    private static final Duration TOKEN_TTL    = Duration.ofHours(24);
    private static final Duration COOLDOWN_TTL = Duration.ofHours(1);

    /**
     * Tokens beyond this threshold per call are assumed to be Google Search grounding injections.
     * They are tracked separately and excluded from budget enforcement to prevent
     * one search-heavy response from consuming the entire daily quota.
     *
     * Typical non-search prompt for a 25-member group: ~12,000 tokens.
     * If promptTokenCount exceeds this, the excess is classified as searchTokens.
     */
    private static final int BASELINE_PROMPT_TOKENS = 15_000;

    private final StringRedisTemplate redis;
    private final TokenUsagePersistenceService persistenceService;

    /**
     * Records token usage from a Gemini response.
     *
     * When plan is null (background calls: ConversationStateService, MoodUpdateService,
     * KnowledgeUpdateService), per-key display counters are still updated but budget
     * enforcement is skipped entirely — background calls must never trigger cooldowns.
     *
     * @param keyHash      API key identifier
     * @param modelId      model string (e.g. "gemini-2.0-flash")
     * @param groupId      Zyrak group ID, or null
     * @param botId        white-label bot ID, or null
     * @param plan         owner's subscription plan, or null for background calls
     * @param promptTokens raw promptTokenCount from Gemini metadata
     * @param outputTokens candidatesTokenCount from Gemini metadata
     */
    public void recordUsage(String keyHash, String modelId,
                            Long groupId, Long botId,
                            SubscriptionPlan plan,
                            int promptTokens, int outputTokens) {
        if (promptTokens <= 0 && outputTokens <= 0) return;

        int searchTokens = Math.max(0, promptTokens - BASELINE_PROMPT_TOKENS);
        int basePrompt   = promptTokens - searchTokens;

        String safeModel = modelId != null ? modelId.replace(":", "_") : "unknown";
        incrementWithTtl(KEY_MODEL_PROMPT.formatted(keyHash, safeModel), basePrompt + searchTokens, TOKEN_TTL);
        incrementWithTtl(KEY_MODEL_OUTPUT.formatted(keyHash, safeModel), outputTokens, TOKEN_TTL);

        // plan == null signals a background call — skip budget enforcement entirely.
        // Background calls (state snapshots, mood updates, knowledge extraction) must
        // never contribute to the group/bot quota or trigger cooldowns.
        if (plan != null) {
            enforceGroupBudget(groupId, botId, plan, basePrompt, outputTokens);
        }

        final int fBase   = basePrompt;
        final int fOutput = outputTokens;
        final int fSearch = searchTokens;
        Thread.ofVirtual().name("token-persist").start(() ->
                persistenceService.persist(keyHash, modelId, groupId, botId, fBase, fOutput, fSearch));
    }

    private void enforceGroupBudget(Long groupId, Long botId,
                                    SubscriptionPlan plan,
                                    int basePrompt, int outputTokens) {
        long budget    = plan.dailyTokenBudget();
        int budgetable = basePrompt + outputTokens;

        if (groupId != null) {
            long used = incrementWithTtl(GROUP_TOKENS.formatted(groupId), budgetable, TOKEN_TTL);
            if (used >= budget && !isGroupInCooldown(groupId)) {
                setGroupCooldown(groupId);
                log.warn("[TokenTracker] Group={} hit daily budget. used={} budget={}. Cooldown 1h.",
                        groupId, used, budget);
            }
        }

        if (botId != null) {
            long used = incrementWithTtl(BOT_TOKENS.formatted(botId), budgetable, TOKEN_TTL);
            if (used >= budget && !isBotInCooldown(botId)) {
                setBotCooldown(botId);
                log.warn("[TokenTracker] Bot={} hit daily budget. used={} budget={}. Cooldown 1h.",
                        botId, used, budget);
            }
        }
    }

    public boolean isGroupInCooldown(Long groupId) {
        if (groupId == null) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(GROUP_COOLDOWN.formatted(groupId)));
        } catch (Exception e) {
            log.warn("[TokenTracker] isGroupInCooldown Redis error: {}", e.getMessage());
            return false;
        }
    }

    public boolean isBotInCooldown(Long botId) {
        if (botId == null) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(BOT_COOLDOWN.formatted(botId)));
        } catch (Exception e) {
            log.warn("[TokenTracker] isBotInCooldown Redis error: {}", e.getMessage());
            return false;
        }
    }

    public void setGroupCooldown(Long groupId) {
        redis.opsForValue().set(GROUP_COOLDOWN.formatted(groupId), "1", COOLDOWN_TTL);
        // Reset counter so when cooldown expires the budget is fully restored,
        // preventing the "one message -> instant re-cooldown" loop.
        redis.opsForValue().set(GROUP_TOKENS.formatted(groupId), "0", TOKEN_TTL);
    }

    public void setBotCooldown(Long botId) {
        redis.opsForValue().set(BOT_COOLDOWN.formatted(botId), "1", COOLDOWN_TTL);
        redis.opsForValue().set(BOT_TOKENS.formatted(botId), "0", TOKEN_TTL);
    }

    public TokenScopeSnapshot getGroupSnapshot(Long groupId) {
        if (groupId == null) return TokenScopeSnapshot.zero();
        return fetchSnapshot(GROUP_TOKENS.formatted(groupId), GROUP_COOLDOWN.formatted(groupId));
    }

    public TokenScopeSnapshot getBotSnapshot(Long botId) {
        if (botId == null) return TokenScopeSnapshot.zero();
        return fetchSnapshot(BOT_TOKENS.formatted(botId), BOT_COOLDOWN.formatted(botId));
    }

    public long getKeyModelPromptTokens(String keyHash, String modelId) {
        String safeModel = modelId != null ? modelId.replace(":", "_") : "unknown";
        return getLong(KEY_MODEL_PROMPT.formatted(keyHash, safeModel));
    }

    public long getKeyModelOutputTokens(String keyHash, String modelId) {
        String safeModel = modelId != null ? modelId.replace(":", "_") : "unknown";
        return getLong(KEY_MODEL_OUTPUT.formatted(keyHash, safeModel));
    }

    public long getGroupTokensUsed(Long groupId) { return getLong(GROUP_TOKENS.formatted(groupId)); }
    public long getBotTokensUsed(Long botId)     { return getLong(BOT_TOKENS.formatted(botId)); }

    public long getGroupCooldownRemainingMs(Long groupId) {
        return cooldownRemainingMs(GROUP_COOLDOWN.formatted(groupId));
    }

    public long getBotCooldownRemainingMs(Long botId) {
        return cooldownRemainingMs(BOT_COOLDOWN.formatted(botId));
    }

    private TokenScopeSnapshot fetchSnapshot(String tokensKey, String cooldownKey) {
        try {
            List<Object> results = redis.executePipelined((RedisConnection conn) -> {
                conn.stringCommands().get(tokensKey.getBytes());
                conn.keyCommands().exists(cooldownKey.getBytes());
                conn.keyCommands().pTtl(cooldownKey.getBytes());
                return null;
            });
            long used = parseLong(results.get(0));
            boolean inCooldown = Boolean.TRUE.equals(results.get(1));
            long cooldownMs = inCooldown ? Math.max(0L, parseLong(results.get(2))) : 0L;
            return new TokenScopeSnapshot(used, inCooldown, cooldownMs);
        } catch (Exception e) {
            log.warn("[TokenTracker] Pipeline fetch failed for {}: {}", tokensKey, e.getMessage());
            return TokenScopeSnapshot.zero();
        }
    }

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
        if (amount <= 0) return getLong(key);
        try {
            Long result = redis.execute(
                    INCREMENT_SCRIPT,
                    List.of(key),
                    String.valueOf(amount),
                    String.valueOf(ttl.getSeconds())
            );
            return result != null ? result : amount;
        } catch (Exception e) {
            log.warn("[TokenTracker] incrementWithTtl failed for key={}: {}", key, e.getMessage());
            return 0L;
        }
    }

    private long getLong(String key) {
        try {
            String val = redis.opsForValue().get(key);
            if (val == null) return 0L;
            return Long.parseLong(val);
        } catch (Exception e) {
            return 0L;
        }
    }

    private long cooldownRemainingMs(String key) {
        try {
            Long ttl = redis.getExpire(key);
            if (ttl == null || ttl < 0) return 0L;
            return ttl * 1000L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private long parseLong(Object val) {
        if (val == null) return 0L;
        if (val instanceof Long l) return l;
        if (val instanceof String s) { try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; } }
        return 0L;
    }

    public record TokenScopeSnapshot(long tokensUsed, boolean inCooldown, long cooldownRemainingMs) {
        public static TokenScopeSnapshot zero() { return new TokenScopeSnapshot(0L, false, 0L); }
    }
}