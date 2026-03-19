package uz.shantajchi.admin.bots;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.updates.DeleteWebhook;
import org.telegram.telegrambots.meta.api.methods.updates.GetWebhookInfo;
import org.telegram.telegrambots.meta.api.methods.updates.SetWebhook;
import org.telegram.telegrambots.meta.api.objects.WebhookInfo;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.admin.bots.OnboardingVerifierService.BotIdentity;
import uz.shantajchi.admin.bots.OnboardingVerifierService.OnboardingResult;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Central service for white-label bot lifecycle management.
 * <p>
 * Responsibilities:
 * - Register / deactivate bots
 * - Manage group assignments
 * - Maintain a Caffeine loading cache of TelegramClient instances
 * (lazy creation on first use, survives restarts transparently —
 * the DB is always the source of truth; a cold cache just means
 * the first request recreates the client automatically)
 * - Run onboarding verification and persist health status
 * - Register / deregister webhooks with Telegram
 */
@Slf4j
@Service
public class BotRegistryService {

    private final RegisteredBotRepository botRepo;
    private final BotGroupAssignmentRepository assignmentRepo;
    private final TokenEncryptionService encryption;
    private final OnboardingVerifierService verifier;

    @Value("${app.base-url}")
    private String baseUrl;

    /**
     * Lazy-loading cache: decrypted token → TelegramClient
     * Key is the encrypted token (as stored in DB) to avoid ever keeping the
     * plaintext token as a map key in memory longer than needed.
     */
    private LoadingCache<Long, TelegramClient> clientCache;

    public BotRegistryService(RegisteredBotRepository botRepo,
                              BotGroupAssignmentRepository assignmentRepo,
                              TokenEncryptionService encryption,
                              OnboardingVerifierService verifier) {
        this.botRepo = botRepo;
        this.assignmentRepo = assignmentRepo;
        this.encryption = encryption;
        this.verifier = verifier;
    }

    @PostConstruct
    void init() {
        this.clientCache = Caffeine.newBuilder()
                .maximumSize(500)
                .build(this::loadClient);
        log.info("[BotRegistry] Caffeine client cache initialised (max 500 bots)");
    }


    /**
     * Returns the TelegramClient for a given registered bot ID.
     * Created lazily on first call; rebuilt transparently after a restart.
     */
    public TelegramClient getClient(Long registeredBotId) {
        return clientCache.get(registeredBotId);
    }

    /**
     * Looks up which RegisteredBot owns a webhook secret, validates the
     * incoming group is an active assignment, and returns the context.
     * Returns empty if not found or group not allowed.
     */
    @Transactional(readOnly = true)
    public Optional<BotContext> resolveContext(String webhookSecret, Long groupId) {
        return botRepo.findByWebhookSecret(webhookSecret)
                .filter(RegisteredBot::isActive)
                .filter(bot -> assignmentRepo
                        .existsByRegisteredBotIdAndGroupIdAndActiveTrue(bot.getId(), groupId))
                .map(bot -> new BotContext(
                        bot.getId(),
                        bot.getBotUsername(),
                        bot.getBotName(),
                        groupId,
                        bot.getPersonality(),
                        getClient(bot.getId())
                ));
    }

    /**
     * Registers a new white-label bot.
     * <p>
     * Steps:
     * 1. Decrypt token, create a temporary TelegramClient
     * 2. Validate token via getMe
     * 3. Verify webhook URL is not already claimed by someone else
     * 4. Encrypt and persist the RegisteredBot
     * 5. Register webhook with Telegram
     * 6. Add client to cache
     */
    @Transactional
    public RegisteredBot register(Long ownerId, String plainToken, String customPersonality) {
        TelegramClient tempClient = new OkHttpTelegramClient(plainToken);
        BotIdentity identity = verifier.validateToken(tempClient);
        if (identity == null) {
            throw new IllegalArgumentException(
                    "Invalid bot token. Check the token from BotFather and try again.");
        }

        String encToken = encryption.encrypt(plainToken);
        if (botRepo.existsByBotTokenEnc(encToken)) {
            throw new IllegalStateException("This bot token is already registered.");
        }
        if (botRepo.existsByBotUsername(identity.username())) {
            throw new IllegalStateException(
                    "@" + identity.username() + " is already registered on this platform.");
        }

        validateWebhookOwnership(tempClient, identity.username());

        // 4. Persist
        String secret = generateWebhookSecret();
        RegisteredBot bot = RegisteredBot.builder()
                .ownerId(ownerId)
                .botTokenEnc(encToken)
                .botUsername(identity.username())
                .botName(identity.firstName())
                .webhookSecret(secret)
                .personality(customPersonality)
                .active(true)
                .build();
        bot = botRepo.save(bot);

        registerWebhook(tempClient, secret, identity.username());

        final Long botId = bot.getId();
        clientCache.put(botId, tempClient);

        log.info("[BotRegistry] Registered @{} (id={}) for ownerId={}",
                identity.username(), botId, ownerId);
        return bot;
    }

    /**
     * Deactivates a bot: removes webhook, evicts from cache, marks inactive.
     */
    @Transactional
    public void toggleStatus(Long botId, Long ownerId) {
        RegisteredBot bot = botRepo.findByIdAndOwnerId(botId, ownerId).orElseThrow(() -> new NoSuchElementException(
                "Bot not found: " + botId));

        try {
            TelegramClient client = clientCache.get(botId);
            client.execute(DeleteWebhook.builder().dropPendingUpdates(false).build());
        } catch (Exception e) {
            log.warn("[BotRegistry] Failed to remove webhook for bot {}: {}", botId, e.getMessage());
        }

        clientCache.invalidate(botId);
        bot.setActive(!bot.isActive());
        botRepo.save(bot);

        log.info("[BotRegistry] Deactivated bot id={} @{}", botId, bot.getBotUsername());
    }

    /**
     * Deletes a bot: removes webhook, evicts from cache
     */
    @Transactional
    public void delete(Long botId, Long ownerId) {
        RegisteredBot bot = botRepo.findById(botId).orElseThrow(() -> new NoSuchElementException(
                "Bot not found: " + botId));

        try {
            TelegramClient client = clientCache.get(botId);
            client.execute(DeleteWebhook.builder().dropPendingUpdates(false).build());
        } catch (Exception e) {
            log.warn("[BotRegistry] Failed to remove webhook for bot {}: {}", botId, e.getMessage());
        }

        clientCache.invalidate(botId);
        botRepo.delete(bot);

        log.info("[BotRegistry] Deleted bot id={} @{}", botId, bot.getBotUsername());
    }

    @Transactional
    public BotGroupAssignment addGroup(Long botId, Long ownerId, Long groupId) {
        RegisteredBot bot = requireOwnedBot(botId, ownerId);

        if (assignmentRepo.existsByRegisteredBotIdAndGroupIdAndActiveTrue(botId, groupId)) {
            throw new IllegalStateException("Group " + groupId + " is already assigned to this bot.");
        }

        BotGroupAssignment assignment = BotGroupAssignment.builder()
                .registeredBot(bot)
                .groupId(groupId)
                .onboardingStatus("pending")
                .active(true)
                .build();
        assignment = assignmentRepo.save(assignment);

        // Run verification immediately after adding
        assignment = runVerification(assignment, bot);
        log.info("[BotRegistry] Added group {} to bot {} (status={})",
                groupId, botId, assignment.getOnboardingStatus());
        return assignment;
    }

    @Transactional
    public void removeGroup(Long botId, Long ownerId, Long groupId) {
        requireOwnedBot(botId, ownerId);
        BotGroupAssignment assignment = assignmentRepo
                .findByRegisteredBotIdAndGroupId(botId, groupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Group " + groupId + " is not assigned to this bot."));
        assignment.setActive(false);
        assignmentRepo.save(assignment);
        log.info("[BotRegistry] Removed group {} from bot {}", groupId, botId);
    }

    // ── Onboarding verification ───────────────────────────────────────────────

    /**
     * Re-runs health check for a specific group assignment.
     * Called on demand from the dashboard "Re-check" button.
     */
    @Transactional
    public BotGroupAssignment reverifyGroup(Long botId, Long ownerId, Long groupId) {
        requireOwnedBot(botId, ownerId);
        BotGroupAssignment assignment = assignmentRepo
                .findByRegisteredBotIdAndGroupId(botId, groupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Assignment not found for bot " + botId + " group " + groupId));
        RegisteredBot bot = assignment.getRegisteredBot();
        return runVerification(assignment, bot);
    }

    // ── Context building ─────────────────────────────────────────────────────

    /**
     * Builds a BotContext for a registered bot + group pair.
     * Called by DecisionEngine when firing proactively (no active incoming update).
     * Returns null if the bot is not found or inactive.
     */
    @Transactional(readOnly = true)
    public BotContext buildContextForBot(Long registeredBotId, Long groupId) {
        return botRepo.findById(registeredBotId)
                .filter(RegisteredBot::isActive)
                .map(bot -> new BotContext(
                        bot.getId(),
                        bot.getBotUsername(),
                        bot.getBotName(),
                        groupId,
                        bot.getPersonality(),
                        getClient(bot.getId())
                ))
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public Page<RegisteredBot> listBotsForOwner(Long ownerId, Integer page, Integer size) {
        return botRepo.findByOwnerId(ownerId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public List<RegisteredBot> listAllBots() {
        return botRepo.findAll();
    }

    @Transactional(readOnly = true)
    public Page<RegisteredBot> listAllBots(Integer page, Integer size) {
        return botRepo.findAll(PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public List<BotGroupAssignment> listGroupsForBot(Long botId, Long ownerId) {
        requireOwnedBot(botId, ownerId);
        return assignmentRepo.findByRegisteredBotIdAndActiveTrue(botId);
    }

    @Transactional(readOnly = true)
    public List<BotGroupAssignment> listUnhealthyGroups(Long botId, Long ownerId) {
        requireOwnedBot(botId, ownerId);
        return assignmentRepo.findUnhealthyByBotId(botId);
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    /**
     * Caffeine loader: creates a TelegramClient from the encrypted token in DB.
     */
    private TelegramClient loadClient(Long botId) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("RegisteredBot not found: " + botId));
        String plainToken = encryption.decrypt(bot.getBotTokenEnc());
        log.debug("[BotRegistry] Created TelegramClient for bot id={} @{}", botId, bot.getBotUsername());
        return new OkHttpTelegramClient(plainToken);
    }

    private BotGroupAssignment runVerification(BotGroupAssignment assignment, RegisteredBot bot) {
        try {
            TelegramClient client = clientCache.get(bot.getId());
            BotIdentity identity = verifier.validateToken(client);
            if (identity == null) {
                assignment.setOnboardingStatus("blocked");
                assignment.setOnboardingNotes("Bot token appears invalid. Re-register the bot.");
            } else {
                OnboardingResult result = verifier.verify(client, assignment.getGroupId(), identity.userId());
                assignment.setOnboardingStatus(result.status());
                assignment.setOnboardingNotes(result.buildNotes());
                if (result.groupTitle() != null) {
                    assignment.setGroupTitle(result.groupTitle());
                }
            }
        } catch (Exception e) {
            log.warn("[BotRegistry] Verification error bot={} group={}: {}",
                    bot.getId(), assignment.getGroupId(), e.getMessage());
            assignment.setOnboardingStatus("blocked");
            assignment.setOnboardingNotes("Verification failed: " + e.getMessage());
        }
        assignment.setLastCheckedAt(OffsetDateTime.now());
        return assignmentRepo.save(assignment);
    }

    private void registerWebhook(TelegramClient client, String secret, String username) {
        String webhookUrl = baseUrl + "/webhook/" + secret;
        try {
            client.execute(SetWebhook.builder()
                    .url(webhookUrl)
                    .maxConnections(40)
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
                                + existingUrl + ". Remove it via BotFather or /deleteWebhook before registering here.");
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
}