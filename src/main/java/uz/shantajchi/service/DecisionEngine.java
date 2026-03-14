package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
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
import uz.shantajchi.bot.service.BotMoodService;
import uz.shantajchi.service.ConversationStateService.ConversationState;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Decides what the bot does for every incoming message.
 * <p>
 * Primary signal: ConversationState from ConversationStateService (Redis, instant).
 * Secondary signal: message counter cadence (fallback when state is CASUAL/DEAD).
 * Background signal: Gemini heat scorer (async, accumulates in Redis, still used
 * as a secondary momentum indicator alongside ConversationState).
 * <p>
 * Actions:
 * IGNORE          — say and do nothing
 * REACT_ONLY      — emoji reaction only
 * REPLY_ONLY      — text reply, no reaction
 * REPLY_AND_REACT — text reply + emoji reaction
 */
@Slf4j
@Service
public class DecisionEngine {

    private final StringRedisTemplate redis;
    private final BotResponseService botResponseService;
    private final ReactionService reactionService;
    private final BotMoodService botMoodService;
    private final ConversationStateService conversationStateService;
    private final ChatContextBuffer contextBuffer;
    private final Client geminiClient;
    private final String modelId;

    // ── Tuning constants ──────────────────────────────────────────────────────

    private static final int MSG_TARGET_MIN = 15;
    private static final int MSG_TARGET_MAX = 80;
    private static final long SILENCE_MIN_SEC = 60L * 30;
    private static final long SILENCE_MAX_SEC = 60L * 60L * 48;
    private static final long COOLDOWN_MIN_SEC = 60L * 2;
    private static final long COOLDOWN_MAX_SEC = 60L * 20;
    private static final int HEAT_DECAY_PER_MSG = 3;
    private static final int LOW_ENERGY_THRESHOLD = 25;

    // ConversationState-based reply probabilities
    private static final double PROB_ROAST_BATTLE_REPLY = 0.70;
    private static final double PROB_ROAST_BATTLE_REACT = 0.20;
    private static final double PROB_JOINT_LAUGH_REPLY = 0.50;
    private static final double PROB_JOINT_LAUGH_REACT = 0.35;
    private static final double PROB_DEBATE_REPLY = 0.40;
    private static final double PROB_DEBATE_REACT = 0.30;
    private static final double PROB_BUILDING_REPLY = 0.60;
    private static final double PROB_BUILDING_REACT = 0.25;
    private static final double PROB_RANDOM_REACT = 0.04;

    private static final String HEAT_SCORER_PROMPT = """
            You are a heat scorer for a Telegram group chat.
            Return a single integer 0-30 representing drama heat added by the last message.
            
            High (15-30): direct insults, heated arguments, personal attacks, aggressive defence.
            Medium (5-14): mild teasing, trash talk, controversial opinion, dismissal.
            Low (0-4): normal chat, questions, greetings, neutral topics, agreement.
            
            Context of recent messages is provided. Judge based on FULL context, not isolation.
            Reply with ONLY a single integer.
            """;

    public DecisionEngine(
            StringRedisTemplate redis,
            BotResponseService botResponseService,
            ReactionService reactionService,
            BotMoodService botMoodService,
            ConversationStateService conversationStateService,
            ChatContextBuffer contextBuffer,
            Client geminiClient,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.redis = redis;
        this.botResponseService = botResponseService;
        this.reactionService = reactionService;
        this.botMoodService = botMoodService;
        this.conversationStateService = conversationStateService;
        this.contextBuffer = contextBuffer;
        this.geminiClient = geminiClient;
        this.modelId = modelId;
    }


    public void onMessage(Long groupId, String chatId, Message msg) {
        scoreHeatAsync(chatId, msg.getText());

        if (isInCooldown(chatId)) return;

        increment(chatId, "msg_count");
        if (get(chatId, "msg_target") == null) set(chatId, "msg_target", randomMsgTarget());

        BotAction action = decide(groupId, chatId);
        log.debug("[DecisionEngine] group={} action={}", groupId, action);

        if (action == BotAction.IGNORE) return;

        ConversationState state = conversationStateService.getCurrent(groupId);

        if (action == BotAction.REACT_ONLY) {
            reactionService.reactRandom(chatId, msg.getMessageId(), state);
        }

        if (action == BotAction.REPLY_AND_REACT) {
            // Delayed reaction — fires after text lands so it reads as genuine
            reactionService.reactWithDelay(chatId, msg.getMessageId(), state);
        }

        if (action == BotAction.REPLY_ONLY || action == BotAction.REPLY_AND_REACT) {
            TriggerReason reason = resolveReason(chatId, state);
            botResponseService.generateAndSend(groupId, chatId, reason, state);
            resetTriggers(chatId);
        }
    }

    public void onSilenceCheck(Long groupId, String chatId) {
        if (isInCooldown(chatId)) return;

        long now = Instant.now().getEpochSecond();
        long wakeTime = getLong(chatId, "silence_target",
                now + randomLong(SILENCE_MIN_SEC, SILENCE_MAX_SEC));

        if (now >= wakeTime) {
            log.info("[DecisionEngine] Silence waker fired for group={}", groupId);
            ConversationState state = conversationStateService.getCurrent(groupId);
            botResponseService.generateAndSend(groupId, chatId, TriggerReason.SILENCE_WAKER, state);
            resetTriggers(chatId);
        }
    }

    // ── Core decision logic ───────────────────────────────────────────────────

    private BotAction decide(Long groupId, String chatId) {
        int energy = botMoodService.getMood(groupId).getEnergy();

        // Almost out of energy — very rarely do anything
        if (energy < LOW_ENERGY_THRESHOLD) {
            return ThreadLocalRandom.current().nextDouble() < 0.05
                    ? BotAction.REACT_ONLY : BotAction.IGNORE;
        }

        double energyMod = energy / 100.0;
        double roll = ThreadLocalRandom.current().nextDouble();

        // Primary path: ConversationState-driven
        ConversationState state = conversationStateService.getCurrent(groupId);
        BotAction stateAction = decideFromState(state, energyMod, roll);
        if (stateAction != null) return stateAction;

        // Secondary path: message counter cadence (CASUAL / no state yet)
        int count = getInt(chatId, "msg_count", 0);
        int target = getInt(chatId, "msg_target", randomMsgTarget());

        if (count >= target) {
            return energy >= 60 ? BotAction.REPLY_ONLY
                    : (roll < 0.5 ? BotAction.REPLY_ONLY : BotAction.REACT_ONLY);
        }

        // Small random reaction chance to stay alive even in quiet stretches
        if (roll < PROB_RANDOM_REACT * energyMod) return BotAction.REACT_ONLY;

        return BotAction.IGNORE;
    }

    /**
     * Maps the live ConversationState to a BotAction.
     * Returns null when the state doesn't warrant a state-driven decision
     * (CASUAL / DEAD) — caller falls through to counter logic.
     */
    private BotAction decideFromState(ConversationState state, double energyMod, double roll) {
        double momentumMod = state.momentum() / 100.0;

        return switch (state.state()) {

            case "ROAST_BATTLE" -> {
                // Always want to join a roast — probability scales with momentum
                double replyProb = PROB_ROAST_BATTLE_REPLY * momentumMod * energyMod;
                double reactProb = PROB_ROAST_BATTLE_REACT * energyMod;
                if (roll < replyProb) yield BotAction.REPLY_AND_REACT;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }

            case "JOINT_LAUGH" -> {
                // Join the laugh — reply or react, both feel natural
                double replyProb = PROB_JOINT_LAUGH_REPLY * energyMod;
                double reactProb = PROB_JOINT_LAUGH_REACT * energyMod;
                if (roll < replyProb) yield BotAction.REPLY_ONLY;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }

            case "DEBATE" -> {
                // Drop a take into a debate — less likely than roast
                double replyProb = PROB_DEBATE_REPLY * momentumMod * energyMod;
                double reactProb = PROB_DEBATE_REACT * energyMod;
                if (roll < replyProb) yield BotAction.REPLY_ONLY;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }

            case "BUILDING" -> {
                // Conversation is accelerating — jump in before it peaks
                // bot_should_join flag is Gemini's direct opinion, boost probability if set
                double boost = state.botShouldJoin() ? 1.3 : 1.0;
                double replyProb = PROB_BUILDING_REPLY * momentumMod * energyMod * boost;
                double reactProb = PROB_BUILDING_REACT * energyMod;
                if (roll < replyProb) yield BotAction.REPLY_AND_REACT;
                if (roll < replyProb + reactProb) yield BotAction.REACT_ONLY;
                yield BotAction.IGNORE;
            }

            // CASUAL and DEAD fall through to counter logic
            default -> null;
        };
    }

    // ── Async heat scoring (kept as secondary momentum signal) ────────────────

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
                    List.of(Content.builder().role("user")
                            .parts(List.of(Part.fromText(prompt.toString()))).build()),
                    config
            );

            int score = Math.min(30, Math.max(0,
                    Integer.parseInt(response.text().trim().replaceAll("[^0-9]", ""))));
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

    // ── Trigger reason resolution ─────────────────────────────────────────────

    private TriggerReason resolveReason(String chatId, ConversationState state) {
        return switch (state.state()) {
            case "ROAST_BATTLE", "DEBATE" -> TriggerReason.DRAMA_HEAT;
            case "JOINT_LAUGH" -> TriggerReason.JOINT_LAUGH;
            case "BUILDING" -> TriggerReason.BUILDING;
            default -> {
                int heat = getInt(chatId, "heat", 0);
                int count = getInt(chatId, "msg_count", 0);
                int target = getInt(chatId, "msg_target", randomMsgTarget());
                yield (heat >= 40) ? TriggerReason.DRAMA_HEAT : TriggerReason.MESSAGE_COUNTER;
            }
        };
    }

    // ── Lifecycle helpers ─────────────────────────────────────────────────────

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

    // ── Redis helpers ─────────────────────────────────────────────────────────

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

    private int getInt(String chatId, String f, int d) {
        String v = get(chatId, f);
        return v == null ? d : Integer.parseInt(v);
    }

    private long getLong(String chatId, String f, long d) {
        String v = get(chatId, f);
        return v == null ? d : Long.parseLong(v);
    }

    private int randomMsgTarget() {
        return ThreadLocalRandom.current().nextInt(MSG_TARGET_MIN, MSG_TARGET_MAX + 1);
    }

    private long randomLong(long min, long max) {
        return ThreadLocalRandom.current().nextLong(min, max + 1);
    }

    // ── Enums ─────────────────────────────────────────────────────────────────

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
        JOINT_LAUGH,
        BUILDING,
        NONE
    }
}