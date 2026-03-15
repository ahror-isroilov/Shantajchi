package uz.shantajchi.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.*;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.media.MediaDecision;
import uz.shantajchi.service.ConversationStateService.ConversationState;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.concurrent.ThreadLocalRandom;

/**
 * All bot output — text, media, and reactions — flows through here.
 * <p>
 * Sequence logic per path:
 * <p>
 * Direct reply (mention / reply-to-bot):
 * 1. Generate text (Gemini)
 * 2. Send text immediately
 * 3. After text: ask MediaDecisionEngine for a contextual sticker (low prob, async)
 * <p>
 * Proactive (DecisionEngine-triggered):
 * 1. Ask MediaDecisionEngine for a decision synchronously
 * — if MEDIA_ONLY: skip Gemini, send media, done
 * — otherwise: generate text (Gemini, maybe mimic mode)
 * 2. Sequence text + media per MediaDecision.mode and delayMs
 * <p>
 * Media is dispatched via the private sendMedia() method — MediaSenderService
 * tag-parsing is gone, this class owns the send calls directly.
 */
@Slf4j
@Service
public class BotResponseService {

    private final GeminiService geminiService;
    private final TelegramClient telegramClient;
    private final MediaDecisionEngine mediaDecisionEngine;
    private final ChatContextBuffer contextBuffer;
    private final String botName;

    private static final double MIMIC_PROB = 0.20;

    public BotResponseService(GeminiService geminiService,
                              TelegramClient telegramClient,
                              MediaDecisionEngine mediaDecisionEngine,
                              ChatContextBuffer contextBuffer,
                              @Value("${bot.name:Mantyor}") String botName) {
        this.geminiService = geminiService;
        this.telegramClient = telegramClient;
        this.mediaDecisionEngine = mediaDecisionEngine;
        this.contextBuffer = contextBuffer;
        this.botName = botName;
    }

    // ── Direct reply ──────────────────────────────────────────────────────────

    public void handleDirectReply(Long groupId, Message incomingMsg) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        String text = incomingMsg.getText();

        log.info("[BotResponse] Direct reply. chatId={} sender={} user_id={}", chatId, senderName, senderId);
        sendChatAction(chatId);

        String reply = geminiService.generateReply(groupId, chatId, senderName, senderId, text);
        if (reply == null || reply.isBlank()) return;

        sendText(chatId, reply, incomingMsg.getMessageId());

        // Async: maybe send a contextual sticker after a delay
        String finalReply = reply;
        Thread.ofVirtual().start(() -> {
            MediaDecision decision = mediaDecisionEngine.decideForDirectReply(finalReply, chatId);
            if (decision.hasMedia()) {
                sleep(decision.delayMs());
                sendMedia(chatId, decision);
            }
        });
    }

    public void handleDirectMediaReply(Long groupId, Message incomingMsg,
                                       String senderName, String userMessage) {
        String chatId = incomingMsg.getChatId().toString();
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        log.info("[BotResponse] Media+caption reply. chatId={} sender={} user_id={}", chatId, senderName, senderId);
        sendChatAction(chatId);

        String reply = geminiService.generateReply(groupId, chatId, senderName, senderId, userMessage);
        if (reply == null || reply.isBlank()) return;

        sendText(chatId, reply, incomingMsg.getMessageId());

        String finalReply = reply;
        Thread.ofVirtual().start(() -> {
            MediaDecision decision = mediaDecisionEngine.decideForDirectReply(finalReply, chatId);
            if (decision.hasMedia()) {
                sleep(decision.delayMs());
                sendMedia(chatId, decision);
            }
        });
    }

    // ── Proactive ─────────────────────────────────────────────────────────────

    public void generateAndSend(Long groupId, String chatId,
                                TriggerReason reason,
                                ConversationState state) {
        log.info("[BotResponse] Proactive. chatId={} reason={} state={}",
                chatId, reason, state.state());

        // Step 1: get media decision synchronously — this may tell us to skip Gemini
        MediaDecision decision = mediaDecisionEngine.decideProactive(state, reason);

        // Step 2: MEDIA_ONLY — skip Gemini entirely
        if (decision.isMediaOnly()) {
            log.info("[BotResponse] MEDIA_ONLY — skipping Gemini for chatId={}", chatId);
            sendMedia(chatId, decision);
            return;
        }

        // Step 3: generate text (maybe mimic mode)
        sendChatAction(chatId);
        String reply = shouldMimic(state)
                ? geminiService.generateMimic(groupId, chatId, reason, state, state.hotParticipant())
                : geminiService.generateProactive(groupId, chatId, reason, state);

        if (reply == null || reply.isBlank()) {
            // Text generation failed but we might still have media queued
            if (decision.hasMedia()) sendMedia(chatId, decision);
            return;
        }

        // Step 4: sequence delivery based on mode
        switch (decision.mode()) {

            case TEXT_THEN_MEDIA -> {
                sendText(chatId, reply, null);
                String finalReply = reply;
                MediaDecision finalDecision = decision;
                Thread.ofVirtual().start(() -> {
                    sleep(finalDecision.delayMs());
                    sendMedia(chatId, finalDecision);
                });
            }

            case MEDIA_THEN_TEXT -> {
                sendMedia(chatId, decision);
                String finalReply = reply;
                int delay = decision.delayMs();
                Thread.ofVirtual().start(() -> {
                    sleep(delay);
                    sendText(chatId, finalReply, null);
                });
            }

            // TEXT_ONLY (no media decided) — check if we need ambiguous async path
            default -> {
                sendText(chatId, reply, null);
                String finalReply = reply;
                ConversationState finalState = state;
                Thread.ofVirtual().start(() -> {
                    MediaDecision async = mediaDecisionEngine.decideAmbiguous(
                            finalReply, chatId, finalState);
                    if (async.hasMedia()) {
                        sleep(async.delayMs());
                        sendMedia(chatId, async);
                    }
                });
            }
        }
    }

    // ── Media dispatch ────────────────────────────────────────────────────────

    private void sendMedia(String chatId, MediaDecision decision) {
        if (!decision.hasMedia()) return;
        try {
            switch (decision.type()) {
                case ST -> sendSticker(chatId, decision.fileId());
                case GIF -> sendGif(chatId, decision.fileId());
                case VOICE -> sendVoice(chatId, decision.fileId());
            }
            log.info("[BotResponse] Sent {} {} to {}", decision.type(), decision.group(), chatId);
        } catch (Exception e) {
            log.error("[BotResponse] sendMedia failed type={} group={}: {}",
                    decision.type(), decision.group(), e.getMessage());
        }
    }

    private void sendSticker(String chatId, String fileId) throws Exception {
        telegramClient.execute(SendSticker.builder()
                .chatId(chatId)
                .sticker(new InputFile(fileId))
                .build());
    }

    private void sendGif(String chatId, String fileId) throws Exception {
        telegramClient.execute(SendVideo.builder()
                .chatId(chatId)
                .video(new InputFile(fileId))
                .build());
    }

    private void sendVoice(String chatId, String fileId) throws Exception {
        telegramClient.execute(SendVoice.builder()
                .chatId(chatId)
                .voice(new InputFile(fileId))
                .build());
    }


    public void sendText(String chatId, String text, Integer replyToMessageId) {
        if (text == null || text.isBlank()) return;
        try {
            SendMessage sendMessage = new SendMessage(chatId, text);
            if (replyToMessageId != null) sendMessage.setReplyToMessageId(replyToMessageId);
            telegramClient.execute(sendMessage);

            contextBuffer.push(chatId, botName, text, null);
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

    private boolean shouldMimic(ConversationState state) {
        if (state == null) return false;
        if (state.hotParticipant() == null || state.hotParticipant().isBlank()) return false;
        if (state.is("DEAD") || state.is("CASUAL")) return false;
        return ThreadLocalRandom.current().nextDouble() < MIMIC_PROB;
    }

    private void sleep(int ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }
}