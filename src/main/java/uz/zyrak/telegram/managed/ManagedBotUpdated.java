package uz.zyrak.telegram.managed;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Represents the ManagedBotUpdated object delivered in Update.managed_bot (Bot API 9.6).
 * Arrives when @zyrakuzbot creates or rotates a token for a managed bot.
 *
 * Telegram docs: https://core.telegram.org/bots/api#managedbotupdated
 */
public record ManagedBotUpdated(
        @JsonProperty("bot")      ManagedBotInfo bot,
        @JsonProperty("creator")  ManagedBotCreator creator
) {
    public record ManagedBotInfo(
            @JsonProperty("id")         Long id,
            @JsonProperty("username")   String username,
            @JsonProperty("first_name") String firstName
    ) {}

    public record ManagedBotCreator(
            @JsonProperty("user_id")  Long userId,
            @JsonProperty("username") String username
    ) {}
}