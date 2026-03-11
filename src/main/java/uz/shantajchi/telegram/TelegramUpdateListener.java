package uz.shantajchi.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import uz.shantajchi.service.*;

import java.time.Instant;

/**
 * Receives every Telegram update and routes it through the trigger pipeline.
 * <p>
 * Wire this into your TelegramLongPollingBot#onUpdateReceived() or
 * your Spring Webhook controller — wherever you receive raw Updates.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramUpdateListener {

    private final BotTriggerService botTriggerService;
    private final ChatContextBuffer contextBuffer;
    private final StringRedisTemplate redis;
    private final BotResponseService botResponseService;
    private final ConversationHistoryService historyService;
    private final ThreadResolver threadResolver;

    @Value("${bot.telegram.username}")
    private String BOT_USERNAME;

    public void onUpdate(Update update) {
        if (!update.hasMessage() || !update.getMessage().hasText()) return;

        Message msg = update.getMessage();
        long chatId = msg.getChatId();
        String text = msg.getText();
        String sender = resolveSenderName(msg);

        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatId),
                String.valueOf(Instant.now().getEpochSecond())
        );

        contextBuffer.push(chatId, sender, text);

        // ── Direct mention (@bot) → existing mention handler ─────────────────
        if (isDirectMention(msg, text)) return;

        // ── Reply to bot or continuation of a bot thread → context path ───────
        if (isReplyToBot(msg) || isPartOfBotThread(chatId, msg)) {
            botResponseService.handleDirectReply(msg);  // ← wires in the method
            return;
        }

        // ── Everything else → smart trigger engine ────────────────────────────
        botTriggerService.onNewMessage(text, chatId);
    }

    private boolean isReplyToBot(Message msg) {
        return msg.isReply()
                && msg.getReplyToMessage() != null
                && msg.getReplyToMessage().getFrom() != null
                && msg.getReplyToMessage().getFrom().getIsBot();
    }

    private boolean isPartOfBotThread(long chatId, Message msg) {
        if (!msg.isReply() || msg.getReplyToMessage() == null) return false;
        int threadRoot = threadResolver.resolveThreadRoot(chatId, msg);
        return historyService.hasHistory(chatId, threadRoot);
    }

    // ─────────────────────────────────────────────────────────────────────────

    private boolean isDirectMention(Message msg, String text) {
        // Direct @mention in text
        if (text.contains(BOT_USERNAME)) return true;

        // Reply to the bot's own message
        if (msg.isReply()
                && msg.getReplyToMessage() != null
                && msg.getReplyToMessage().getFrom() != null
                && msg.getReplyToMessage().getFrom().getIsBot()) {
            return true;
        }
        return false;
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank())
                ? first + " " + last
                : first;
    }
}
