package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.reactions.SetMessageReaction;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionType;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionTypeEmoji;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.service.ConversationStateService.ConversationState;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sends emoji reactions via Bot API 7.0+ setMessageReaction.
 * <p>
 * Intelligence upgrades over the previous version:
 * <p>
 * 1. State-aware emoji pool — each ConversationState maps to a curated
 * subset of emojis that fit the mood. ROAST_BATTLE gets 💀🤡😈,
 * JOINT_LAUGH gets 🤣💀🔥, DEAD gets 🥱😐, etc.
 * Passing null state falls back to the full general pool.
 * <p>
 * 2. Delayed reactions — reactWithDelay() fires on a virtual thread
 * after a human-like pause (500-1500ms). Reactions that arrive
 * instantly after text reads as automated; a short delay reads
 * as the bot genuinely responding to what was just said.
 * <p>
 * 3. Big reactions scale with momentum — at momentum >= 80 there is
 * a 30% chance the reaction fires as isBig:true (the animated
 * floating version). At lower momentum it is always false.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReactionService {

    private final TelegramClient telegramClient;


    // Full general pool — used when no state context is available
    private static final List<String> POOL_GENERAL = List.of(
            "🤣", "🔥", "🗿", "💀", "🤡", "👀", "😐", "🤙", "😈", "🫡", "🤦", "🙄", "💅", "🥱"
    );

    // Active roasting / personal attacks / insult battle
    private static final List<String> POOL_ROAST_BATTLE = List.of(
            "💀", "🤡", "😈", "🤣", "🔥", "🤦"
    );

    // Whole group laughing together
    private static final List<String> POOL_JOINT_LAUGH = List.of(
            "🤣", "💀", "🔥", "🤙", "😈"
    );

    // Genuine argument about a topic
    private static final List<String> POOL_DEBATE = List.of(
            "🗿", "👀", "😐", "🙄", "🫡"
    );

    // Energy climbing, conversation accelerating
    private static final List<String> POOL_BUILDING = List.of(
            "👀", "🔥", "😈", "🤙", "🫡"
    );

    // Low energy, filler chat
    private static final List<String> POOL_CASUAL = List.of(
            "🗿", "😐", "🥱", "💅", "🙄"
    );

    // Dead silence / barely any messages
    private static final List<String> POOL_DEAD = List.of(
            "🥱", "😐", "🗿"
    );

    // Delay range for human-feel reactions (ms)
    private static final int DELAY_MIN_MS = 500;
    private static final int DELAY_MAX_MS = 1500;

    // Momentum threshold for big reactions
    private static final int BIG_REACTION_MOMENTUM = 80;
    private static final double BIG_REACTION_PROB = 0.30;

    /**
     * Reacts immediately with a random emoji from the state-appropriate pool.
     * Pass null state to use the general pool.
     */
    public void reactRandom(String chatId, int messageId, ConversationState state) {
        String emoji = pickEmoji(state);
        boolean big = shouldBeBig(state);
        react(chatId, messageId, emoji, big);
    }

    /**
     * Reacts after a human-like delay on a virtual thread.
     * Prefer this over reactRandom() for REPLY_AND_REACT — the gap makes
     * the reaction feel genuine rather than scripted.
     */
    public void reactWithDelay(String chatId, int messageId, ConversationState state) {
        Thread.ofVirtual().start(() -> {
            try {
                int delayMs = ThreadLocalRandom.current().nextInt(DELAY_MIN_MS, DELAY_MAX_MS + 1);
                Thread.sleep(delayMs);
                reactRandom(chatId, messageId, state);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /**
     * Reacts with a specific emoji (no pool selection).
     * Always fires immediately. isBig always false — explicit reactions
     * should not be overridden by momentum logic.
     */
    public void react(String chatId, int messageId, String emoji) {
        react(chatId, messageId, emoji, false);
    }

    /**
     * Backwards-compatible version without state.
     * Uses general emoji pool, no big reaction, no delay.
     */
    public void reactRandom(String chatId, int messageId) {
        reactRandom(chatId, messageId, null);
    }


    private void react(String chatId, int messageId, String emoji, boolean big) {
        try {
            ReactionType reaction = ReactionTypeEmoji.builder()
                    .emoji(emoji)
                    .build();

            telegramClient.execute(SetMessageReaction.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .reactionTypes(List.of(reaction))
                    .isBig(big)
                    .build());

            log.debug("[Reaction] {} (big={}) on msg={} in {}", emoji, big, messageId, chatId);
        } catch (Exception e) {
            log.warn("[Reaction] Failed {} on msg={}: {}", emoji, messageId, e.getMessage());
        }
    }

    private String pickEmoji(ConversationState state) {
        List<String> pool = poolFor(state);
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    private List<String> poolFor(ConversationState state) {
        if (state == null) return POOL_GENERAL;
        return switch (state.state()) {
            case "ROAST_BATTLE" -> POOL_ROAST_BATTLE;
            case "JOINT_LAUGH" -> POOL_JOINT_LAUGH;
            case "DEBATE" -> POOL_DEBATE;
            case "BUILDING" -> POOL_BUILDING;
            case "CASUAL" -> POOL_CASUAL;
            case "DEAD" -> POOL_DEAD;
            default -> POOL_GENERAL;
        };
    }

    private boolean shouldBeBig(ConversationState state) {
        if (state == null || state.momentum() < BIG_REACTION_MOMENTUM) return false;
        return ThreadLocalRandom.current().nextDouble() < BIG_REACTION_PROB;
    }
}