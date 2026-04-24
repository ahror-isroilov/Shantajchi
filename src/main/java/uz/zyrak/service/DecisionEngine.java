package uz.zyrak.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.bots.BotRegistryService;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.bot.service.BotMoodService;
import uz.zyrak.gemini.GeminiKeyPool;
import uz.zyrak.service.ConversationStateService.ConversationState;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class DecisionEngine {

    private final StringRedisTemplate redis;
    private final BotResponseService botResponseService;
    private final ReactionService reactionService;
    private final BotMoodService botMoodService;
    private final ConversationStateService conversationStateService;
    private final ChatContextBuffer contextBuffer;
    private final BotRegistryService botRegistryService;
    private final MemberProfileRepository memberProfileRepo;
    private final GeminiKeyPool keyPool;
    private final String modelId;

    private static final int MSG_TARGET_MIN = 15;
    private static final int MSG_TARGET_MAX = 80;
    private static final long SILENCE_MIN_SEC = 60L * 30;
    private static final long SILENCE_MAX_SEC = 60L * 60L * 48;
    private static final long COOLDOWN_MIN_SEC = 60L * 2;
    private static final long COOLDOWN_MAX_SEC = 60L * 20;
    private static final int HEAT_DECAY_PER_MSG = 3;
    private static final int LOW_ENERGY_THRESHOLD = 25;

    // Roast fatigue thresholds
    private static final int ROAST_FATIGUE_SOFT = 4;
    private static final int ROAST_FATIGUE_HARD = 7;
    private static final double ROAST_BAIL_PROB = 0.20;

    // Member count tiers — scale factor applied to all reply probabilities
    private static final int TIER_SMALL   = 20;
    private static final int TIER_MEDIUM  = 50;
    private static final int TIER_LARGE   = 150;
    private static final int TIER_HUGE    = 500;

    private static final long MEMBER_COUNT_CACHE_SEC = 3600L;

    private static final double PROB_ROAST_BATTLE_REPLY = 0.70;
    private static final double PROB_ROAST_BATTLE_REACT = 0.20;
    private static final double PROB_JOINT_LAUGH_REPLY  = 0.50;
    private static final double PROB_JOINT_LAUGH_REACT  = 0.35;
    private static final double PROB_DEBATE_REPLY       = 0.40;
    private static final double PROB_DEBATE_REACT       = 0.30;
    private static final double PROB_BUILDING_REPLY     = 0.60;
    private static final double PROB_BUILDING_REACT     = 0.25;
    private static final double PROB_RANDOM_REACT       = 0.04;

    private static final String HEAT_SCORER_PROMPT = """
            You are a heat scorer for a Telegram group chat.
            Return a single integer 0-30 representing drama heat added by the last message.
            
            High (15-30): direct insults, heated arguments, personal attacks, aggressive defence.
            Medium (5-14): mild teasing, trash talk, controversial opinion, dismissal.
            Low (0-4): normal chat, questions, greetings, neutral topics, agreement.
            
            Context of recent messages is provided. Judge based on FULL context, not isolation.
            Reply with ONLY a single integer.
            """;

    public DecisionEngine(StringRedisTemplate redis,
                          BotResponseService botResponseService,
                          ReactionService reactionService,
                          BotMoodService botMoodService,
                          ConversationStateService conversationStateService,
                          ChatContextBuffer contextBuffer,
                          BotRegistryService botRegistryService,
                          MemberProfileRepository memberProfileRepo,
                          GeminiKeyPool keyPool,
                          @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String modelId) {
        this.redis = redis;
        this.botResponseService = botResponseService;
        this.reactionService = reactionService;
        this.botMoodService = botMoodService;
        this.conversationStateService = conversationStateService;
        this.contextBuffer = contextBuffer;
        this.botRegistryService = botRegistryService;
        this.memberProfileRepo = memberProfileRepo;
        this.keyPool = keyPool;
        this.modelId = modelId;
    }

    public void onMessage(Long groupId, String chatId, Message msg) {
        onMessage(groupId, chatId, msg, null);
    }

    public void onMessage(Long groupId, String chatId, Message msg, BotContext ctx) {
        scoreHeatAsync(chatId, msg.getText());
        persistBotIdForChat(chatId, ctx);

        if (isInCooldown(chatId)) return;

        increment(chatId, "msg_count");
        if (get(chatId, "msg_target") == null) set(chatId, "msg_target", randomMsgTarget());

        ConversationState prevState = conversationStateService.getCurrent(groupId);
        BotAction action = decide(groupId, chatId, ctx, prevState);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.IGNORE) return;

        ConversationState state = conversationStateService.getCurrent(groupId);

        // If state transitioned away from ROAST_BATTLE, reset the fatigue counter
        if (!state.state().equals("ROAST_BATTLE") && getInt(chatId, "roast_reply_count", 0) > 0) {
            set(chatId, "roast_reply_count", 0);
            log.debug("[DecisionEngine] Roast state ended — reset fatigue counter for chat={}", chatId);
        }

        if (action == BotAction.REACT_ONLY) {
            reactionService.reactRandom(chatId, msg.getMessageId(), state);
        }

        if (action == BotAction.REPLY_AND_REACT) {
            reactionService.reactWithDelay(chatId, msg.getMessageId(), state);
        }

        if (action == BotAction.REPLY_ONLY || action == BotAction.REPLY_AND_REACT
                || action == BotAction.REDIRECT) {
            TriggerReason reason = action == BotAction.REDIRECT
                    ? TriggerReason.BOREDOM_EXIT
                    : resolveReason(chatId, state);
            BotContext resolvedCtx = ctx != null ? ctx : resolveCtxFromRedis(chatId);
            botResponseService.generateAndSend(groupId, chatId, reason, state, resolvedCtx);
            if (state.state().equals("ROAST_BATTLE")) {
                increment(chatId, "roast_reply_count");
            }
            resetTriggers(chatId);
        }
    }

    public void onSilenceCheck(Long groupId, String chatId) {
        if (isInCooldown(chatId)) return;

        long now = Instant.now().getEpochSecond();
        long wakeTime = getLong(chatId, "silence_target",
                now + randomLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC));

        // Suppress silence waker entirely for very large groups
        long memberCount = getCachedMemberCount(groupId);
        if (memberCount >= TIER_HUGE) {
            log.debug("[DecisionEngine] Silence waker suppressed for huge group={}", groupId);
            return;
        }

        if (now >= wakeTime) {
            long lastSpoke = getLong(chatId, "last_spoke", now);
            long silenceHours = (now - lastSpoke) / 3600;
            set(chatId, "silence_hours", silenceHours);

            log.info("[DecisionEngine] Silence waker fired for group={} silenceHours={}", groupId, silenceHours);
            ConversationState state = conversationStateService.getCurrent(groupId);
            BotContext ctx = resolveCtxFromRedis(chatId);
            botResponseService.generateAndSend(groupId, chatId, TriggerReason.SILENCE_WAKER, state, ctx);
            resetTriggers(chatId);
        }
    }

    private BotAction decide(Long groupId, String chatId, BotContext ctx,
                             ConversationState state) {
        boolean isBusiness = ctx != null && ctx.isBusinessPersona();

        if (!isBusiness) {
            int energy = botMoodService.getMood(groupId).getEnergy();
            if (energy < LOW_ENERGY_THRESHOLD) {
                return ThreadLocalRandom.current().nextDouble() < 0.05
                        ? BotAction.REACT_ONLY : BotAction.IGNORE;
            }
        }

        int energy = isBusiness ? 100 : botMoodService.getMood(groupId).getEnergy();
        double energyMod = energy / 100.0;
        double sizeMod = getSizeMod(groupId);
        double roll = ThreadLocalRandom.current().nextDouble();

        BotAction stateAction = decideFromState(state, energyMod, sizeMod, roll, chatId, groupId, isBusiness);
        if (stateAction != null) return stateAction;

        int count = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());

        if (count >= target) {
            double replyThreshold = 0.5 * sizeMod;
            return (energy >= 60 && roll < replyThreshold) ? BotAction.REPLY_ONLY
                    : (roll < replyThreshold * 0.5 ? BotAction.REPLY_ONLY : BotAction.REACT_ONLY);
        }

        if (roll < PROB_RANDOM_REACT * energyMod * sizeMod) return BotAction.REACT_ONLY;

        return BotAction.IGNORE;
    }

    private BotAction decideFromState(ConversationState state, double energyMod, double sizeMod,
                                      double roll, String chatId, Long groupId, boolean isBusiness) {
        double momentumMod = state.momentum() / 100.0;
        long memberCount = getCachedMemberCount(groupId);

        // In large groups suppress noise-based triggers; only BUILDING and direct context survive
        if (!isBusiness && memberCount >= TIER_LARGE) {
            if (state.state().equals("BUILDING") && state.botShouldJoin()) {
                double replyProb = PROB_BUILDING_REPLY * momentumMod * energyMod * sizeMod;
                if (roll < replyProb) return BotAction.REPLY_AND_REACT;
            }
            return null;
        }

        return switch (state.state()) {
            case "ROAST_BATTLE" -> {
                int roastCount = getInt(chatId, "roast_reply_count", 0);

                // Fatigue scaling
                double fatigueMod;
                if (roastCount >= ROAST_FATIGUE_HARD) {
                    fatigueMod = 0.10;
                } else if (roastCount >= ROAST_FATIGUE_SOFT) {
                    fatigueMod = 0.40;
                } else {
                    fatigueMod = 1.0;
                }

                // Bail out — change subject
                if (roastCount >= ROAST_FATIGUE_HARD
                        && ThreadLocalRandom.current().nextDouble() < ROAST_BAIL_PROB) {
                    yield BotAction.REDIRECT;
                }

                double replyProb = PROB_ROAST_BATTLE_REPLY * momentumMod * energyMod * sizeMod * fatigueMod;
                double reactProb = PROB_ROAST_BATTLE_REACT * energyMod * sizeMod * fatigueMod;
                if (roll < replyProb) yield BotAction.REPLY_AND_REACT;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }
            case "JOINT_LAUGH" -> {
                double replyProb = PROB_JOINT_LAUGH_REPLY * energyMod * sizeMod;
                double reactProb = PROB_JOINT_LAUGH_REACT * energyMod * sizeMod;
                if (roll < replyProb) yield BotAction.REPLY_ONLY;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }
            case "DEBATE" -> {
                double replyProb = PROB_DEBATE_REPLY * momentumMod * energyMod * sizeMod;
                double reactProb = PROB_DEBATE_REACT * energyMod * sizeMod;
                if (roll < replyProb) yield BotAction.REPLY_ONLY;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }
            case "BUILDING" -> {
                double boost = state.botShouldJoin() ? 1.3 : 1.0;
                double replyProb = PROB_BUILDING_REPLY * momentumMod * energyMod * sizeMod * boost;
                double reactProb = PROB_BUILDING_REACT * energyMod * sizeMod;
                if (roll < replyProb) yield BotAction.REPLY_AND_REACT;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }
            default -> null;
        };
    }

    /**
     * Returns a size scaling modifier (0.0–1.0) based on cached member count.
     * Larger groups → Zyrak replies much less frequently.
     */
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

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(
                        modelId,
                        List.of(Content.builder().role("user")
                                .parts(List.of(Part.fromText(prompt.toString()))).build()),
                        config
                );
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429")
                        || _e.getMessage().toLowerCase().contains("rate")))
                    keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }

            int score = Math.clamp(
                    Integer.parseInt(response.text().trim().replaceAll("[^0-9]", "")), 0, 30);
            int current = getInt(chatId, "heat", 0);
            int newHeat = Math.min(100, Math.max(0, current - HEAT_DECAY_PER_MSG) + score);
            set(chatId, "heat", newHeat);

        } catch (NumberFormatException e) {
            int current = getInt(chatId, "heat", 0);
            set(chatId, "heat", Math.max(0, current - HEAT_DECAY_PER_MSG));
        } catch (Exception e) {
            log.warn("[DecisionEngine] Heat scoring failed for chatId={}: {}", chatId, e.getMessage());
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

    private TriggerReason resolveReason(String chatId, ConversationState state) {
        return switch (state.state()) {
            case "ROAST_BATTLE", "DEBATE" -> TriggerReason.DRAMA_HEAT;
            case "JOINT_LAUGH"            -> TriggerReason.JOINT_LAUGH;
            case "BUILDING"               -> TriggerReason.BUILDING;
            default -> {
                int heat = getInt(chatId, "heat", 0);
                yield (heat >= 40) ? TriggerReason.DRAMA_HEAT : TriggerReason.MESSAGE_COUNTER;
            }
        };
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

    private String key(String chatId, String field) { return "bot:" + chatId + ":" + field; }
    private String get(String chatId, String field) { return redis.opsForValue().get(key(chatId, field)); }
    private void set(String chatId, String field, Object value) { redis.opsForValue().set(key(chatId, field), String.valueOf(value)); }
    private void increment(String chatId, String field) { redis.opsForValue().increment(key(chatId, field)); }
    private int getInt(String chatId, String f, int d) { String v = get(chatId, f); return v == null ? d : Integer.parseInt(v); }
    private long getLong(String chatId, String f, long d) { String v = get(chatId, f); return v == null ? d : Long.parseLong(v); }
    private int randomMsgTarget() { return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1); }
    private long randomLong(long min, long max) { return ThreadLocalRandom.current().nextLong(min, max + 1); }

    public enum BotAction { IGNORE, REACT_ONLY, REPLY_ONLY, REPLY_AND_REACT, REDIRECT }

    public enum TriggerReason {
        DRAMA_HEAT, MESSAGE_COUNTER, SILENCE_WAKER, JOINT_LAUGH, BUILDING, BOREDOM_EXIT, NONE
    }
}