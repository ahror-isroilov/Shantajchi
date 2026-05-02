package uz.zyrak.telegram.managed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.AdminUser;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.bots.BotRegistryService;
import uz.zyrak.admin.bots.PersonaTemplate;
import uz.zyrak.admin.bots.RegisteredBot;

/**
 * Orchestrates async registration of a managed bot after @zyrakuzbot receives
 * a managed_bot_created message update from Telegram (Bot API 9.6).
 *
 * The registration pipeline is fully async — the webhook returns 200 to Telegram
 * immediately and this service runs on a virtual thread with retry+backoff
 * for the getManagedBotToken call (Telegram sometimes propagates the new bot
 * with a short delay after the creation UI confirms).
 *
 * Real update structure:
 *   message.from.id              → creatorTelegramId (passed from WebhookController)
 *   message.managed_bot_created  → ManagedBotUpdated (bot.id, bot.username, bot.first_name)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManagedBotRegistrationService {

    private static final int    MAX_ATTEMPTS      = 5;
    private static final long   INITIAL_BACKOFF_MS = 1_500L;
    private static final double BACKOFF_MULTIPLIER = 2.0;

    private final ManagedBotApiClient apiClient;
    private final BotRegistryService botRegistry;
    private final AdminUserRepository adminUserRepo;
    private final PendingBotNotifier pendingBotNotifier;

    @Value("${bot.telegram.token}")
    private String managerBotToken;

    /**
     * Schedules async registration on a virtual thread and returns immediately.
     * Called from WebhookController — must not block the HTTP response thread.
     */
    public void scheduleRegistration(ManagedBotUpdated update, Long creatorTelegramId) {
        Thread.ofVirtual()
                .name("managed-bot-reg-" + update.bot().id())
                .start(() -> runWithRetry(update, creatorTelegramId));
    }

    private void runWithRetry(ManagedBotUpdated update, Long creatorTelegramId) {
        Long managedBotId = update.bot().id();
        log.info("[ManagedBot] Starting async registration. botId={} botUsername=@{} creatorTelegramId={}",
                managedBotId, update.bot().username(), creatorTelegramId);

        // Step 1: Fetch token with retry+backoff.
        // Telegram may take a moment to propagate the new bot after the creation UI confirms.
        String plainToken = fetchTokenWithRetry(managedBotId);
        if (plainToken == null) {
            log.error("[ManagedBot] Giving up on botId={} after {} attempts — token fetch failed.",
                    managedBotId, MAX_ATTEMPTS);
            return;
        }

        // Step 2: Resolve Zyrak admin account from Telegram user ID.
        Long ownerId = resolveOwner(creatorTelegramId);
        if (ownerId == null) {
            log.error("[ManagedBot] No Zyrak admin account linked to telegramId={}. " +
                            "User must log in to the admin panel via Telegram before creating a managed bot.",
                    creatorTelegramId);
            return;
        }

        // Step 3: Register in DB, encrypt token, register webhook.
        RegisteredBot bot;
        try {
            bot = botRegistry.registerManaged(ownerId, plainToken, managedBotId,
                    creatorTelegramId, PersonaTemplate.BUSINESS_ASSISTANT);
        } catch (Exception e) {
            log.error("[ManagedBot] Registration failed for botId={}: {}", managedBotId, e.getMessage(), e);
            return;
        }

        // Step 4: Notify the admin frontend polling loop.
        pendingBotNotifier.markReady(creatorTelegramId, bot.getId());

        log.info("[ManagedBot] Registered @{} (id={}) for ownerId={} creatorTelegramId={}",
                bot.getBotUsername(), bot.getId(), ownerId, creatorTelegramId);
    }

    private String fetchTokenWithRetry(Long managedBotId) {
        long backoffMs = INITIAL_BACKOFF_MS;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                String token = apiClient.getManagedBotToken(managerBotToken, managedBotId);
                if (attempt > 1) {
                    log.info("[ManagedBot] getManagedBotToken succeeded on attempt {} for botId={}",
                            attempt, managedBotId);
                }
                return token;
            } catch (ManagedBotApiException e) {
                if (attempt == MAX_ATTEMPTS) {
                    log.error("[ManagedBot] getManagedBotToken failed on final attempt {} for botId={}: {}",
                            attempt, managedBotId, e.getMessage());
                    return null;
                }
                log.warn("[ManagedBot] getManagedBotToken attempt {}/{} failed for botId={}: {}. Retrying in {}ms.",
                        attempt, MAX_ATTEMPTS, managedBotId, e.getMessage(), backoffMs);
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.warn("[ManagedBot] Registration thread interrupted for botId={}", managedBotId);
                    return null;
                }
                backoffMs = (long) (backoffMs * BACKOFF_MULTIPLIER);
            }
        }
        return null;
    }

    /**
     * Generates the Telegram deep link that opens the native bot-creation UI.
     * The user can edit the pre-filled name and username before confirming.
     *
     * @param managerUsername  @zyrakuzbot username without @
     * @param ownerTelegramId  used to make the suggested username unique
     */
    public String buildCreationLink(String managerUsername, Long ownerTelegramId) {
        String suggestedUsername = "zyrakbot_" + ownerTelegramId + "sbot";
        String suggestedName = "My+Zyrak+Bot";
        return "https://t.me/newbot/%s/%s?name=%s"
                .formatted(managerUsername, suggestedUsername, suggestedName);
    }

    private Long resolveOwner(Long telegramId) {
        return adminUserRepo.findByTelegramId(telegramId)
                .map(AdminUser::getId)
                .orElse(null);
    }
}