package uz.zyrak.telegram.managed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.bots.BotRegistryService;
import uz.zyrak.admin.bots.PersonaTemplate;
import uz.zyrak.admin.bots.RegisteredBot;

/**
 * Orchestrates the creation of a managed bot after @zyrakuzbot receives
 * a managed_bot update from Telegram (Bot API 9.6).
 *
 * Handles two scenarios:
 *   CREATE — a brand new managed bot was just created by a user via the Telegram link
 *   ROTATE — an existing managed bot's token was replaced via replaceManagedBotToken
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManagedBotRegistrationService {

    private final ManagedBotApiClient apiClient;
    private final BotRegistryService botRegistry;
    private final AdminUserRepository adminUserRepo;
    private final PendingBotNotifier pendingBotNotifier;

    @Value("${bot.telegram.token}")
    private String managerBotToken;

    @Value("${app.base-url}")
    private String appBaseUrl;

    /**
     * Called from WebhookController when a managed_bot update arrives.
     *
     * If the bot already exists as a managed bot (token rotation scenario),
     * the existing registration is updated with the new token.
     * Otherwise, a fresh registration is performed.
     */
    public void handleManagedBotUpdate(ManagedBotUpdated update) {
        Long managedBotId = update.bot().id();
        Long creatorTelegramId = update.creator().userId();

        log.info("[ManagedBot] Handling update. botId={} botUsername=@{} creatorTelegramId={}",
                managedBotId, update.bot().username(), creatorTelegramId);

        String plainToken;
        try {
            plainToken = apiClient.getManagedBotToken(managerBotToken, managedBotId);
        } catch (ManagedBotApiException e) {
            log.error("[ManagedBot] Failed to fetch token for botId={}: {}", managedBotId, e.getMessage());
            return;
        }

        Long ownerId = resolveOwner(creatorTelegramId);
        if (ownerId == null) {
            log.error("[ManagedBot] No Zyrak admin account linked to telegramId={}. " +
                            "User must log in to admin panel via Telegram before creating a managed bot.",
                    creatorTelegramId);
            return;
        }

        RegisteredBot bot;
        try {
            // BotRegistryService.register handles both the new-bot and reactivation paths.
            // For managed bots we default to BUSINESS_ASSISTANT — the owner can change it later.
            bot = botRegistry.registerManaged(ownerId, plainToken, managedBotId,
                    creatorTelegramId, PersonaTemplate.BUSINESS_ASSISTANT);
        } catch (Exception e) {
            log.error("[ManagedBot] Registration failed for botId={}: {}", managedBotId, e.getMessage(), e);
            return;
        }

        pendingBotNotifier.markReady(creatorTelegramId, bot.getId());

        log.info("[ManagedBot] Successfully registered @{} (id={}) for owner={} ownedByTelegramId={}",
                bot.getBotUsername(), bot.getId(), ownerId, creatorTelegramId);
    }

    /**
     * Generates the Telegram deep link that opens the native bot-creation UI.
     *
     * Format: https://t.me/newbot/{manager_username}/{suggested_username}?name={suggested_name}
     * The user can edit all pre-filled values before confirming.
     *
     * @param managerUsername  @zyrakuzbot username (without @)
     * @param ownerTelegramId  used to make suggested username unique
     * @return the full deep link
     */
    public String buildCreationLink(String managerUsername, Long ownerTelegramId) {
        String suggestedUsername = "zyrakbot_" + ownerTelegramId;
        String suggestedName = "My+Zyrak+Bot";
        return "https://t.me/newbot/%s/%s?name=%s"
                .formatted(managerUsername, suggestedUsername, suggestedName);
    }

    private Long resolveOwner(Long telegramId) {
        return adminUserRepo.findByTelegramId(telegramId)
                .map(u -> u.getId())
                .orElse(null);
    }
}