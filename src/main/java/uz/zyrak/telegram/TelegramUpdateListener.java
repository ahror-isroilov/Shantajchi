package uz.zyrak.telegram;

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
import org.telegram.telegrambots.meta.api.objects.webapp.WebAppInfo;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.bots.BotRegistryService;
import uz.zyrak.admin.bots.PersonaTemplate;
import uz.zyrak.bot.service.MemberKnowledgeService;
import uz.zyrak.bot.service.OwnerIntentClassifier;
import uz.zyrak.group.GroupAdminSyncService;
import uz.zyrak.group.GroupService;
import uz.zyrak.group.repository.GroupTelegramAdminRepository;
import uz.zyrak.admin.subscription.SubscriptionService;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.bot.tools.GroupToolSettings;
import uz.zyrak.group.repository.GroupConfigRepository;
import uz.zyrak.service.YouTubeContextExtractor;
import uz.zyrak.service.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Slf4j
@Component
public class TelegramUpdateListener {

    private final GroupService groupService;
    private final GroupAdminSyncService groupAdminSyncService;
    private final GroupTelegramAdminRepository groupTelegramAdminRepo;
    private final SubscriptionService subscriptionService;
    private final YouTubeContextExtractor youTubeExtractor;
    private final OwnerIntentClassifier ownerIntentClassifier;
    private final DecisionEngine decisionEngine;
    private final BusinessDecisionEngine businessDecisionEngine;
    private final BotResponseService botResponseService;
    private final ChatContextBuffer contextBuffer;
    private final MemberKnowledgeService memberKnowledgeService;
    private final StringRedisTemplate redis;
    private final MediaPreprocessor mediaPreprocessor;
    private final TelegramClient mainTelegramClient;
    private final BotRegistryService botRegistryService;
    private final GroupConfigRepository groupConfigRepository;

    @Value("${bot.telegram.username}")
    private String mainBotUsername;

    @Value("${app.dashboard-url:https://admin.zyrak.uz}")
    private String dashboardUrl;


    public TelegramUpdateListener(GroupService groupService,
                                  GroupAdminSyncService groupAdminSyncService,
                                  GroupTelegramAdminRepository groupTelegramAdminRepo,
                                  SubscriptionService subscriptionService,
                                  YouTubeContextExtractor youTubeExtractor,
                                  OwnerIntentClassifier ownerIntentClassifier,
                                  DecisionEngine decisionEngine,
                                  BusinessDecisionEngine businessDecisionEngine,
                                  BotResponseService botResponseService,
                                  ChatContextBuffer contextBuffer,
                                  MemberKnowledgeService memberKnowledgeService,
                                  StringRedisTemplate redis,
                                  MediaPreprocessor mediaPreprocessor,
                                  TelegramClient telegramClient,
                                  BotRegistryService botRegistryService,
                                  GroupConfigRepository groupConfigRepository,
                                  @Value("${bot.telegram.username}") String mainBotUsername) {
        this.groupService = groupService;
        this.groupAdminSyncService = groupAdminSyncService;
        this.groupTelegramAdminRepo = groupTelegramAdminRepo;
        this.subscriptionService = subscriptionService;
        this.youTubeExtractor = youTubeExtractor;
        this.ownerIntentClassifier = ownerIntentClassifier;
        this.decisionEngine = decisionEngine;
        this.businessDecisionEngine = businessDecisionEngine;
        this.botResponseService = botResponseService;
        this.contextBuffer = contextBuffer;
        this.memberKnowledgeService = memberKnowledgeService;
        this.redis = redis;
        this.mediaPreprocessor = mediaPreprocessor;
        this.mainTelegramClient = telegramClient;
        this.botRegistryService = botRegistryService;
        this.groupConfigRepository = groupConfigRepository;
        this.mainBotUsername = mainBotUsername;
    }

    public void onUpdate(Update update) {
        BotContext ctx = new BotContext(null, mainBotUsername, mainBotUsername,
                null, PersonaTemplate.ZYRAK, null, null, false, (short) 100, mainTelegramClient, null);
        onUpdate(update, ctx);
    }

    public void onUpdate(Update update, BotContext ctx) {
        if (update.hasMyChatMember()) {
            handleMyChatMember(update.getMyChatMember(), ctx);
            return;
        }

        if (update.hasChatMember()) {
            handleChatMemberUpdate(update.getChatMember(), ctx);
            return;
        }

        if (!update.hasMessage()) return;
        Message msg = update.getMessage();
        if (msg == null) return;

        if (Boolean.TRUE.equals(msg.getIsAutomaticForward())) {
            if (msg.hasText()) {
                contextBuffer.push(String.valueOf(msg.getChatId()), "[Channel post]", msg.getText(), null);
            }
            return;
        }

        Long chatId = msg.getChatId();

        if (chatId > 0) {
            if (msg.hasText() && msg.getText().startsWith("/start")) {
                handleStart(chatId, msg, ctx);
                return;
            }
            if (ctx.isWhiteLabel() && ctx.isBusinessPersona()) {
                onWhiteLabelDm(msg, ctx);
            }
            return;
        }

        if (ctx.isWhiteLabel()) {
            if (ctx.isBusinessPersona()) {
                onWhiteLabelMessage(msg, ctx);
            } else {
                onZyrakMessage(msg, ctx);
            }
        } else {
            onZyrakMessage(msg, ctx);
        }
    }

    private void onWhiteLabelDm(Message msg, BotContext ctx) {
        Long userId = msg.getChatId();
        String chatIdStr = String.valueOf(userId);
        String sender = resolveSenderName(msg);

        boolean hasText  = msg.hasText();
        boolean hasVoice = msg.hasVoice();
        boolean hasPhoto = msg.hasPhoto();
        if (!hasText && !hasVoice && !hasPhoto) return;

        if (!isDmAllowed(ctx)) {
            log.debug("[Listener][DM] Bot={} DM not allowed — plan gate or feature disabled", ctx.botUsername());
            return;
        }

        log.info("[Listener][DM] bot=@{} user={} sender={} hasText={} hasVoice={} hasPhoto={}",
                ctx.botUsername(), userId, sender, hasText, hasVoice, hasPhoto);

        if (hasVoice) {
            String transcription = mediaPreprocessor.processVoiceSync(msg, sender, userId, ctx);
            if (transcription == null) {
                contextBuffer.push(chatIdStr, sender, "[voice message]", null);
            }
        } else if (hasPhoto) {
            mediaPreprocessor.processImageAsync(msg, sender, userId, ctx);
        } else {
            contextBuffer.push(chatIdStr, sender, msg.getText(), null);
        }

        touchWhiteLabelActivity(userId, chatIdStr);

        BusinessDecisionEngine.DirectEngagementDecision decision =
                businessDecisionEngine.decideForDirectEngagement(userId, chatIdStr, msg, ctx);

        switch (decision) {
            case REPLY  -> botResponseService.handleDirectDmReply(msg, ctx);
            case CUTOFF -> botResponseService.handleCutoffReply(userId, msg, ctx);
            case DROP_SILENT -> log.info("[Listener][DM] DROP_SILENT for user={}", userId);
        }
    }

    private boolean isDmAllowed(BotContext ctx) {
        if (ctx.registeredBotId() == null) return false;
        try {
            uz.zyrak.admin.bots.RegisteredBot bot =
                    botRegistryService.findById(ctx.registeredBotId()).orElse(null);
            if (bot == null || !bot.isDmRepliesEnabled()) return false;
            SubscriptionPlan plan = subscriptionService.getActivePlan(bot.getOwnerId());
            return plan.canUseDmReplies();
        } catch (Exception e) {
            log.warn("[Listener][DM] isDmAllowed check failed for bot={}: {}", ctx.botUsername(), e.getMessage());
            return false;
        }
    }

    private void onWhiteLabelMessage(Message msg, BotContext ctx) {
        Long chatId = msg.getChatId();
        String chatIdStr = String.valueOf(chatId);
        String sender = resolveSenderName(msg);
        String replyToName = resolveReplyToName(msg);

        boolean hasText = msg.hasText();
        boolean hasVoice = msg.hasVoice();
        boolean hasPhoto = msg.hasPhoto();
        if (!hasText && !hasVoice && !hasPhoto) return;

        log.info("[Listener][WL] bot=@{} group={} sender={} hasText={} hasVoice={} hasPhoto={}",
                ctx.botUsername(), chatId, sender, hasText, hasVoice, hasPhoto);

        handleHasVoice(msg, ctx, chatId, chatIdStr, sender, replyToName, hasVoice, hasPhoto);

        touchWhiteLabelActivity(chatId, chatIdStr);

        boolean directMention = hasText && isDirectMention(msg.getText(), ctx);
        boolean replyToBot = isReplyToBot(msg, ctx);

        if (directMention || replyToBot) {
            String trigger = directMention ? "Direct mention" : "Reply to bot";
            BusinessDecisionEngine.DirectEngagementDecision decision =
                    businessDecisionEngine.decideForDirectEngagement(chatId, chatIdStr, msg, ctx);

            switch (decision) {
                case REPLY -> {
                    log.info("[Listener][WL] {} → REPLY", trigger);
                    botResponseService.handleDirectReply(chatId, msg, ctx);
                }
                case DROP_SILENT -> log.info("[Listener][WL] {} → DROP_SILENT (chit-chat)", trigger);
                case CUTOFF -> {
                    log.info("[Listener][WL] {} → CUTOFF (user put in stiff cooldown)", trigger);
                    botResponseService.handleCutoffReply(chatId, msg, ctx);
                }
            }
            return;
        }

        if (hasVoice || hasPhoto) return;

        log.info("[Listener][WL] Plain text → BusinessDecisionEngine");
        businessDecisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
    }

    private void onZyrakMessage(Message msg, BotContext ctx) {
        Long chatId = msg.getChatId();
        String chatIdStr = String.valueOf(chatId);
        String sender = resolveSenderName(msg);
        String username = resolveUsername(msg);
        Long userId = msg.getFrom() != null ? msg.getFrom().getId() : null;
        boolean fromBot = msg.getFrom() != null && Boolean.TRUE.equals(msg.getFrom().getIsBot());
        String replyToName = resolveReplyToName(msg);

        if (!ctx.isWhiteLabel() && !groupService.isActiveGroup(chatId)) {
            log.info("[Listener] Unregistered group {} — ignoring", chatId);
            return;
        }

        // Enrich Zyrak context with tool settings for this group
        if (!ctx.isWhiteLabel() && ctx.toolSettings() == null) {
            ctx = enrichWithToolSettings(ctx, chatId);
        }

        boolean hasText = msg.hasText();
        boolean hasVoice = msg.hasVoice();
        boolean hasPhoto = msg.hasPhoto();
        if (!hasText && !hasVoice && !hasPhoto) return;

        if (hasText) {
            String youtubeUrl = youTubeExtractor.extractIfIntentional(msg);
            if (youtubeUrl != null) {
                log.info("[Listener] YouTube intent detected for group={} url={}", chatId, youtubeUrl);
                botResponseService.handleVideoReply(chatId, msg, sender, youtubeUrl, ctx);
                touchZyrakActivity(chatId, chatIdStr, userId, sender, username, ctx, fromBot);
                return;
            }
        }

        if (!ctx.isWhiteLabel() && userId != null && isAddressedToBot(msg, ctx)) {
            Optional<Long> ownerId = groupService.getOwnerId(chatId);
            boolean isOwner = ownerId.isPresent() && ownerId.get().equals(userId);
            boolean isGroupAdmin = !isOwner
                    && groupTelegramAdminRepo.existsByIdGroupIdAndIdTelegramUserId(chatId, userId);

            boolean canRunDirective = isOwner
                    || (isGroupAdmin && ownerId.isPresent()
                    && subscriptionService.getActivePlan(ownerId.get()).canUseDirectives());

            if (canRunDirective) {
                Long directiveIssuerId = isOwner ? userId : ownerId.get();

                String textToClassify = hasVoice
                        ? mediaPreprocessor.processVoiceSync(msg, sender, chatId, ctx)
                        : msg.getText();

                boolean wasDirective = ownerIntentClassifier.classify(
                        chatId, directiveIssuerId, chatIdStr, textToClassify, botResponseService);

                if (wasDirective) {
                    log.info("[Listener] Directive handled by {} (isOwner={} isAdmin={}) — skipping normal flow",
                            userId, isOwner, isGroupAdmin);
                    touchZyrakActivity(chatId, chatIdStr, userId, sender, username, ctx, fromBot);
                    return;
                }

                if (hasVoice && textToClassify != null) {
                    touchZyrakActivity(chatId, chatIdStr, userId, sender, username, ctx, fromBot);
                    decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
                    return;
                }
            }
        }

        handleHasVoice(msg, ctx, chatId, chatIdStr, sender, replyToName, hasVoice, hasPhoto);

        touchZyrakActivity(chatId, chatIdStr, userId, sender, username, ctx, fromBot);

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

        // Name detection — respond when the bot's name appears in the message text
        if (hasText && isNameMention(msg.getText(), chatId, ctx)) {
            log.info("[Listener] Name mention detected in group={} sender={}", chatId, sender);
            botResponseService.handleDirectReply(chatId, msg, ctx);
            return;
        }

        if (isAddressedToOtherBot(msg, ctx)) {
            decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
            return;
        }

        decisionEngine.onMessage(chatId, chatIdStr, msg, ctx);
    }

    private void handleHasVoice(Message msg, BotContext ctx, Long chatId, String chatIdStr, String sender, String replyToName, boolean hasVoice, boolean hasPhoto) {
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
    }

    private void touchWhiteLabelActivity(Long chatId, String chatIdStr) {
        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatIdStr),
                String.valueOf(Instant.now().getEpochSecond())
        );
    }

    private void touchZyrakActivity(Long chatId, String chatIdStr, Long userId,
                                    String sender, String username, BotContext ctx, boolean fromBot) {
        redis.opsForValue().set(
                contextBuffer.lastMessageKey(chatIdStr),
                String.valueOf(Instant.now().getEpochSecond())
        );

        if (ctx != null && ctx.isWhiteLabel()) return;

        groupService.touchLastActive(chatId);
        // Never record bot accounts (including Zyrak's own copies, other bots) as group members.
        if (userId != null && !fromBot) {
            memberKnowledgeService.upsertMember(chatId, userId, sender, username, null);
        }
    }

    private void handleStart(Long chatId, Message msg, BotContext ctx) {
        boolean isWhiteLabel = ctx != null && ctx.isWhiteLabel();

        if (isWhiteLabel) {
            handleWhiteLabelStart(chatId, ctx);
        } else {
            handleZyrakStart(chatId);
        }
    }

    private void handleZyrakStart(Long chatId) {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboard(List.of(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text("Dashboardni ochish")
                                .webApp(WebAppInfo.builder().url(dashboardUrl).build())
                                .build()
                )))
                .build();

        try {
            mainTelegramClient.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text("Salom! Men Zyrak — biznesingiz uchun AI bot platformasi.\n\n"
                            + "Nima qila olaman:\n"
                            + "• Mijozlar savollariga 24/7 avtomatik javob berish\n"
                            + "• Mahsulot, narx va xizmatlar haqida ma'lumot berish\n"
                            + "• Shikoyat va so'rovlarni qabul qilib, egasiga xabar berish\n"
                            + "• O'z nomingiz va brendingiz bilan white-label bot yaratish\n"
                            + "• Bilimlar bazasi orqali aniq va izchil javoblar\n\n"
                            + "Botni sozlash va boshqarish uchun dashboard paneliga kiring 👇")
                    .replyMarkup(keyboard)
                    .build());
        } catch (Exception e) {
            log.warn("[Listener] Zyrak start message failed for chatId={}: {}", chatId, e.getMessage());
        }
    }

    private void handleWhiteLabelStart(Long chatId, BotContext ctx) {
        String botName = ctx.effectiveName();
        String text = "Salom! Men " + botName + " - sizning guruhingiz uchun AI yordamchiman.\n\n"
                + "Bot sozlamalari va boshqaruv @zyrakuzbot orqali amalga oshiriladi. "
                + "Sozlamalar uchun @zyrakuzbot ga /start yuboring 👉 @zyrakuzbot";

        try {
            ctx.client().execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .build());
        } catch (Exception e) {
            log.warn("[Listener] White-label start message failed for chatId={}: {}", chatId, e.getMessage());
        }
    }

    private boolean isAddressedToBot(Message msg, BotContext ctx) {
        return isDirectMention(msg.getText(), ctx)
                || isDirectMention(msg.getCaption(), ctx)
                || isReplyToBot(msg, ctx);
    }

    private boolean isAddressedToOtherBot(Message msg, BotContext ctx) {
        String myUsername = ctx != null ? ctx.botUsername() : mainBotUsername;

        if (msg.hasText() && msg.getText().contains("@" + myUsername)) return false;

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

        if (msg.isReply() && msg.getReplyToMessage() != null) {
            var from = msg.getReplyToMessage().getFrom();
            if (from != null && from.getIsBot()) {
                String repliedUsername = from.getUserName();
                return repliedUsername != null
                        && !repliedUsername.equalsIgnoreCase(myUsername)
                        && !repliedUsername.equalsIgnoreCase("GroupAnonymousBot")
                        && !repliedUsername.equalsIgnoreCase("Channel_Bot");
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
        if (!replied.getFrom().getIsBot()) return false;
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

    private void handleChatMemberUpdate(ChatMemberUpdated update, BotContext ctx) {
        if (ctx != null && ctx.isWhiteLabel()) return;

        Long groupId = update.getChat().getId();
        if (groupId == null || groupId > 0) return;

        var user = update.getNewChatMember().getUser();
        if (user == null || Boolean.TRUE.equals(user.getIsBot())) return;

        Long telegramUserId = user.getId();
        String newStatus = update.getNewChatMember().getStatus();

        log.info("[Listener] chat_member: group={} user={} newStatus={}", groupId, telegramUserId, newStatus);

        // Keep member_profiles in step with real membership: drop leavers, add joiners.
        if ("left".equals(newStatus) || "kicked".equals(newStatus)) {
            memberKnowledgeService.removeMember(groupId, telegramUserId);
        } else {
            memberKnowledgeService.upsertMember(
                    groupId, telegramUserId, resolveUserName(user), user.getUserName(), null);
        }

        if ("administrator".equals(newStatus) || "creator".equals(newStatus)) {
            groupAdminSyncService.onAdminPromoted(groupId, telegramUserId, newStatus);
        } else {
            groupAdminSyncService.onAdminDemoted(groupId, telegramUserId);
        }
    }

    private String resolveUserName(org.telegram.telegrambots.meta.api.objects.User user) {
        String first = user.getFirstName();
        String last = user.getLastName();
        return (last != null && !last.isBlank()) ? first + " " + last : first;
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

    /**
     * Enrich the default Zyrak BotContext with tool settings loaded from GroupConfig.
     */
    private BotContext enrichWithToolSettings(BotContext ctx, Long groupId) {
        GroupToolSettings settings;
        try {
            settings = groupConfigRepository.findByGroupGroupId(groupId)
                    .map(GroupToolSettings::fromConfig)
                    .orElse(GroupToolSettings.defaults());
        } catch (Exception e) {
            settings = GroupToolSettings.defaults();
        }
        return new BotContext(
                ctx.registeredBotId(), ctx.botUsername(), ctx.botName(),
                ctx.lockedGroupId(), ctx.personaTemplate(), ctx.communicationStyle(),
                ctx.personalityOverride(), ctx.chitChatMode(), ctx.responseRate(),
                ctx.client(), settings
        );
    }

    /**
     * Returns true if the message text contains the bot's configured name
     * (case-insensitive), without requiring an @mention or reply.
     * For Zyrak: checks the GroupConfig.botName (defaults to "Zyrak").
     * For white-label: checks ctx.botName().
     */
    private boolean isNameMention(String text, Long groupId, BotContext ctx) {
        if (text == null || text.isBlank()) return false;

        String botName;
        if (ctx.isWhiteLabel()) {
            botName = ctx.effectiveName();
        } else {
            // Load the configured bot name for this group
            botName = groupConfigRepository.findByGroupGroupId(groupId)
                    .map(uz.zyrak.group.GroupConfig::getBotName)
                    .orElse("Zyrak");
        }

        if (botName == null || botName.isBlank()) return false;

        // Don't match if it's already an @mention (that path is handled separately)
        String lowerText = text.toLowerCase();
        String lowerName = botName.toLowerCase();

        if (lowerText.contains("@" + (ctx.botUsername() != null ? ctx.botUsername().toLowerCase() : ""))) {
            return false; // Already handled by isDirectMention
        }

        return lowerText.contains(lowerName);
    }
}
