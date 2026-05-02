package uz.zyrak.telegram.managed;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ManagedBotUpdated(
        @JsonProperty("bot") ManagedBotInfo bot
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ManagedBotInfo(
            @JsonProperty("id")         Long id,
            @JsonProperty("username")   String username,
            @JsonProperty("first_name") String firstName
    ) {}
}