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

import java.time.Duration;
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
    private final ConversationHistoryService historyService;
    private final ThreadResolver threadResolver;
    private final MoodUpdateService moodUpdateService;
    private final KnowledgeUpdateService knowledgeUpdateService;
    private final MemberKnowledgeService memberKnowledgeService;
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
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        String chatIdStr = String.valueOf(chatId);

        if (userId != null) {
            Optional<Long> ownerId = groupService.getOwnerId(chatId);
            if (ownerId.isPresent() && ownerId.get().equals(userId)) {
                boolean wasDirective = ownerIntentClassifier.classify(chatId, userId, msg.getText());
                if (wasDirective) {
                    log.info("[Listener] Owner directive saved — skipping normal flow");
                    return;
                }
            }
        }

        if (hasVoice) {
            String transcription = mediaPreprocessor.processVoiceSync(msg, sender);
            if (transcription == null) {
                contextBuffer.push(chatIdStr, sender, "[voice message]");
            }
        } else if (hasPhoto) {
            if (msg.getCaption() != null && !msg.getCaption().isBlank()) {
                contextBuffer.push(chatIdStr, sender, msg.getCaption());
            }
            mediaPreprocessor.processImageAsync(msg, sender);
        } else {
            contextBuffer.push(chatIdStr, sender, msg.getText());
        }

        groupService.touchLastActive(chatId);
        redis.opsForValue().set(
                contextBuffer.lastMessageKey(String.valueOf(chatId)),
                String.valueOf(Instant.now().getEpochSecond())
        );

        if (userId != null) {
            memberKnowledgeService.upsertMember(chatId, userId, sender, null, null);
        }

        moodUpdateService.maybeUpdate(chatId, String.valueOf(chatId));
        knowledgeUpdateService.maybeUpdate(
                chatId, String.valueOf(chatId),
                userId != null ? userId : 0L, sender);

        if (hasText && isDirectMention(msg.getText())) {
            botResponseService.handleDirectReply(chatId, msg);
            return;
        }

        if (isReplyToBot(msg) || isPartOfBotThread(chatIdStr, msg)) {
            botResponseService.handleDirectReply(chatId, msg);
            return;
        }

        decisionEngine.onMessage(chatId, String.valueOf(chatId), msg);
    }

    private void handleMyChatMember(ChatMemberUpdated update) {
        ChatMember newStatus = update.getNewChatMember();
        Chat chat = update.getChat();
        Long addedBy = update.getFrom() != null ? update.getFrom().getId() : null;
        String status = newStatus.getStatus();

        log.info("[Listener] my_chat_member: group={} status={}", chat.getId(), status);
        String lockKey = "lock:group_status:" + chat.getId();
        Boolean isFirstEvent = redis.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(2));

        if (Boolean.FALSE.equals(isFirstEvent)) {
            log.info("[Listener] Ignoring concurrent my_chat_member event for group {}", chat.getId());
            return;
        }
        switch (status) {
            case "member", "administrator" -> {
                if (addedBy != null) groupService.onBotAdded(chat, addedBy);
            }
            case "left", "kicked" -> groupService.onBotRemoved(chat.getId());
            default -> log.debug("[Listener] Unhandled member status: {}", status);
        }
    }

    private boolean isDirectMention(String text) {
        return text.contains("@" + botUsername);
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

    private String resolveSenderName(Message msg) {
        if (msg.getFrom() == null) return "Unknown";
        String first = msg.getFrom().getFirstName();
        String last = msg.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }
}