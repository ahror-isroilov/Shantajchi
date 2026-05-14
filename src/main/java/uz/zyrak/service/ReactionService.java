package uz.zyrak.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.reactions.SetMessageReaction;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionType;
import org.telegram.telegrambots.meta.api.objects.reactions.ReactionTypeEmoji;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReactionService {

    private final TelegramClient telegramClient;

    private static final List<String> POOL_GENERAL = List.of(
            "🤣", "🔥", "🗿", "💀", "🤡", "👀", "😐", "🤙", "😈", "🫡", "🤦", "🙄", "💅", "🥱"
    );

    public void reactRandom(String chatId, int messageId) {
        String emoji = POOL_GENERAL.get(ThreadLocalRandom.current().nextInt(POOL_GENERAL.size()));
        react(chatId, messageId, emoji, false);
    }

    public void react(String chatId, int messageId, String emoji) {
        react(chatId, messageId, emoji, false);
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

            log.debug("[Reaction] {} on msg={} in {}", emoji, messageId, chatId);
        } catch (Exception e) {
            log.warn("[Reaction] Failed {} on msg={}: {}", emoji, messageId, e.getMessage());
        }
    }
}
