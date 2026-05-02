package uz.zyrak.telegram.managed;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ManagedBotUpdated(
        @JsonProperty("bot") ManagedBotInfo bot
) {
    public record ManagedBotInfo(
            @JsonProperty("id")         Long id,
            @JsonProperty("username")   String username,
            @JsonProperty("first_name") String firstName
    ) {}
}