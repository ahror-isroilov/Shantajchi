package uz.zyrak.admin.bots;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatAdministrators;
import org.telegram.telegrambots.meta.api.methods.groupadministration.LeaveChat;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updates.DeleteWebhook;
import org.telegram.telegrambots.meta.api.methods.updates.GetWebhookInfo;
import org.telegram.telegrambots.meta.api.methods.updates.SetWebhook;
import org.telegram.telegrambots.meta.api.objects.WebhookInfo;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.admin.bots.OnboardingVerifierService.BotIdentity;
import uz.zyrak.admin.bots.OnboardingVerifierService.OnboardingResult;
import uz.zyrak.bot.tools.GroupToolSettings;
import uz.zyrak.group.GroupConfig;
import uz.zyrak.group.repository.GroupConfigRepository;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

@Slf4j
@Service
public class BotRegistryService {

    private final RegisteredBotRepository botRepo;
    private final TokenEncryptionService encryption;
    private final OnboardingVerifierService verifier;
    private final TelegramClient mainTelegramClient;
    private final GroupConfigRepository groupConfigRepository;

    @Value("${app.base-url}")
    private String baseUrl;

    private LoadingCache<Long, TelegramClient> clientCache;

    public BotRegistryService(RegisteredBotRepository botRepo,
                              TokenEncryptionService encryption,
                              OnboardingVerifierService verifier,
                              TelegramClient mainTelegramClient,
                              GroupConfigRepository groupConfigRepository) {
        this.botRepo = botRepo;
        this.encryption = encryption;
        this.verifier = verifier;
        this.mainTelegramClient = mainTelegramClient;
        this.groupConfigRepository = groupConfigRepository;
    }

    @PostConstruct
    void init() {
        this.clientCache = Caffeine.newBuilder()
                .maximumSize(500)
                .build(this::loadClient);
        log.info("[BotRegistry] Caffeine client cache initialised (max 500 bots)");
    }


    public TelegramClient getClient(Long registeredBotId) {
        return clientCache.get(registeredBotId);
    }

    @Transactional(readOnly = true)
    public Optional<BotContext> resolveContext(String webhookSecret, Long groupId) {
        return botRepo.findByWebhookSecret(webhookSecret)
                .filter(RegisteredBot::isActive)
                .filter(bot -> {
                    // Bot not yet assigned to any group — allow through so
                    // my_chat_member can assign it
                    if (!bot.isAssigned()) return true;
                    // Bot assigned — only accept updates from its group
                    return groupId.equals(bot.getGroupId());
                })
                .map(bot -> toBotContext(bot, groupId));
    }

    /**
     * Resolves a BotContext by webhook secret alone, without group filtering.
     * Used for private chat updates (e.g. /start) where chatId is the user's
     * personal ID, not the assigned group.
     */
    public Optional<BotContext> resolveBySecret(String webhookSecret) {
        return botRepo.findByWebhookSecret(webhookSecret)
                .filter(RegisteredBot::isActive)
                .map(bot -> toBotContext(bot, bot.getGroupId()));
    }

    public Optional<RegisteredBot> findById(Long registeredBotId) {
        return botRepo.findById(registeredBotId);
    }


    @Transactional
    public RegisteredBot register(Long ownerId, String plainToken,
                                  PersonaTemplate personaTemplate) {
        TelegramClient tempClient = new OkHttpTelegramClient(plainToken);
        BotIdentity identity = verifier.validateToken(tempClient);
        if (identity == null) {
            throw new IllegalArgumentException(
                    "Invalid bot token. Check the token from BotFather and try again.");
        }

        String encToken = encryption.encrypt(plainToken);

        // Look up any existing row by username (stable key — encToken changes every encryption call
        // due to random IV in AES-256-GCM, so it cannot be used for dedup lookups)
        Optional<RegisteredBot> existing = botRepo.findByBotUsername(identity.username());
        if (existing.isPresent()) {
            RegisteredBot bot = existing.get();
            if (bot.isActive()) {
                throw new IllegalStateException("This bot token is already registered.");
            }
            bot.setActive(true);
            bot.setOwnerId(ownerId);
            bot.setBotTokenEnc(encToken);
            bot.setPersonaTemplate(personaTemplate != null ? personaTemplate : PersonaTemplate.ZYRAK);
            bot.setWebhookSecret(generateWebhookSecret());
            bot = botRepo.save(bot);

            registerWebhook(tempClient, bot.getWebhookSecret(), identity.username());
            clientCache.put(bot.getId(), tempClient);

            if (bot.isAssigned()) {
                bot = runVerification(bot);
            }

            log.info("[BotRegistry] Reactivated @{} (id={}) persona={} group={} status={}",
                    identity.username(), bot.getId(), bot.getPersonaTemplate(),
                    bot.getGroupId(), bot.getOnboardingStatus());
            notifyRegistered(ownerId, bot);
            return bot;
        }

        validateWebhookOwnership(tempClient, identity.username());

        String secret = generateWebhookSecret();
        RegisteredBot bot = RegisteredBot.builder()
                .ownerId(ownerId)
                .botTokenEnc(encToken)
                .botUsername(identity.username())
                .botName(identity.firstName())
                .webhookSecret(secret)
                .personaTemplate(personaTemplate != null ? personaTemplate : PersonaTemplate.ZYRAK)
                .active(true)
                .build();
        bot = botRepo.save(bot);

        registerWebhook(tempClient, secret, identity.username());
        clientCache.put(bot.getId(), tempClient);

        log.info("[BotRegistry] Registered @{} (id={}) persona={} for ownerId={}",
                identity.username(), bot.getId(), bot.getPersonaTemplate(), ownerId);
        notifyRegistered(ownerId, bot);
        return bot;
    }

    /**
     * Registers a bot that was created via the Telegram Managed Bots flow (Bot API 9.6).
     * The token is already fetched from Telegram — no manual paste needed.
     *
     * If a row already exists for this bot (token rotation scenario), only the token is
     * updated and the webhook re-registered. Everything else is preserved.
     *
     * @param ownerId           Zyrak admin account ID
     * @param plainToken        token fetched via getManagedBotToken
     * @param telegramBotId     the managed bot's Telegram user ID (from ManagedBotUpdated)
     * @param creatorTelegramId Telegram user ID of the admin who created the bot
     * @param personaTemplate   default persona (owner can change later)
     */
    @Transactional
    public RegisteredBot registerManaged(Long ownerId, String plainToken,
                                         Long telegramBotId, Long creatorTelegramId,
                                         PersonaTemplate personaTemplate) {
        TelegramClient tempClient = new OkHttpTelegramClient(plainToken);
        BotIdentity identity = verifier.validateToken(tempClient);
        if (identity == null) {
            throw new IllegalArgumentException(
                    "getManagedBotToken returned an invalid token for telegramBotId=" + telegramBotId);
        }

        String encToken = encryption.encrypt(plainToken);

        Optional<RegisteredBot> existing = botRepo.findByBotUsername(identity.username());
        if (existing.isPresent()) {
            // Token rotation — update token and re-register webhook. Preserve everything else.
            RegisteredBot bot = existing.get();
            bot.setBotTokenEnc(encToken);
            bot.setActive(true);
            if (bot.getWebhookSecret() == null) {
                bot.setWebhookSecret(generateWebhookSecret());
            }
            bot = botRepo.save(bot);

            registerWebhook(tempClient, bot.getWebhookSecret(), identity.username());
            clientCache.put(bot.getId(), tempClient);

            log.info("[BotRegistry] Managed token rotated @{} (id={}) ownerId={}",
                    identity.username(), bot.getId(), ownerId);
            return bot;
        }

        // Fresh managed bot creation — no webhook ownership check needed since
        // @zyrakuzbot is the manager and Telegram issued the token to us.
        String secret = generateWebhookSecret();
        RegisteredBot bot = RegisteredBot.builder()
                .ownerId(ownerId)
                .botTokenEnc(encToken)
                .botUsername(identity.username())
                .botName(identity.firstName())
                .webhookSecret(secret)
                .personaTemplate(personaTemplate != null ? personaTemplate : PersonaTemplate.BUSINESS_ASSISTANT)
                .managedBotSource(true)
                .telegramCreatorId(creatorTelegramId)
                .active(true)
                .build();
        bot = botRepo.save(bot);

        registerWebhook(tempClient, secret, identity.username());
        clientCache.put(bot.getId(), tempClient);

        log.info("[BotRegistry] Managed bot registered @{} (id={}) persona={} ownerId={} creatorTelegramId={}",
                identity.username(), bot.getId(), bot.getPersonaTemplate(), ownerId, creatorTelegramId);
        notifyRegistered(ownerId, bot);
        return bot;
    }

    @Transactional
    public void deactivate(Long botId, Long ownerId) {
        RegisteredBot bot = requireOwnedBot(botId, ownerId);

        try {
            clientCache.get(botId).execute(
                    DeleteWebhook.builder().dropPendingUpdates(false).build());
        } catch (Exception e) {
            log.warn("[BotRegistry] Failed to remove webhook for bot {}: {}", botId, e.getMessage());
        }

        clientCache.invalidate(botId);
        bot.setActive(false);
        botRepo.save(bot);
        log.info("[BotRegistry] Deactivated bot id={} @{}", botId, bot.getBotUsername());
    }


    /**
     * Assigns a group to this bot. Called from the dashboard or auto-triggered
     * when the bot is added to a Telegram group (my_chat_member event).
     * Runs health check immediately after assignment.
     */
    @Transactional
    public RegisteredBot reverify(Long botId, Long ownerId) {
        RegisteredBot bot = requireOwnedBot(botId, ownerId);
        if (!bot.isAssigned()) {
            throw new IllegalStateException("Bot is not assigned to any group.");
        }
        return runVerification(bot);
    }


    /**
     * Builds a BotContext for a registered bot.
     * Called by DecisionEngine when firing proactively (no active incoming update).
     * Uses the bot's stored groupId as the locked group.
     */
    @Transactional(readOnly = true)
    public BotContext buildContextForBot(Long registeredBotId, Long groupId) {
        return botRepo.findById(registeredBotId)
                .filter(RegisteredBot::isActive)
                .map(bot -> toBotContext(bot, groupId))
                .orElse(null);
    }

    /**
     * Auto-assigns a group when the bot receives a my_chat_member event.
     * If the bot is already assigned to a different group, it auto-leaves.
     * Returns the bot after processing.
     */
    @Transactional
    public RegisteredBot handleBotAddedToGroup(Long botId, Long groupId, String groupTitle) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));

        TelegramClient botClient = clientCache.get(botId);

        // Verify the group belongs to the same owner as the bot.
        // Resolve group creator via getChatAdministrators using the bot's own client.
        // If the creator Telegram ID doesn't match bot.ownerId, this is a stranger's group — leave.
        Long groupCreatorId = resolveGroupCreator(botClient, groupId);
        if (groupCreatorId != null && !groupCreatorId.equals(bot.getOwnerId())) {
            log.warn("[BotRegistry] Bot={} added to group={} owned by creatorId={} but bot.ownerId={}. Leaving.",
                    botId, groupId, groupCreatorId, bot.getOwnerId());
            leaveGroup(botClient, groupId, bot.getBotUsername());
            sendDm(bot.getOwnerId(),
                    "\u26a0\ufe0f Bot removed from unauthorized group\n\n"
                            + "@" + bot.getBotUsername() + " was added to " + groupTitle + " "
                            + "but that group does not belong to your account.\n"
                            + "The bot has left automatically. Add it only to your own groups.");
            return bot;
        }

        // Bot already assigned to a different group — leave the new group.
        if (bot.isAssigned() && !bot.getGroupId().equals(groupId)) {
            log.warn("[BotRegistry] Bot={} already assigned to group={}. Leaving new group={}.",
                    botId, bot.getGroupId(), groupId);
            leaveGroup(botClient, groupId, bot.getBotUsername());
            sendDm(bot.getOwnerId(),
                    "\u26a0\ufe0f Bot already assigned to another group\n\n"
                            + "@" + bot.getBotUsername() + " is already active in "
                            + (bot.getGroupTitle() != null ? bot.getGroupTitle() : String.valueOf(bot.getGroupId()))
                            + ".\nThe bot has left " + groupTitle + " automatically.\n"
                            + "Remove it from the current group first if you want to switch.");
            return bot;
        }

        bot.assignGroup(groupId, groupTitle);
        bot = botRepo.save(bot);
        bot = runVerification(bot);

        log.info("[BotRegistry] Auto-assigned group={} '{}' to bot={} status={}",
                groupId, groupTitle, botId, bot.getOnboardingStatus());

        RegisteredBot finalBot = bot;
        sendDm(bot.getOwnerId(), buildAssignmentDm(finalBot));

        return bot;
    }

    @Transactional
    public RegisteredBot handleBotRemovedFromGroup(Long botId) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));

        String removedFrom = bot.getGroupTitle() != null ? bot.getGroupTitle()
                : String.valueOf(bot.getGroupId());

        bot.unassignGroup();
        bot = botRepo.save(bot);

        log.info("[BotRegistry] Auto-unassigned group from bot={}", botId);

        sendDm(bot.getOwnerId(),
                "⚠️ Bot removed from group\n\n"
                        + "@" + bot.getBotUsername() + " was removed from " + removedFrom + ".\n"
                        + "Add it to a new group whenever you're ready — it will activate automatically.");

        return bot;
    }

    @Transactional
    public void touchGroupActive(Long registeredBotId) {
        botRepo.findById(registeredBotId).ifPresent(bot -> {
            bot.touchGroupActive();
            botRepo.save(bot);
        });
    }


    @Transactional(readOnly = true)
    public List<RegisteredBot> listBotsForOwner(Long ownerId) {
        return botRepo.findByOwnerIdAndActiveTrue(ownerId);
    }

    @Transactional(readOnly = true)
    public List<RegisteredBot> listBotsForOwnerAll(Long ownerId) {
        return botRepo.findByOwnerId(ownerId);
    }

    @Transactional(readOnly = true)
    public List<RegisteredBot> listAllBots() {
        return botRepo.findAllByActiveTrue();
    }

    @Transactional(readOnly = true)
    public List<RegisteredBot> listAllBotsAll() {
        return botRepo.findAll();
    }

    @Transactional
    public RegisteredBot reactivate(Long botId, Long ownerId) {
        RegisteredBot bot = botRepo.findByIdAndOwnerIdAny(botId, ownerId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (bot.isActive()) throw new IllegalStateException("Bot is already active.");

        bot.setActive(true);
        bot.setWebhookSecret(generateWebhookSecret());
        bot = botRepo.save(bot);

        TelegramClient client = loadClient(bot.getId());
        clientCache.put(bot.getId(), client);
        registerWebhook(client, bot.getWebhookSecret(), bot.getBotUsername());

        if (bot.isAssigned()) bot = runVerification(bot);

        log.info("[BotRegistry] Reactivated bot id={} @{}", botId, bot.getBotUsername());
        notifyRegistered(bot.getOwnerId(), bot);
        return bot;
    }

    @Transactional
    public void deletePermanently(Long botId, Long ownerId) {
        RegisteredBot bot = botRepo.findByIdAndOwnerIdAny(botId, ownerId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));

        if (bot.isActive()) {
            try {
                clientCache.get(botId).execute(
                        DeleteWebhook.builder().dropPendingUpdates(false).build());
            } catch (Exception e) {
                log.warn("[BotRegistry] Failed to remove webhook before permanent delete bot={}: {}",
                        botId, e.getMessage());
            }
            clientCache.invalidate(botId);
        }

        botRepo.delete(bot);
        log.info("[BotRegistry] Permanently deleted bot id={} @{}", botId, bot.getBotUsername());
    }


    private TelegramClient loadClient(Long botId) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("RegisteredBot not found: " + botId));
        String plainToken = encryption.decrypt(bot.getBotTokenEnc());
        log.debug("[BotRegistry] Created TelegramClient for bot id={} @{}", botId, bot.getBotUsername());
        return new OkHttpTelegramClient(plainToken);
    }

    private void notifyRegistered(Long ownerId, RegisteredBot bot) {
        if (ownerId == null) return;
        StringBuilder msg = new StringBuilder("✅ Bot registered successfully\n\n")
                .append("Bot: @").append(bot.getBotUsername()).append("\n")
                .append("Name: ").append(bot.getBotName()).append("\n")
                .append("Persona: ").append(bot.getPersonaTemplate().name()).append("\n");

        if (bot.isAssigned()) {
            msg.append("Group: ").append(bot.getGroupTitle() != null
                            ? bot.getGroupTitle() : String.valueOf(bot.getGroupId())).append("\n")
                    .append("Status: ").append(bot.getOnboardingStatus()).append("\n");
        } else {
            msg.append("\nNow add @").append(bot.getBotUsername())
                    .append(" to your group as an administrator and it will activate automatically.");
        }

        sendDm(ownerId, msg.toString());
    }

    private void sendDm(Long ownerId, String text) {
        if (ownerId == null) return;
        Thread.ofVirtual().start(() -> {
            try {
                mainTelegramClient.execute(SendMessage.builder()
                        .chatId(ownerId)
                        .text(text)
                        .build());
            } catch (Exception e) {
                log.warn("[BotRegistry] Failed to send DM to ownerId={}: {}", ownerId, e.getMessage());
            }
        });
    }

    private String buildAssignmentDm(RegisteredBot bot) {
        String group = bot.getGroupTitle() != null ? bot.getGroupTitle()
                : String.valueOf(bot.getGroupId());

        return switch (bot.getOnboardingStatus()) {
            case "healthy" ->
                    "✅ Bot activated\n\n"
                            + "@" + bot.getBotUsername() + " is now live in " + group + ".\n"
                            + "It is receiving all messages and ready to respond.";
            case "warning" ->
                    "⚠️ Bot added but needs attention\n\n"
                            + "@" + bot.getBotUsername() + " was added to " + group + " "
                            + "but is not an administrator.\n\n"
                            + "It may miss messages with privacy mode enabled. "
                            + "Make it an admin to ensure it works correctly.\n\n"
                            + bot.getOnboardingNotes();
            case "blocked" ->
                    "❌ Bot could not be verified\n\n"
                            + "@" + bot.getBotUsername() + " was added to " + group + " "
                            + "but verification failed.\n\n"
                            + bot.getOnboardingNotes();
            default ->
                    "🔄 Bot added to group\n\n"
                            + "@" + bot.getBotUsername() + " was added to " + group + ". "
                            + "Verification is in progress.";
        };
    }

    private RegisteredBot runVerification(RegisteredBot bot) {
        try {
            TelegramClient client = clientCache.get(bot.getId());
            BotIdentity identity = verifier.validateToken(client);
            if (identity == null) {
                bot.setOnboardingStatus("blocked");
                bot.setOnboardingNotes("Bot token appears invalid. Re-register the bot.");
            } else {
                OnboardingResult result = verifier.verify(client, bot.getGroupId(), identity.userId());
                bot.setOnboardingStatus(result.status());
                bot.setOnboardingNotes(result.buildNotes());
                if (result.groupTitle() != null && bot.getGroupTitle() == null) {
                    bot.setGroupTitle(result.groupTitle());
                }
            }
        } catch (Exception e) {
            log.warn("[BotRegistry] Verification error bot={} group={}: {}",
                    bot.getId(), bot.getGroupId(), e.getMessage());
            bot.setOnboardingStatus("blocked");
            bot.setOnboardingNotes("Verification failed: " + e.getMessage());
        }
        bot.setLastVerifiedAt(OffsetDateTime.now());
        return botRepo.save(bot);
    }

    private BotContext toBotContext(RegisteredBot bot, Long groupId) {
        GroupToolSettings toolSettings = loadToolSettings(groupId);
        return new BotContext(
                bot.getId(),
                bot.getBotUsername(),
                bot.getBotName(),
                groupId,
                bot.getPersonaTemplate(),
                bot.getCommunicationStyle(),
                bot.getPersonality(),
                bot.isChitChatMode(),
                bot.getResponseRate(),
                getClient(bot.getId()),
                toolSettings
        );
    }

    private GroupToolSettings loadToolSettings(Long groupId) {
        if (groupId == null) return GroupToolSettings.defaults();
        try {
            return groupConfigRepository.findByGroupGroupId(groupId)
                    .map(GroupToolSettings::fromConfig)
                    .orElse(GroupToolSettings.defaults());
        } catch (Exception e) {
            log.warn("[BotRegistry] Failed to load tool settings for group={}: {}", groupId, e.getMessage());
            return GroupToolSettings.defaults();
        }
    }

    private void registerWebhook(TelegramClient client, String secret, String username) {
        String webhookUrl = baseUrl + "/webhook/" + secret;
        try {
            client.execute(SetWebhook.builder()
                    .url(webhookUrl)
                    .maxConnections(40)
                    .allowedUpdates(List.of(
                            "message",
                            "callback_query",
                            "my_chat_member",
                            "chat_member"
                    ))
                    .build());
            log.info("[BotRegistry] Webhook set for @{}: {}", username, webhookUrl);
        } catch (Exception e) {
            throw new RuntimeException(
                    "Failed to register webhook for @" + username + ": " + e.getMessage(), e);
        }
    }

    private void validateWebhookOwnership(TelegramClient client, String username) {
        try {
            WebhookInfo info = client.execute(new GetWebhookInfo());
            String existingUrl = info.getUrl();
            if (existingUrl != null && !existingUrl.isBlank()
                    && !existingUrl.startsWith(baseUrl)) {
                throw new IllegalStateException(
                        "@" + username + " already has a webhook pointed to a different server: "
                                + existingUrl + ". Remove it first.");
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[BotRegistry] Could not check existing webhook for @{}: {}", username, e.getMessage());
        }
    }

    private RegisteredBot requireOwnedBot(Long botId, Long ownerId) {
        return botRepo.findByIdAndOwnerIdAndActiveTrue(botId, ownerId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Bot not found or you do not own it: " + botId));
    }

    private String generateWebhookSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private Long resolveGroupCreator(TelegramClient client, Long groupId) {
        try {
            List<ChatMember> admins = client.execute(
                    GetChatAdministrators.builder()
                            .chatId(String.valueOf(groupId))
                            .build());
            return admins.stream()
                    .filter(m -> "creator".equals(m.getStatus()))
                    .map(m -> m.getUser().getId())
                    .findFirst()
                    .orElse(null);
        } catch (Exception e) {
            log.warn("[BotRegistry] Could not resolve group creator for groupId={}: {}", groupId, e.getMessage());
            return null;
        }
    }

    private void leaveGroup(TelegramClient client, Long groupId, String botUsername) {
        try {
            client.execute(LeaveChat.builder().chatId(String.valueOf(groupId)).build());
            log.info("[BotRegistry] Bot @{} left group={}", botUsername, groupId);
        } catch (Exception e) {
            log.warn("[BotRegistry] Failed to leave group={} for bot @{}: {}", groupId, botUsername, e.getMessage());
        }
    }
}