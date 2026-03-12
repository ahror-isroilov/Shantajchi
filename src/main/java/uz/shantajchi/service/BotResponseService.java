package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.SendChatAction;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotResponseService {

    private final GeminiService geminiService;
    private final ThreadResolver threadResolver;
    private final ConversationHistoryService historyService;
    private final MediaSenderService mediaSenderService;
    private final TelegramClient telegramClient;

    /**
     * @param groupId passed separately because it equals chatId for groups,
     *                but kept explicit for clarity and future-proofing
     */
    public void handleDirectReply(Long groupId, Message incomingMsg) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();
        int threadRootId = threadResolver.resolveThreadRoot(chatId, incomingMsg);

        log.info("[BotResponse] Direct reply. chatId={} thread={} sender={}",
                chatId, threadRootId, senderName);

        sendChatAction(chatId);

        String rawReply = geminiService.generateWithContext(
                groupId, chatId, threadRootId, senderName, text);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        Message sentMsg = sendText(chatId, cleanReply, incomingMsg.getMessageId());
        if (sentMsg != null) {
            threadResolver.registerBotMessageAsRoot(chatId, sentMsg.getMessageId());
        }
        mediaSenderService.sendMediaIfPresent(chatId, rawReply);
    }

    public void generateAndSend(Long groupId, String chatId,
                                List<String> recentMessages, DecisionEngine.TriggerReason reason) {
        log.info("[BotResponse] Proactive. chatId={} reason={}", chatId, reason);

        sendChatAction(chatId);

        String rawReply   = geminiService.generateProactive(groupId, chatId, recentMessages, reason);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        Message sentMsg = sendText(chatId, cleanReply, null);

        if (sentMsg != null) {
            int realMsgId = sentMsg.getMessageId();
            threadResolver.registerBotMessageAsRoot(chatId, realMsgId);

            ImmutableList<Content> history = geminiService.getLastProactiveHistory();
            historyService.saveHistory(chatId, realMsgId, history);
        }

        mediaSenderService.sendMediaIfPresent(chatId, rawReply);
    }

    public Message sendText(String chatId, String text, Integer replyToMessageId) {
        try {
            SendMessage.SendMessageBuilder builder = SendMessage.builder()
                    .chatId(chatId)
                    .text(text);
            if (replyToMessageId != null) {
                builder.replyToMessageId(replyToMessageId);
            }
            return telegramClient.execute(builder.build());
        } catch (Exception e) {
            log.error("[BotResponse] Send failed for chatId={}", chatId, e);
            return null;
        }
    }

    public void sendChatAction(String chatId) {
        try {
            telegramClient.execute(SendChatAction.builder()
                    .chatId(chatId)
                    .action(ActionType.TYPING.toString())
                    .build());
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
