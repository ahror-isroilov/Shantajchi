package uz.shantajchi.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMemberUpdated;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.shantajchi.bot.service.KnowledgeUpdateService;
import uz.shantajchi.bot.service.MemberKnowledgeService;
import uz.shantajchi.bot.service.MoodUpdateService;
import uz.shantajchi.bot.service.OwnerIntentClassifier;
import uz.shantajchi.group.GroupService;
import uz.shantajchi.service.*;

import java.time.Instant;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramUpdateListener {

    private final GroupService groupService;
    private final OwnerIntentClassifier ownerIntentClassifier;
    private final DecisionEngine decisionEngine;
    private final BotResponseService botResponseService;
    private final ChatContextBuffer contextBuffer;
    private final MoodUpdateService moodUpdateService;
    private final KnowledgeUpdateService knowledgeUpdateService;
    private final MemberKnowledgeService memberKnowledgeService;
    private final ConversationStateService conversationStateService;
    private final StringRedisTemplate redis;
    private final MediaPreprocessor mediaPreprocessor;

    @Value("${bot.telegram.username}")
    private String botUsername;

    public void onUpdate(Update update) {
        if (update.hasMyChatMember()) {
            handleMyChatMember(update.getMyChatMember());
            return;
        }

        if (!update.hasMessage()) return;
        Message msg = update.getMessage();
        if (msg == null) return;

        Long chatId = msg.getChatId();
        if (chatId > 0) return;

        if (!groupService.isActiveGroup(chatId)) {
            log.info("[Listener] Unregistered group {} — ignoring", chatId);
            return;
        }

        boolean hasText = msg.hasText();
        boolean hasVoice = msg.hasVoice();
        boolean hasPhoto = msg.hasPhoto();
        if (!hasText && !hasVoice && !hasPhoto) return;

        String sender = resolveSenderName(msg);
        String username = resolveUsername(msg);
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        String chatIdStr = String.valueOf(chatId);
        String replyToName = resolveReplyToName(msg);

        // ── Owner directive gate ──────────────────────────────────────────────
        // Only fires when the owner is explicitly addressing the bot
        if (userId != null) {
            Optional<Long> ownerId = groupService.getOwnerId(chatId);
            if (ownerId.isPresent() && ownerId.get().equals(userId) && isAddressedToBot(msg)) {
                String textToClassify = hasVoice
                        ? mediaPreprocessor.processVoiceSync(msg, sender, chatId)
                        : msg.getText();

                boolean wasDirective = ownerIntentClassifier.classify(
                        chatId, userId, chatIdStr, textToClassify, botResponseService);

                if (wasDirective) {
                    log.info("[Listener] Owner directive handled — skipping normal flow");
                    touchActivity(chatId, chatIdStr, userId, sender, username);
                    return;
                }

                // Not a directive — if it was a voice message, processVoiceSync already
                // transcribed and buffered it above. Don't process it again below.
                if (hasVoice && textToClassify != null) {
                    touchActivity(chatId, chatIdStr, userId, sender, username);
                    conversationStateService.maybeSnapshot(chatId, chatIdStr);
                    decisionEngine.onMessage(chatId, chatIdStr, msg);
                    return;
                }
            }
        }

        // ── Context buffering ─────────────────────────────────────────────────
        if (hasVoice) {
            // All voice messages (including owner's non-directive ones) get transcribed
            String transcription = mediaPreprocessor.processVoiceSync(msg, sender, chatId);
            if (transcription == null) {
                contextBuffer.push(chatIdStr, sender, "[voice message]", replyToName);
            }
        } else if (hasPhoto) {
            mediaPreprocessor.processImageAsync(msg, sender, chatId);
        } else {
            contextBuffer.push(chatIdStr, sender, msg.getText(), replyToName);
        }

        touchActivity(chatId, chatIdStr, userId, sender, username);
        conversationStateService.maybeSnapshot(chatId, chatIdStr);

        // ── Routing ───────────────────────────────────────────────────────────
        if (hasVoice || hasPhoto) {
            if (msg.getCaption() == null || msg.getCaption().isBlank()) {
                decisionEngine.onMessage(chatId, chatIdStr, msg);
            }
            return;
        }

        if (isDirectMention(msg.getText())) {
            botResponseService.handleDirectReply(chatId, msg);
            return;
        }

        if (isReplyToBot(msg)) {
            botResponseService.handleDirectReply(chatId, msg);
            return;
        }

        decisionEngine.onMessage(chatId, chatIdStr, msg);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isAddressedToBot(Message msg) {
        return isDirectMention(msg.getText())
                || isDirectMention(msg.getCaption())
                || isReplyToBot(msg);
    }

    private boolean isDirectMention(String text) {
        return text != null && text.contains("@" + botUsername);
    }

    private boolean isReplyToBot(Message msg) {
        return msg.isReply()
                && msg.getReplyToMessage() != null
                && msg.getReplyToMessage().getFrom() != null
                && msg.getReplyToMessage().getFrom().getIsBot();
    }

    private String resolveReplyToName(Message msg) {
        if (!msg.isReply()) return null;
        Message replied = msg.getReplyToMessage();
        if (replied == null || replied.getFrom() == null) return null;
        if (Boolean.TRUE.equals(replied.getFrom().getIsBot())) return null;
        String first = replied.getFrom().getFirstName();
        String last = replied.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }

    private void touchActivity(Long chatId, String chatIdStr, Long userId, String sender, String username) {
        groupService.touchLastActive(chatId);
        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatIdStr),
                String.valueOf(Instant.now().getEpochSecond())
        );
        if (userId != null) {
            memberKnowledgeService.upsertMember(
                    chatId, userId, sender, username, null, null, null, null, null);
        }
        moodUpdateService.maybeUpdate(chatId, chatIdStr);
        knowledgeUpdateService.maybeUpdate(chatId, chatIdStr);
    }

    private void handleMyChatMember(ChatMemberUpdated update) {
        ChatMember newStatus = update.getNewChatMember();
        Chat chat = update.getChat();
        Long addedBy = update.getFrom() != null ? update.getFrom().getId() : null;
        String status = newStatus.getStatus();

        log.info("[Listener] my_chat_member: group={} status={}", chat.getId(), status);
        switch (status) {
            case "member", "administrator" -> {
                if (addedBy != null) groupService.onBotAdded(chat, addedBy);
            }
            case "left", "kicked" -> groupService.onBotRemoved(chat.getId());
            default -> log.debug("[Listener] Unhandled member status: {}", status);
        }
    }

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }

    private String resolveUsername(Message msg) {
        if (msg.getFrom() == null) return null;
        return msg.getFrom().getUserName(); // null if user has no @username
    }
}