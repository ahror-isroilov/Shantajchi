package uz.shantajchi.telegram;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMemberUpdated;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.admin.bots.BotContext;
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
    private final TelegramClient mainTelegramClient;

    @Value("${bot.telegram.username}")
    private String mainBotUsername;

    public TelegramUpdateListener(GroupService groupService, OwnerIntentClassifier ownerIntentClassifier, DecisionEngine decisionEngine, BotResponseService botResponseService, ChatContextBuffer contextBuffer, MoodUpdateService moodUpdateService, KnowledgeUpdateService knowledgeUpdateService, MemberKnowledgeService memberKnowledgeService, ConversationStateService conversationStateService, StringRedisTemplate redis, MediaPreprocessor mediaPreprocessor, TelegramClient telegramClient, @Value("${bot.telegram.username}") String mainBotUsername) {
        this.groupService = groupService;
        this.ownerIntentClassifier = ownerIntentClassifier;
        this.decisionEngine = decisionEngine;
        this.botResponseService = botResponseService;
        this.contextBuffer = contextBuffer;
        this.moodUpdateService = moodUpdateService;
        this.knowledgeUpdateService = knowledgeUpdateService;
        this.memberKnowledgeService = memberKnowledgeService;
        this.conversationStateService = conversationStateService;
        this.redis = redis;
        this.mediaPreprocessor = mediaPreprocessor;
        this.mainTelegramClient = telegramClient;
        this.mainBotUsername = mainBotUsername;
    }

    // Main bot entry point — builds a default BotContext and delegates
    public void onUpdate(Update update) {
        BotContext ctx = new BotContext(null, mainBotUsername, mainBotUsername, null, null, mainTelegramClient);
        onUpdate(update, ctx);
    }

    // White-label and main bot shared entry point
    public void onUpdate(Update update, BotContext ctx) {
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

        if (userId != null) {
            Optional<Long> ownerId = groupService.getOwnerId(chatId);
            if (ownerId.isPresent() && ownerId.get().equals(userId) && isAddressedToBot(msg, ctx)) {
                String textToClassify = hasVoice ? mediaPreprocessor.processVoiceSync(msg, sender, chatId, ctx) : msg.getText();

                boolean wasDirective = ownerIntentClassifier.classify(chatId, userId, chatIdStr, textToClassify, botResponseService);

                if (wasDirective) {
                    log.info("[Listener] Owner directive handled — skipping normal flow");
                    touchActivity(chatId, chatIdStr, userId, sender, username);
                    return;
                }

                if (hasVoice && textToClassify != null) {
                    touchActivity(chatId, chatIdStr, userId, sender, username);
                    conversationStateService.maybeSnapshot(chatId, chatIdStr);
                    decisionEngine.onMessage(chatId, chatIdStr, msg);
                    return;
                }
            }
        }

        if (hasVoice) {
            String transcription = mediaPreprocessor.processVoiceSync(msg, sender, chatId, ctx);
            if (transcription == null) {
                contextBuffer.push(chatIdStr, sender, "[voice message]", replyToName);
            }
        } else if (hasPhoto) {
            mediaPreprocessor.processImageAsync(msg, sender, chatId, ctx);
        } else {
            contextBuffer.push(chatIdStr, sender, msg.getText(), replyToName);
        }

        touchActivity(chatId, chatIdStr, userId, sender, username);
        conversationStateService.maybeSnapshot(chatId, chatIdStr);

        if (hasVoice || hasPhoto) {
            if (msg.getCaption() == null || msg.getCaption().isBlank()) {
                decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
            }
            return;
        }

        if (isDirectMention(msg.getText(), ctx)) {
            botResponseService.handleDirectReply(chatId, msg, ctx);
            return;
        }

        if (isReplyToBot(msg)) {
            botResponseService.handleDirectReply(chatId, msg, ctx);
            return;
        }

        decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
    }

    private boolean isAddressedToBot(Message msg, BotContext ctx) {
        return isDirectMention(msg.getText(), ctx) || isDirectMention(msg.getCaption(), ctx) || isReplyToBot(msg);
    }

    private boolean isDirectMention(String text, BotContext ctx) {
        if (text == null) return false;
        String username = ctx != null ? ctx.botUsername() : mainBotUsername;
        return text.contains("@" + username);
    }

    private boolean isReplyToBot(Message msg) {
        return msg.isReply() && msg.getReplyToMessage() != null && msg.getReplyToMessage().getFrom() != null && msg.getReplyToMessage().getFrom().getIsBot();
    }

    private String resolveReplyToName(Message msg) {
        if (!msg.isReply()) return null;
        Message replied = msg.getReplyToMessage();
        if (replied == null || replied.getFrom() == null) return null;
        if (replied.getFrom().getIsBot()) return null;
        String first = replied.getFrom().getFirstName();
        String last = replied.getFrom().getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
    }

    private void touchActivity(Long chatId, String chatIdStr, Long userId, String sender, String username) {
        groupService.touchLastActive(chatId);
        redis.opsForValue().set(contextBuffer.lastMessageKey(chatIdStr), String.valueOf(Instant.now().getEpochSecond()));
        if (userId != null) {
            memberKnowledgeService.upsertMember(chatId, userId, sender, username, null, null, null, null, null);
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
        return msg.getFrom().getUserName();
    }
}