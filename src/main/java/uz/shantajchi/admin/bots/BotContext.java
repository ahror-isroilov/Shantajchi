package uz.shantajchi.admin.bots;


import org.telegram.telegrambots.meta.generics.TelegramClient;

/**
 * Identifies which white-label bot is handling a given request.
 * Resolved by BotRegistryService from the webhook secret + group ID.
 * Passed through WebhookController → TelegramUpdateListener so the correct
 * TelegramClient is used for all outgoing replies.
 *
 * @param registeredBotId    DB id of the RegisteredBot
 * @param botUsername        e.g. "AlomirCafeBot" (without @)
 * @param botName            e.g. "Alomir Cafe Assistant"
 * @param lockedGroupId      The Telegram group ID this request came from
 * @param personalityOverride Custom system prompt for this bot (nullable)
 * @param client             The live TelegramClient instance for this bot
 */
public record BotContext(
        Long           registeredBotId,
        String         botUsername,
        String         botName,
        Long           lockedGroupId,
        String         personalityOverride,
        TelegramClient client
) {
    /** True for white-label bots, false for the main Shantajor bot. */
    public boolean isWhiteLabel() {
        return registeredBotId != null;
    }

    /** Effective bot name — used in context assembly layer 0. */
    public String effectiveName() {
        return botName != null ? botName : botUsername;
    }
}
