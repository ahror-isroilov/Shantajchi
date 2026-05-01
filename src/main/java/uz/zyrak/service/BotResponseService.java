package uz.zyrak.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.ActionType;
import org.telegram.telegrambots.meta.api.methods.send.*;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.bots.BotInteractionClassifier;
import uz.zyrak.gemini.GeminiUnavailableException;
import uz.zyrak.gemini.TokenBudgetExceededException;
import uz.zyrak.media.MediaDecision;
import uz.zyrak.service.ConversationStateService.ConversationState;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class BotResponseService {

    private final GeminiService geminiService;
    private final TelegramClient mainTelegramClient;
    private final MediaDecisionEngine mediaDecisionEngine;
    private final ChatContextBuffer contextBuffer;
    private final BotInteractionClassifier interactionClassifier;
    private final String botName;

    private static final double MIMIC_PROB = 0.20;

    public BotResponseService(GeminiService geminiService,
                              TelegramClient telegramClient,
                              MediaDecisionEngine mediaDecisionEngine,
                              ChatContextBuffer contextBuffer,
                              BotInteractionClassifier interactionClassifier,
                              @Value("${bot.name:Mantyor}") String botName) {
        this.geminiService = geminiService;
        this.mainTelegramClient = telegramClient;
        this.mediaDecisionEngine = mediaDecisionEngine;
        this.contextBuffer = contextBuffer;
        this.interactionClassifier = interactionClassifier;
        this.botName = botName;
    }

    public void handleDirectReply(Long groupId, Message incomingMsg, BotContext ctx) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        String text = incomingMsg.getText();
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        log.info("[BotResponse] Direct reply. chatId={} sender={} user_id={}", chatId, senderName, senderId);
        sendChatAction(chatId, client);

        geminiService.generateReply(groupId, chatId, senderName, senderId, text, ctx)
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) return;

                    sendText(chatId, reply, incomingMsg.getMessageId(), client, effectiveBotName);

                    if (ctx != null && ctx.isBusinessPersona() && ctx.registeredBotId() != null
                            && text != null && !text.isBlank()) {
                        Long messageId = (long) incomingMsg.getMessageId();
                        String groupUsername = incomingMsg.getChat() != null
                                ? incomingMsg.getChat().getUserName() : null;
                        interactionClassifier.classifyAndSave(
                                ctx.registeredBotId(), groupId, senderId, senderName,
                                text, reply, messageId, groupUsername);
                    }

                    Thread.ofVirtual().start(() -> {
                        MediaDecision decision = mediaDecisionEngine.decideForDirectReply(reply, chatId, groupId);
                        if (decision.hasMedia()) {
                            sleep(decision.delayMs());
                            sendMedia(chatId, decision, client);
                        }
                    });
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    if (cause instanceof TokenBudgetExceededException tbe) {
                        log.warn("[BotResponse] Token budget exceeded for {}={}, skipping direct reply.",
                                tbe.getScopeType(), tbe.getScopeId());
                        return null;
                    }
                    if (cause instanceof GeminiUnavailableException) {
                        log.warn("[BotResponse] Gemini circuit breaker OPEN, skipping direct reply for chatId={}", chatId);
                        return null;
                    }
                    log.error("[BotResponse] generateReply failed. chatId={}: {}", chatId, ex.getMessage());
                    return null;
                });
    }

    /**
     * Called when the user intentionally asked about a YouTube video.
     * Passes the video URL as a native Gemini video part.
     */
    public void handleVideoReply(Long groupId, Message incomingMsg,
                                 String senderName, String youtubeUrl, BotContext ctx) {
        String chatId = incomingMsg.getChatId().toString();
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        String text = incomingMsg.getText();
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        log.info("[BotResponse] Video reply. chatId={} sender={} url={}", chatId, senderName, youtubeUrl);
        sendChatAction(chatId, client);

        geminiService.generateReplyWithVideo(groupId, chatId, senderName, senderId, text, youtubeUrl, ctx)
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) return;
                    sendText(chatId, reply, incomingMsg.getMessageId(), client, effectiveBotName);
                })
                .exceptionally(ex -> {
                    log.warn("[BotResponse] generateReplyWithVideo failed for url={}: {}", youtubeUrl, ex.getMessage());
                    // Fall back to plain reply without video context
                    geminiService.generateReply(groupId, chatId, senderName, senderId, text, ctx)
                            .thenAccept(reply -> {
                                if (reply != null && !reply.isBlank())
                                    sendText(chatId, reply, incomingMsg.getMessageId(), client, effectiveBotName);
                            });
                    return null;
                });
    }

    public void handleDirectReply(Long groupId, Message incomingMsg) {
        handleDirectReply(groupId, incomingMsg, null);
    }

    /**
     * Handles a direct reply in a private DM conversation with a white-label business bot.
     * Uses generateDmReply which assembles DM-aware context (no group-size block, private chat marker).
     * The chatId is the user's own Telegram ID (positive number).
     */
    public void handleDirectDmReply(Message incomingMsg, BotContext ctx) {
        Long userId = incomingMsg.getChatId();
        String chatIdStr = userId.toString();
        String senderName = resolveSenderName(incomingMsg);
        String text = incomingMsg.getText();
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        log.info("[BotResponse] DM reply. userId={} sender={} bot=@{}", userId, senderName,
                ctx != null ? ctx.botUsername() : "?");
        sendChatAction(chatIdStr, client);

        geminiService.generateDmReply(userId, senderName, text, ctx)
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) return;
                    sendText(chatIdStr, reply, incomingMsg.getMessageId(), client, effectiveBotName);

                    if (ctx != null && ctx.registeredBotId() != null && text != null && !text.isBlank()) {
                        interactionClassifier.classifyAndSave(
                                ctx.registeredBotId(), null, userId, senderName,
                                text, reply, (long) incomingMsg.getMessageId(), null);
                    }
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    if (cause instanceof TokenBudgetExceededException tbe) {
                        log.warn("[BotResponse] Token budget exceeded for DM userId={}", userId);
                        return null;
                    }
                    if (cause instanceof GeminiUnavailableException) {
                        log.warn("[BotResponse] Gemini unavailable, skipping DM reply for userId={}", userId);
                        return null;
                    }
                    log.error("[BotResponse] generateDmReply failed. userId={}: {}", userId, ex.getMessage());
                    return null;
                });
    }

    /**
     * Generates and sends a dynamic cutoff notice to a user who crossed the chit-chat threshold
     * on a white-label bot. The reply is produced through the normal assembly pipeline so it
     * comes out in the bot's configured voice, business name, and escalation contact.
     */
    public void handleCutoffReply(Long groupId, Message incomingMsg, BotContext ctx) {
        String chatId = incomingMsg.getChatId().toString();
        String senderName = resolveSenderName(incomingMsg);
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        String text = incomingMsg.getText();
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        log.info("[BotResponse] Cutoff reply. chatId={} sender={} user_id={}", chatId, senderName, senderId);
        sendChatAction(chatId, client);

        geminiService.generateCutoffNotice(groupId, chatId, senderName, senderId, text, ctx)
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) return;
                    sendText(chatId, reply, incomingMsg.getMessageId(), client, effectiveBotName);
                })
                .exceptionally(ex -> {
                    log.error("[BotResponse] generateCutoffNotice failed. chatId={}: {}",
                            chatId, ex.getMessage());
                    return null;
                });
    }

    public void handleDirectMediaReply(Long groupId, Message incomingMsg,
                                       String senderName, String userMessage, BotContext ctx) {
        String chatId = incomingMsg.getChatId().toString();
        Long senderId = incomingMsg.getFrom() != null ? incomingMsg.getFrom().getId() : null;
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        log.info("[BotResponse] Media+caption reply. chatId={} sender={} user_id={}", chatId, senderName, senderId);
        sendChatAction(chatId, client);

        geminiService.generateReply(groupId, chatId, senderName, senderId, userMessage, ctx)
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) return;

                    sendText(chatId, reply, incomingMsg.getMessageId(), client, effectiveBotName);

                    Thread.ofVirtual().start(() -> {
                        MediaDecision decision = mediaDecisionEngine.decideForDirectReply(reply, chatId, groupId);
                        if (decision.hasMedia()) {
                            sleep(decision.delayMs());
                            sendMedia(chatId, decision, client);
                        }
                    });
                })
                .exceptionally(ex -> {
                    log.error("[BotResponse] generateReply (media) failed. chatId={}: {}", chatId, ex.getMessage());
                    return null;
                });
    }

    public void handleDirectMediaReply(Long groupId, Message incomingMsg,
                                       String senderName, String userMessage) {
        handleDirectMediaReply(groupId, incomingMsg, senderName, userMessage, null);
    }

    public void generateAndSend(Long groupId, String chatId,
                                TriggerReason reason,
                                ConversationState state,
                                BotContext ctx) {
        log.info("[BotResponse] Proactive. chatId={} reason={} state={}", chatId, reason, state.state());
        TelegramClient client = resolveClient(ctx);
        String effectiveBotName = ctx != null ? ctx.effectiveName() : botName;

        MediaDecision decision = mediaDecisionEngine.decideProactive(state, reason, groupId);

        if (decision.isMediaOnly()) {
            log.info("[BotResponse] MEDIA_ONLY — skipping Gemini for chatId={}", chatId);
            sendMedia(chatId, decision, client);
            return;
        }

        sendChatAction(chatId, client);

        var replyFuture = shouldMimic(state)
                ? geminiService.generateMimic(groupId, chatId, reason, state, state.hotParticipant(), ctx)
                : geminiService.generateProactive(groupId, chatId, reason, state, ctx);

        replyFuture
                .thenAccept(reply -> {
                    if (reply == null || reply.isBlank()) {
                        if (decision.hasMedia()) sendMedia(chatId, decision, client);
                        return;
                    }

                    switch (decision.mode()) {
                        case TEXT_THEN_MEDIA -> {
                            sendText(chatId, reply, null, client, effectiveBotName);
                            Thread.ofVirtual().start(() -> {
                                sleep(decision.delayMs());
                                sendMedia(chatId, decision, client);
                            });
                        }
                        case MEDIA_THEN_TEXT -> {
                            sendMedia(chatId, decision, client);
                            int delay = decision.delayMs();
                            Thread.ofVirtual().start(() -> {
                                sleep(delay);
                                sendText(chatId, reply, null, client, effectiveBotName);
                            });
                        }
                        default -> {
                            sendText(chatId, reply, null, client, effectiveBotName);
                            Thread.ofVirtual().start(() -> {
                                MediaDecision async = mediaDecisionEngine.decideAmbiguous(
                                        reply, chatId, state, groupId);
                                if (async.hasMedia()) {
                                    sleep(async.delayMs());
                                    sendMedia(chatId, async, client);
                                }
                            });
                        }
                    }
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    if (cause instanceof TokenBudgetExceededException tbe) {
                        log.warn("[BotResponse] Token budget exceeded for {}={}, skipping reply.",
                                tbe.getScopeType(), tbe.getScopeId());
                        return null;
                    }
                    if (cause instanceof GeminiUnavailableException) {
                        log.warn("[BotResponse] Gemini circuit breaker OPEN, skipping proactive reply for chatId={}", chatId);
                        return null;
                    }
                    log.error("[BotResponse] generateAndSend failed. chatId={}: {}", chatId, ex.getMessage());
                    if (decision.hasMedia()) sendMedia(chatId, decision, client);
                    return null;
                });
    }

    public void generateAndSend(Long groupId, String chatId,
                                TriggerReason reason,
                                ConversationState state) {
        generateAndSend(groupId, chatId, reason, state, null);
    }

    private void sendMedia(String chatId, MediaDecision decision, TelegramClient client) {
        if (!decision.hasMedia()) return;
        try {
            switch (decision.type()) {
                case ST ->
                        client.execute(SendSticker.builder().chatId(chatId).sticker(new InputFile(decision.fileId())).build());
                case GIF ->
                        client.execute(SendVideo.builder().chatId(chatId).video(new InputFile(decision.fileId())).build());
                case VOICE ->
                        client.execute(SendVoice.builder().chatId(chatId).voice(new InputFile(decision.fileId())).build());
            }
            log.info("[BotResponse] Sent {} {} to {}", decision.type(), decision.group(), chatId);
        } catch (Exception e) {
            log.error("[BotResponse] sendMedia failed type={} group={}: {}",
                    decision.type(), decision.group(), e.getMessage());
        }
    }

    /**
     * Primary sendText — used internally with full context.
     * Pushes sent message into context buffer so the bot can reference what it just said.
     */
    private void sendText(String chatId, String text, Integer replyToMessageId,
                          TelegramClient client, String effectiveBotName) {
        if (text == null || text.isBlank()) return;
        try {
            SendMessage msg = SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .parseMode("HTML")
                    .build();
            if (replyToMessageId != null) msg.setReplyToMessageId(replyToMessageId);
            client.execute(msg);
            contextBuffer.push(chatId, effectiveBotName, text, null);
        } catch (Exception e) {
            log.warn("[BotResponse] sendText with HTML failed, retrying plain. chatId={}: {}", chatId, e.getMessage());
            try {
                SendMessage plain = new SendMessage(chatId, text);
                if (replyToMessageId != null) plain.setReplyToMessageId(replyToMessageId);
                client.execute(plain);
                contextBuffer.push(chatId, effectiveBotName, text, null);
            } catch (Exception e2) {
                log.error("[BotResponse] sendText failed. chatId={}: {}", chatId, e2.getMessage());
            }
        }
    }

    public void sendText(String chatId, String text, Integer replyToMessageId) {
        sendText(chatId, text, replyToMessageId, mainTelegramClient, botName);
    }

    public void sendChatAction(String chatId) {
        sendChatAction(chatId, mainTelegramClient);
    }

    private void sendChatAction(String chatId, TelegramClient client) {
        try {
            client.execute(SendChatAction.builder()
                    .chatId(chatId).action(ActionType.TYPING.toString()).build());
        } catch (Exception e) {
            log.debug("[BotResponse] sendChatAction failed: {}", e.getMessage());
        }
    }

    /**
     * Returns the white-label bot's client if ctx is present, otherwise the main bot's client.
     */
    private TelegramClient resolveClient(BotContext ctx) {
        return (ctx != null && ctx.client() != null) ? ctx.client() : mainTelegramClient;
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