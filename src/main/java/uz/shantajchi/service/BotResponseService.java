package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.bots.AbsSender;
import uz.shantajchi.service.BotTriggerService.TriggerReason;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotResponseService {

    private final GeminiService geminiService;
    private final ThreadResolver threadResolver;
    private final ConversationHistoryService historyService;
    private final AbsSender telegramSender;

    // ─────────────────────────────────────────────────────────────────────────
    // DIRECT REPLY PATH
    // ─────────────────────────────────────────────────────────────────────────

    public void handleDirectReply(Message incomingMsg) {
        long chatId = incomingMsg.getChatId();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();

        int threadRootId = threadResolver.resolveThreadRoot(chatId, incomingMsg);

        log.info("[BotResponse] Direct reply. chatId={}, thread={}, sender={}",
                chatId, threadRootId, senderName);

        // GeminiService handles history load + save internally for context replies
        String reply = geminiService.generateWithContext(chatId, threadRootId, senderName, text);

        Message sentMsg = sendText(chatId, reply, incomingMsg.getMessageId());
        if (sentMsg != null) {
            threadResolver.registerBotMessageAsRoot(chatId, sentMsg.getMessageId());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PROACTIVE PATH
    // ─────────────────────────────────────────────────────────────────────────

    public void generateAndSend(long chatId, List<String> recentMessages, TriggerReason reason) {
        log.info("[BotResponse] Proactive. chatId={}, reason={}", chatId, reason);

        // Step 1: Generate reply.
        // We do NOT pass a message ID here — generateProactive() no longer saves
        // history itself, because we don't have the real Telegram message ID yet.
        // History is saved below after Telegram assigns the real message ID.
        String reply = geminiService.generateProactive(chatId, recentMessages, reason);

        // Step 2: Send to Telegram — this gives us the real message ID
        Message sentMsg = sendText(chatId, reply, null);

        if (sentMsg != null) {
            int realMsgId = sentMsg.getMessageId();

            // Step 3: Register as thread root so future replies trace back here
            threadResolver.registerBotMessageAsRoot(chatId, realMsgId);

            // Step 4: Save history under the REAL message ID.
            // GeminiService exposes the last Chat snapshot via getLastProactiveHistory()
            // so we can persist it here under the correct key.
            ImmutableList<Content> history = geminiService.getLastProactiveHistory();
            historyService.saveHistory(chatId, realMsgId, history);

            log.info("[BotResponse] Proactive msg sent. msgId={} registered as thread root", realMsgId);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────

    private Message sendText(long chatId, String text, Integer replyToMessageId) {
        try {
            SendMessage.SendMessageBuilder builder = SendMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .text(text);
            if (replyToMessageId != null) {
                builder.replyToMessageId(replyToMessageId);
            }
            return (Message) telegramSender.execute(builder.build());
        } catch (Exception e) {
            log.error("[BotResponse] Send failed for chatId={}", chatId, e);
            return null;
        }
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }
}