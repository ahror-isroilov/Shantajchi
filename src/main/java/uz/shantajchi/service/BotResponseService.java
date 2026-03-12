package uz.shantajchi.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.SendChatAction;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaStore;
import uz.shantajchi.media.MediaType;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class BotResponseService {

    private final GeminiService geminiService;
    private final MediaSenderService mediaSenderService;
    private final MediaStore mediaStore;
    private final TelegramClient telegramClient;

    public BotResponseService(GeminiService geminiService,
                              MediaSenderService mediaSenderService,
                              MediaStore mediaStore,
                              TelegramClient telegramClient) {
        this.geminiService = geminiService;
        this.mediaSenderService = mediaSenderService;
        this.mediaStore = mediaStore;
        this.telegramClient = telegramClient;
    }


    public void handleDirectReply(Long groupId, Message incomingMsg) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();

        log.info("[BotResponse] Direct reply. chatId={} sender={}", chatId, senderName);
        sendChatAction(chatId);

        String raw = geminiService.generateReply(groupId, chatId, senderName, text);
        String clean = mediaSenderService.extractCleanText(raw);

        if (!clean.isBlank()) sendText(chatId, clean, incomingMsg.getMessageId());
        mediaSenderService.sendMediaIfPresent(chatId, raw);
    }


    public void handleDirectMediaReply(Long groupId, Message incomingMsg,
                                       String senderName, String userMessage) {
        String chatId = incomingMsg.getChatId().toString();
        log.info("[BotResponse] Media+caption reply. chatId={} sender={}", chatId, senderName);
        sendChatAction(chatId);

        String raw = geminiService.generateReply(groupId, chatId, senderName, userMessage);
        String clean = mediaSenderService.extractCleanText(raw);

        if (!clean.isBlank()) sendText(chatId, clean, incomingMsg.getMessageId());
        mediaSenderService.sendMediaIfPresent(chatId, raw);
    }


    public void generateAndSend(Long groupId, String chatId, TriggerReason reason) {
        log.info("[BotResponse] Proactive. chatId={} reason={}", chatId, reason);
        sendChatAction(chatId);

        String raw = geminiService.generateProactive(groupId, chatId, reason);
        String clean = mediaSenderService.extractCleanText(raw);

        if (!clean.isBlank()) sendText(chatId, clean, null);
        mediaSenderService.sendMediaIfPresent(chatId, raw);
    }


    /**
     * Sends a sticker or GIF for the given group, chosen at random.
     * Type preference: 60% sticker, 40% GIF.
     * Falls back through: same-group other type → lmao group → silent give-up.
     */
    public void sendMediaOnly(String chatId, MediaGroup group) {
        log.info("[BotResponse] Media-only. chatId={} group={}", chatId, group);

        boolean preferSticker = ThreadLocalRandom.current().nextDouble() < 0.60;

        // Try preferred type → other type in same group → lmao fallback
        String[] fileIds = new String[3];
        MediaType[] types = new MediaType[3];

        types[0] = preferSticker ? MediaType.ST : MediaType.GIF;
        types[1] = preferSticker ? MediaType.GIF : MediaType.ST;
        types[2] = preferSticker ? MediaType.ST : MediaType.GIF; // lmao fallback, same preferred type

        fileIds[0] = mediaStore.randomFileId(types[0], group);
        fileIds[1] = fileIds[0] == null ? mediaStore.randomFileId(types[1], group) : null;
        fileIds[2] = (fileIds[0] == null && fileIds[1] == null)
                ? mediaStore.randomFileId(types[2], MediaGroup.lmao) : null;

        for (int i = 0; i < 3; i++) {
            if (fileIds[i] != null) {
                mediaSenderService.sendFileId(chatId, types[i], fileIds[i], group);
                return;
            }
        }

        log.warn("[BotResponse] Media-only: no file found for group={}", group);
    }

    // ── Low-level senders ─────────────────────────────────────────────────────

    public void sendText(String chatId, String text, Integer replyToMessageId) {
        if (text == null || text.isBlank()) return;
        try {
            SendMessage.SendMessageBuilder builder = SendMessage.builder()
                    .chatId(chatId).text(text);
            if (replyToMessageId != null) builder.replyToMessageId(replyToMessageId);
            telegramClient.execute(builder.build());
        } catch (Exception e) {
            log.error("[BotResponse] sendText failed. chatId={}: {}", chatId, e.getMessage());
        }
    }

    public void sendChatAction(String chatId) {
        try {
            telegramClient.execute(SendChatAction.builder()
                    .chatId(chatId).action(ActionType.TYPING.toString()).build());
        } catch (Exception e) {
            log.debug("[BotResponse] sendChatAction failed: {}", e.getMessage());
        }
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }
}