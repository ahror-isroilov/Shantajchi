package uz.zyrak.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.bot.repository.MemberProfileRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class DecisionEngine {

    private final StringRedisTemplate redis;
    private final ReactionService reactionService;
    private final MemberProfileRepository memberProfileRepo;

    private static final long REACT_COOLDOWN_MIN_SEC = 60L * 2;
    private static final long REACT_COOLDOWN_MAX_SEC = 60L * 20;

    private static final int TIER_SMALL   = 20;
    private static final int TIER_MEDIUM  = 50;
    private static final int TIER_LARGE   = 150;
    private static final int TIER_HUGE    = 500;

    private static final long MEMBER_COUNT_CACHE_SEC = 3600L;

    private static final double PROB_RANDOM_REACT = 0.04;

    public DecisionEngine(StringRedisTemplate redis,
                          ReactionService reactionService,
                          MemberProfileRepository memberProfileRepo) {
        this.redis = redis;
        this.reactionService = reactionService;
        this.memberProfileRepo = memberProfileRepo;
    }

    public void onMessage(Long groupId, String chatId, Message msg) {
        onMessage(groupId, chatId, msg, null);
    }

    public void onMessage(Long groupId, String chatId, Message msg, BotContext ctx) {
        if (isInCooldown(chatId)) return;

        BotAction action = decide(groupId);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.REACT_ONLY) {
            reactionService.reactRandom(chatId, msg.getMessageId());
            startReactionCooldown(chatId);
        }
    }

    private BotAction decide(Long groupId) {
        double sizeMod = getSizeMod(groupId);
        double roll = ThreadLocalRandom.current().nextDouble();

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

    private void startReactionCooldown(String chatId) {
        long until = Instant.now().getEpochSecond()
                + randomLong(REACT_COOLDOWN_MIN_SEC, REACT_COOLDOWN_MAX_SEC);
        set(chatId, "cooldown_until", until);
    }

    private boolean isInCooldown(String chatId) {
        return Instant.now().getEpochSecond() < getLong(chatId, "cooldown_until", 0L);
    }

    private String key(String chatId, String field) { return "bot:" + chatId + ":" + field; }
    private String get(String chatId, String field) { return redis.opsForValue().get(key(chatId, field)); }
    private void set(String chatId, String field, Object value) { redis.opsForValue().set(key(chatId, field), String.valueOf(value)); }
    private long getLong(String chatId, String f, long d) { String v = get(chatId, f); return v == null ? d : Long.parseLong(v); }
    private long randomLong(long min, long max) { return ThreadLocalRandom.current().nextLong(min, max + 1); }

    public enum BotAction { IGNORE, REACT_ONLY }

    public enum TriggerReason { MESSAGE_COUNTER, SILENCE_WAKER, NONE }
}
