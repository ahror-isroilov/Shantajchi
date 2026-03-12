package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.SendChatAction;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotResponseService {

    private final GeminiService geminiService;
    private final MediaSenderService mediaSenderService;
    private final TelegramClient telegramClient;

    public void handleDirectReply(Long groupId, Message incomingMsg) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();

        log.info("[BotResponse] Direct reply. chatId={} sender={}", chatId, senderName);

        sendChatAction(chatId);

        String rawReply = geminiService.generateReply(groupId, chatId, senderName, text);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        sendText(chatId, cleanReply, incomingMsg.getMessageId());
        mediaSenderService.sendMediaIfPresent(chatId, rawReply);
    }

    public void generateAndSend(Long groupId, String chatId,
                                DecisionEngine.TriggerReason reason) {
        log.info("[BotResponse] Proactive. chatId={} reason={}", chatId, reason);

        sendChatAction(chatId);

        String rawReply = geminiService.generateProactive(groupId, chatId, reason);
        String cleanReply = mediaSenderService.extractCleanText(rawReply);

        sendText(chatId, cleanReply, null);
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