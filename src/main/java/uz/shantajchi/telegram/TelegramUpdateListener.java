package uz.shantajchi.telegram;

import com.google.genai.Client;
import uz.shantajchi.gemini.GeminiKeyPool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMemberUpdated;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.admin.bots.BotContext;
import uz.shantajchi.admin.bots.BotRegistryService;
import uz.shantajchi.admin.bots.PersonaTemplate;
import uz.shantajchi.bot.service.KnowledgeUpdateService;
import uz.shantajchi.bot.service.MemberKnowledgeService;
import uz.shantajchi.bot.service.MoodUpdateService;
import uz.shantajchi.bot.service.OwnerIntentClassifier;
import uz.shantajchi.group.GroupService;
import uz.shantajchi.service.*;

import java.time.Instant;
import java.util.List;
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
    private final GeminiKeyPool keyPool;
    private final BotRegistryService botRegistryService;

    @Value("${bot.telegram.username}")
    private String mainBotUsername;

    private final String liteModelId;

    public TelegramUpdateListener(GroupService groupService,
                                  OwnerIntentClassifier ownerIntentClassifier,
                                  DecisionEngine decisionEngine,
                                  BotResponseService botResponseService,
                                  ChatContextBuffer contextBuffer,
                                  MoodUpdateService moodUpdateService,
                                  KnowledgeUpdateService knowledgeUpdateService,
                                  MemberKnowledgeService memberKnowledgeService,
                                  ConversationStateService conversationStateService,
                                  StringRedisTemplate redis,
                                  MediaPreprocessor mediaPreprocessor,
                                  TelegramClient telegramClient,
                                  GeminiKeyPool keyPool,
                                  BotRegistryService botRegistryService,
                                  @Value("${bot.telegram.username}") String mainBotUsername,
                                  @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModelId) {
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
        this.keyPool = keyPool;
        this.botRegistryService = botRegistryService;
        this.mainBotUsername = mainBotUsername;
        this.liteModelId = liteModelId;
    }

    public void onUpdate(Update update) {
        BotContext ctx = new BotContext(null, mainBotUsername, mainBotUsername,
                null, PersonaTemplate.SHANTAJOR, null, null, mainTelegramClient);
        onUpdate(update, ctx);
    }

    public void onUpdate(Update update, BotContext ctx) {
        if (update.hasMyChatMember()) {
            handleMyChatMember(update.getMyChatMember(), ctx);
            return;
        }

        if (!update.hasMessage()) return;
        Message msg = update.getMessage();
        if (msg == null) return;

        // Automatic forwards are channel posts mirrored to a linked discussion group.
        // They come from user id=777000 (Telegram system), not from real users.
        // Push to context buffer so the bot is aware of channel content, but never respond.
        if (Boolean.TRUE.equals(msg.getIsAutomaticForward())) {
            if (msg.hasText()) {
                String chatIdStr = String.valueOf(msg.getChatId());
                contextBuffer.push(chatIdStr, "[Channel post]", msg.getText(), null);
            }
            return;
        }

        Long chatId = msg.getChatId();

        if (chatId > 0) {
            if (msg.hasText() && msg.getText().startsWith("/start")) {
                handleStart(chatId, msg, ctx);
            }
            return;
        }

        // White-label bots are not registered in the groups table — skip that check.
        // Main bot uses the groups table to verify the group is active.
        if (!ctx.isWhiteLabel() && !groupService.isActiveGroup(chatId)) {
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

        if (userId != null && !ctx.isBusinessPersona()) {
            Optional<Long> ownerId = groupService.getOwnerId(chatId);
            if (ownerId.isPresent() && ownerId.get().equals(userId) && isAddressedToBot(msg, ctx)) {
                String textToClassify = hasVoice
                        ? mediaPreprocessor.processVoiceSync(msg, sender, chatId, ctx)
                        : msg.getText();

                boolean wasDirective = ownerIntentClassifier.classify(
                        chatId, userId, chatIdStr, textToClassify, botResponseService);

                if (wasDirective) {
                    log.info("[Listener] Owner directive handled — skipping normal flow");
                    touchActivity(chatId, chatIdStr, userId, sender, username, ctx);
                    return;
                }

                if (hasVoice && textToClassify != null) {
                    touchActivity(chatId, chatIdStr, userId, sender, username, ctx);
                    conversationStateService.maybeSnapshot(chatId, chatIdStr);
                    decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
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

        touchActivity(chatId, chatIdStr, userId, sender, username, ctx);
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

        if (isReplyToBot(msg, ctx)) {
            botResponseService.handleDirectReply(chatId, msg, ctx);
            return;
        }

        // Message mentions or replies to a different bot — don't respond directly,
        // just let it flow into DecisionEngine as normal conversation context.
        if (isAddressedToOtherBot(msg, ctx)) {
            decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
            return;
        }

        decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
    }

    private static final String WELCOME_PROMPT = """
            You are Shantajor — a witty, charismatic AI bot for Telegram groups.
            Someone just messaged you /start in a private chat.
            Write a warm welcome message in Uzbek. And tell them to add you to their group by pressing the (Guruhga qo'shish) button below.
            
            Rules:
            - 1-2 sentences maximum
            - No greetings like "Salom!" at the start — dive straight in
            - Each run should feel slightly different — don't repeat the same phrasing
            
            Output only the message text. Nothing else.
            """;

    private static final int WELCOME_DRAFT_ID = 1;

    private void handleStart(Long chatId, Message msg, BotContext ctx) {
        String botUsername = ctx != null ? ctx.botUsername() : mainBotUsername;
        TelegramClient client = ctx != null && ctx.client() != null
                ? ctx.client() : mainTelegramClient;

        InlineKeyboardButton addButton = InlineKeyboardButton.builder()
                .text("➕ Guruhga qo'shish")
                .url("https://t.me/" + botUsername + "?startgroup=true")
                .build();

        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboard(List.of(new InlineKeyboardRow(addButton)))
                .build();

        Thread.ofVirtual().start(() -> {
            try {
                StringBuilder accumulated = new StringBuilder();

                Client _streamClient = keyPool.acquire();
                try (var stream = _streamClient.models
                        .generateContentStream(liteModelId, WELCOME_PROMPT, null)) {

                    for (var chunk : stream) {
                        String part = chunk.text();
                        if (part == null || part.isEmpty()) continue;

                        accumulated.append(part);
                        client.execute(
                                org.telegram.telegrambots.meta.api.methods.send.SendMessageDraft.builder()
                                        .chatId(chatId)
                                        .draftId(WELCOME_DRAFT_ID)
                                        .text(accumulated.toString())
                                        .build()
                        );
                    }
                } finally {
                    keyPool.release(_streamClient);
                }

                // Stream finished — send the final message with keyboard
                String finalText = accumulated.toString().strip();
                if (finalText.isEmpty()) finalText = fallbackWelcome();

                client.execute(SendMessage.builder()
                        .chatId(chatId)
                        .text(finalText)
                        .replyMarkup(keyboard)
                        .build());

            } catch (Exception e) {
                log.warn("[Listener] Streaming welcome failed for chatId={}: {}", chatId, e.getMessage());
                try {
                    client.execute(SendMessage.builder()
                            .chatId(chatId)
                            .text(fallbackWelcome())
                            .replyMarkup(keyboard)
                            .build());
                } catch (Exception ex) {
                    log.warn("[Listener] Fallback welcome also failed for chatId={}: {}", chatId, ex.getMessage());
                }
            }
        });
    }

    private String fallbackWelcome() {
        return """
                Assalomu alaykum. Men guruhlarda ishlayman.
                Pastdagi tugmani bosib meni guruhingiga qo'shing 👇""";
    }

    private boolean isAddressedToBot(Message msg, BotContext ctx) {
        return isDirectMention(msg.getText(), ctx)
                || isDirectMention(msg.getCaption(), ctx)
                || isReplyToBot(msg, ctx);
    }

    private boolean isAddressedToOtherBot(Message msg, BotContext ctx) {
        String myUsername = ctx != null ? ctx.botUsername() : mainBotUsername;

        // If the message directly mentions us, it's addressed to us — not to another bot.
        // This handles the channel-linked discussion group case where the reply_to_message
        // is a channel post whose sender appears as a bot (GroupAnonymousBot / Channel_Bot).
        if (msg.hasText() && msg.getText().contains("@" + myUsername)) return false;

        // Text mentions a @bot that isn't us
        if (msg.hasText()) {
            String text = msg.getText();
            int atIndex = text.indexOf('@');
            while (atIndex >= 0) {
                int end = atIndex + 1;
                while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end))
                        || text.charAt(end) == '_')) {
                    end++;
                }
                String mentioned = text.substring(atIndex + 1, end);
                if (!mentioned.isEmpty() && !mentioned.equalsIgnoreCase(myUsername)) {
                    return true;
                }
                atIndex = text.indexOf('@', end);
            }
        }

        // Reply to a different bot's message — but ignore channel-post bots
        // (GroupAnonymousBot, Channel_Bot) since those are just Telegram's mechanism
        // for representing channel posts in linked discussion groups.
        if (msg.isReply() && msg.getReplyToMessage() != null) {
            var from = msg.getReplyToMessage().getFrom();
            if (from != null && Boolean.TRUE.equals(from.getIsBot())) {
                String repliedUsername = from.getUserName();
                if (repliedUsername != null
                        && !repliedUsername.equalsIgnoreCase(myUsername)
                        && !repliedUsername.equalsIgnoreCase("GroupAnonymousBot")
                        && !repliedUsername.equalsIgnoreCase("Channel_Bot")) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isDirectMention(String text, BotContext ctx) {
        if (text == null) return false;
        String username = ctx != null ? ctx.botUsername() : mainBotUsername;
        return text.contains("@" + username);
    }

    private boolean isReplyToBot(Message msg, BotContext ctx) {
        if (!msg.isReply()) return false;
        Message replied = msg.getReplyToMessage();
        if (replied == null || replied.getFrom() == null) return false;
        if (!Boolean.TRUE.equals(replied.getFrom().getIsBot())) return false;
        String repliedUsername = replied.getFrom().getUserName();
        if (repliedUsername == null) return false;
        String expectedUsername = ctx != null ? ctx.botUsername() : mainBotUsername;
        return repliedUsername.equalsIgnoreCase(expectedUsername);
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

    private void touchActivity(Long chatId, String chatIdStr, Long userId,
                               String sender, String username, BotContext ctx) {
        boolean isWhiteLabel = ctx != null && ctx.isWhiteLabel();

        if (isWhiteLabel) {
            botRegistryService.touchGroupActive(ctx.registeredBotId());
        } else {
            groupService.touchLastActive(chatId);
        }

        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatIdStr),
                String.valueOf(Instant.now().getEpochSecond())
        );

        if (!isWhiteLabel) {
            if (userId != null) {
                memberKnowledgeService.upsertMember(
                        chatId, userId, sender, username, null, null, null, null, null);
            }
            moodUpdateService.maybeUpdate(chatId, chatIdStr);
            knowledgeUpdateService.maybeUpdate(chatId, chatIdStr);
        }
    }

    private void handleMyChatMember(ChatMemberUpdated update, BotContext ctx) {
        ChatMember newStatus = update.getNewChatMember();
        Chat chat = update.getChat();
        Long addedBy = update.getFrom() != null ? update.getFrom().getId() : null;
        String status = newStatus.getStatus();

        log.info("[Listener] my_chat_member: group={} status={} whiteLabel={}",
                chat.getId(), status, ctx != null && ctx.isWhiteLabel());

        if (ctx != null && ctx.isWhiteLabel()) {
            switch (status) {
                case "member", "administrator" -> botRegistryService.handleBotAddedToGroup(
                        ctx.registeredBotId(), chat.getId(), chat.getTitle());
                case "left", "kicked" -> botRegistryService.handleBotRemovedFromGroup(ctx.registeredBotId());
                default -> log.debug("[Listener] Unhandled member status for white-label: {}", status);
            }
        } else {
            switch (status) {
                case "member", "administrator" -> {
                    if (addedBy != null) groupService.onBotAdded(chat, addedBy);
                }
                case "left", "kicked" -> groupService.onBotRemoved(chat.getId());
                default -> log.debug("[Listener] Unhandled member status: {}", status);
            }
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