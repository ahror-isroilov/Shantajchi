package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.reactions.SetMessageReaction;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionType;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionTypeEmoji;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sends emoji reactions to messages via Bot API 7.0+ setMessageReaction.
 * <p>
 * Used by DecisionEngine for REACT_ONLY and REPLY_AND_REACT actions.
 * Reactions are chosen from a curated pool that fits the bot's character —
 * no generic thumbs up, only reactions that feel like something Shantajchi
 * would actually press.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReactionService {
    private final TelegramClient telegramClient;

    private static final List<String> REACTION_POOL = List.of(
            "?",   // laughing hard
            "?",   // fire / this is good
            "?",   // stone face / unimpressed
            "?",   // dead from laughter / dark
            "?",   // calling someone a clown
            "?",   // watching / intrigued
            "?",   // deadpan
            "?",   // respect / chill
            "?",   // mischievous
            "?",   // salute / noted
            "?",   // facepalm
            "?",   // eye roll
            "?",   // unbothered
            "?"    // bored / yawn
    );

    /**
     * Reacts to a message with a random emoji from the pool.
     * Safe to call fire-and-forget — swallows all exceptions.
     */
    public void reactRandom(String chatId, int messageId) {
        String emoji = REACTION_POOL.get(
                ThreadLocalRandom.current().nextInt(REACTION_POOL.size()));
        react(chatId, messageId, emoji);
    }

    public void react(String chatId, int messageId, String emoji) {
        try {
            ReactionType reaction = ReactionTypeEmoji.builder()
                    .emoji(emoji)
                    .build();

            telegramClient.execute(SetMessageReaction.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .reactionTypes(List.of(reaction))
                    .isBig(false)
                    .build());

            log.debug("[Reaction] {} on msg={} in {}", emoji, messageId, chatId);
        } catch (Exception e) {
            log.warn("[Reaction] Failed to react {} on msg={}: {}", emoji, messageId, e.getMessage());
        }
    }

}
