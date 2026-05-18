package uz.zyrak.admin.bots;


import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.bot.tools.GroupToolSettings;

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
 * @param toolSettings       Which tools are enabled for this group (nullable — defaults apply)
 */
public record BotContext(
        Long            registeredBotId,
        String          botUsername,
        String          botName,
        Long            lockedGroupId,
        PersonaTemplate personaTemplate,
        CommunicationStyle communicationStyle,
        String          personalityOverride,
        boolean         chitChatMode,
        int           responseRate,
        TelegramClient  client,
        GroupToolSettings toolSettings
) {
    public boolean isWhiteLabel() {
        return registeredBotId != null;
    }

    /**
     * True for any white-label bot regardless of chit-chat mode.
     * Used to decide whether to inject business knowledge base into context.
     * Chit-chat bots still have a knowledge base — they just behave socially.
     */
    public boolean isWhiteLabelBot() {
        return registeredBotId != null && personaTemplate != null
                && personaTemplate != PersonaTemplate.ZYRAK;
    }

    /**
     * Returns true when the bot should use the strict business flow:
     * classifier-based intent detection, reply only on relevant messages.
     *
     * Returns false (Zyrak-like flow) when:
     * - This is the main Zyrak bot (no registeredBotId)
     * - This is a white-label bot in chit-chat mode
     */
    public boolean isBusinessPersona() {
        return personaTemplate != null
                && personaTemplate != PersonaTemplate.ZYRAK
                && !chitChatMode;
    }

    public String effectiveName() {
        return botName != null ? botName : botUsername;
    }
}