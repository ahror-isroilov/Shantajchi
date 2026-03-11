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
import java.util.List;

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

    @Value("#{'${bot.target-chat-ids}'.split(',')}")
    private List<String> targetGroupIds;

    public void onUpdate(Update update) {
        if (!update.hasMessage() || !update.getMessage().hasText()) {
            log.warn("There is nothing to process!");
            return;
        }

        Message msg = update.getMessage();
        String chatId = msg.getChatId().toString();

        if (!targetGroupIds.contains(String.valueOf(chatId))) {
            log.info("Ignored message from unauthorized chat: {}", chatId);

            // Send the dismissive "I'm not looking for you" message
            botResponseService.sendText(chatId, "San bilan gaplashkim kelmayapti. Pshnx.", null);

            // Stop processing so it doesn't hit the AI or save to history
            return;
        }

        String text = msg.getText();
        String sender = resolveSenderName(msg);

        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatId),
                String.valueOf(Instant.now().getEpochSecond())
        );

        contextBuffer.push(chatId, sender, text);

        // ── 1. Direct @mention → treat as a direct reply (context-aware) ─────
        // The bot was explicitly called out — always respond with full context.
        if (isDirectMention(msg, text)) {
            log.debug("[Listener] Direct mention from {}", sender);
            botResponseService.handleDirectReply(msg);
            return;
        }

        // ── 2. Reply to bot or continuation of an existing bot thread ─────────
        // User replied to the bot's message, or replied within a thread the bot started.
        if (isReplyToBot(msg) || isPartOfBotThread(chatId, msg)) {
            log.debug("[Listener] Reply/thread continuation from {}", sender);
            botResponseService.handleDirectReply(msg);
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

    private boolean isPartOfBotThread(String chatId, Message msg) {
        if (!msg.isReply() || msg.getReplyToMessage() == null) return false;
        int threadRoot = threadResolver.resolveThreadRoot(chatId, msg);
        return historyService.hasHistory(chatId, threadRoot);
    }

    // ─────────────────────────────────────────────────────────────────────────

    private boolean isDirectMention(Message msg, String text) {
        // Direct @mention in text
        if (text.contains(BOT_USERNAME)) return true;

        // Reply to the bot's own message
        return msg.isReply()
                && msg.getReplyToMessage() != null
                && msg.getReplyToMessage().getFrom() != null
                && msg.getReplyToMessage().getFrom().getIsBot();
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
