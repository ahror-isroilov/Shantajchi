package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.SendChatAction;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.bots.AbsSender;
import uz.shantajchi.service.BotTriggerService.TriggerReason;

import java.util.List;

@Slf4j
@Service
public class BotResponseService {

    private final GeminiService geminiService;
    private final ThreadResolver threadResolver;
    private final ConversationHistoryService historyService;
    private final MediaSenderService mediaSenderService;
    private final AbsSender telegramSender;

    public BotResponseService(
            GeminiService geminiService,
            ThreadResolver threadResolver,
            ConversationHistoryService historyService,
            MediaSenderService mediaSenderService,
            @Lazy AbsSender telegramSender
    ) {
        this.geminiService = geminiService;
        this.threadResolver = threadResolver;
        this.historyService = historyService;
        this.mediaSenderService = mediaSenderService;
        this.telegramSender = telegramSender;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DIRECT REPLY PATH
    // ─────────────────────────────────────────────────────────────────────────

    public void handleDirectReply(Message incomingMsg) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();

        int threadRootId = threadResolver.resolveThreadRoot(chatId, incomingMsg);

        log.info("[BotResponse] Direct reply. chatId={}, thread={}, sender={}",
                chatId, threadRootId, senderName);

        sendChatAction(chatId);
        // Raw reply may contain [ST:*] or [GIF:*] tags
        String rawReply = geminiService.generateWithContext(chatId, threadRootId, senderName, text);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        // Send text first, then media below it
        Message sentMsg = sendText(chatId, cleanReply, incomingMsg.getMessageId());
        if (sentMsg != null) {
            threadResolver.registerBotMessageAsRoot(chatId, sentMsg.getMessageId());
        }
        mediaSenderService.sendMediaIfPresent(chatId, rawReply);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PROACTIVE PATH
    // ─────────────────────────────────────────────────────────────────────────

    public void generateAndSend(String chatId, List<String> recentMessages, TriggerReason reason) {
        log.info("[BotResponse] Proactive. chatId={}, reason={}", chatId, reason);
        sendChatAction(chatId);
        String rawReply = geminiService.generateProactive(chatId, recentMessages, reason);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        Message sentMsg = sendText(chatId, cleanReply, null);

        if (sentMsg != null) {
            int realMsgId = sentMsg.getMessageId();
            threadResolver.registerBotMessageAsRoot(chatId, realMsgId);

            ImmutableList<Content> history = geminiService.getLastProactiveHistory();
            historyService.saveHistory(chatId, realMsgId, history);

            log.info("[BotResponse] Proactive msg sent. msgId={} registered as thread root", realMsgId);
        }

        mediaSenderService.sendMediaIfPresent(chatId, rawReply);
    }

    // ─────────────────────────────────────────────────────────────────────────

    public Message sendText(String chatId, String text, Integer replyToMessageId) {
        try {
            SendMessage.SendMessageBuilder builder = SendMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .text(text);
            if (replyToMessageId != null) {
                builder.replyToMessageId(replyToMessageId);
            }
            return telegramSender.execute(builder.build());
        } catch (Exception e) {
            log.error("[BotResponse] Send failed for chatId={}", chatId, e);
            return null;
        }
    }

    /**
     * Sends a chat action (typing or choosing a sticker) to the group.
     * Telegram automatically clears this status after 5 seconds or when a message is sent.
     */
    public void sendChatAction(String chatId) {
        try {
            ActionType actionType = ActionType.TYPING;

            SendChatAction chatAction = SendChatAction.builder()
                    .chatId(String.valueOf(chatId))
                    .action(actionType.toString())
                    .build();

            telegramSender.execute(chatAction);
            log.debug("[BotResponse] Sent chat action {} to chatId={}", actionType, chatId);
        } catch (Exception e) {
            log.error("[BotResponse] Failed to send chat action to chatId={}", chatId, e);
        }
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }
}