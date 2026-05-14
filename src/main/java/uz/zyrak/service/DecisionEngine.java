package uz.zyrak.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.bots.BotRegistryService;
import uz.zyrak.bot.repository.MemberProfileRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class DecisionEngine {

    private final StringRedisTemplate redis;
    private final BotResponseService botResponseService;
    private final ReactionService reactionService;
    private final BotRegistryService botRegistryService;
    private final MemberProfileRepository memberProfileRepo;

    private static final int MSG_TARGET_MIN = 15;
    private static final int MSG_TARGET_MAX = 80;
    private static final long COOLDOWN_MIN_SEC = 60L * 2;
    private static final long COOLDOWN_MAX_SEC = 60L * 20;

    private static final int TIER_SMALL   = 20;
    private static final int TIER_MEDIUM  = 50;
    private static final int TIER_LARGE   = 150;
    private static final int TIER_HUGE    = 500;

    private static final long MEMBER_COUNT_CACHE_SEC = 3600L;

    private static final double PROB_RANDOM_REACT = 0.04;

    public DecisionEngine(StringRedisTemplate redis,
                          BotResponseService botResponseService,
                          ReactionService reactionService,
                          BotRegistryService botRegistryService,
                          MemberProfileRepository memberProfileRepo) {
        this.redis = redis;
        this.botResponseService = botResponseService;
        this.reactionService = reactionService;
        this.botRegistryService = botRegistryService;
        this.memberProfileRepo = memberProfileRepo;
    }

    public void onMessage(Long groupId, String chatId, Message msg) {
        onMessage(groupId, chatId, msg, null);
    }

    public void onMessage(Long groupId, String chatId, Message msg, BotContext ctx) {
        persistBotIdForChat(chatId, ctx);
        if (isInCooldown(chatId)) return;

        BotAction action = decide(groupId, chatId);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.IGNORE) return;

        if (action == BotAction.REACT_ONLY) {
            reactionService.reactRandom(chatId, msg.getMessageId());
            return;
        }

        BotContext resolvedCtx = ctx != null ? ctx : resolveCtxFromRedis(chatId);
        botResponseService.generateAndSend(groupId, chatId, TriggerReason.MESSAGE_COUNTER, resolvedCtx);
        resetTriggers(chatId);
    }

    private BotAction decide(Long groupId, String chatId) {
        double sizeMod = getSizeMod(groupId);
        double roll = ThreadLocalRandom.current().nextDouble();

        increment(chatId, "msg_count");
        if (get(chatId, "msg_target") == null) set(chatId, "msg_target", randomMsgTarget());

        int count = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());

        if (count >= target) {
            return (roll < sizeMod) ? BotAction.REPLY_ONLY : BotAction.IGNORE;
        }

        if (roll < PROB_RANDOM_REACT * sizeMod) return BotAction.REACT_ONLY;

        return BotAction.IGNORE;
    }

    private double getSizeMod(Long groupId) {
        long count = getCachedMemberCount(groupId);
        if (count < TIER_SMALL)  return 1.00;
        if (count < TIER_MEDIUM) return 0.70;
        if (count < TIER_LARGE)  return 0.40;
        if (count < TIER_HUGE)   return 0.15;
        return 0.05;
    }

    private long getCachedMemberCount(Long groupId) {
        String cacheKey = "bot:member_count:" + groupId;
        String cached = redis.opsForValue().get(cacheKey);
        if (cached != null) {
            try { return Long.parseLong(cached); } catch (NumberFormatException ignored) {}
        }
        try {
            long count = memberProfileRepo.countByIdGroupId(groupId);
            redis.opsForValue().set(cacheKey, String.valueOf(count),
                    Duration.ofSeconds(MEMBER_COUNT_CACHE_SEC));
            return count;
        } catch (Exception e) {
            log.warn("[DecisionEngine] Could not fetch member count for group={}: {}", groupId, e.getMessage());
            return 0L;
        }
    }

    private void persistBotIdForChat(String chatId, BotContext ctx) {
        String redisKey = "bot:ctx_id:" + chatId;
        if (ctx != null && ctx.registeredBotId() != null) {
            redis.opsForValue().set(redisKey, String.valueOf(ctx.registeredBotId()));
        } else {
            redis.delete(redisKey);
        }
    }

    private BotContext resolveCtxFromRedis(String chatId) {
        String val = redis.opsForValue().get("bot:ctx_id:" + chatId);
        if (val == null) return null;
        try {
            Long registeredBotId = Long.parseLong(val);
            return botRegistryService.buildContextForBot(registeredBotId, Long.parseLong(chatId));
        } catch (Exception e) {
            log.warn("[DecisionEngine] Could not resolve BotContext for chatId={}: {}", chatId, e.getMessage());
            return null;
        }
    }

    private void resetTriggers(String chatId) {
        long now = Instant.now().getEpochSecond();
        set(chatId, "last_spoke", now);
        set(chatId, "msg_count", 0);
        set(chatId, "msg_target", randomMsgTarget());
        set(chatId, "cooldown_until", now + randomLong(COOLDOWN_MIN_SEC, COOLDOWN_MAX_SEC));
    }

    private boolean isInCooldown(String chatId) {
        return Instant.now().getEpochSecond() < getLong(chatId, "cooldown_until", 0L);
    }

    private String key(String chatId, String field) { return "bot:" + chatId + ":" + field; }
    private String get(String chatId, String field) { return redis.opsForValue().get(key(chatId, field)); }
    private void set(String chatId, String field, Object value) { redis.opsForValue().set(key(chatId, field), String.valueOf(value)); }
    private void increment(String chatId, String field) { redis.opsForValue().increment(key(chatId, field)); }
    private int getInt(String chatId, String f, int d) { String v = get(chatId, f); return v == null ? d : Integer.parseInt(v); }
    private long getLong(String chatId, String f, long d) { String v = get(chatId, f); return v == null ? d : Long.parseLong(v); }
    private int randomMsgTarget() { return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1); }
    private long randomLong(long min, long max) { return ThreadLocalRandom.current().nextLong(min, max + 1); }

    public enum BotAction { IGNORE, REACT_ONLY, REPLY_ONLY }

    public enum TriggerReason { MESSAGE_COUNTER, SILENCE_WAKER, NONE }
}
