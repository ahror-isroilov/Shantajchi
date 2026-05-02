package uz.zyrak.telegram.managed;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Thin HTTP client for the two Bot API 9.6 managed-bot methods that
 * org.telegram:telegrambots-client does not yet support.
 *
 * Uses Spring's RestClient (available since Spring Boot 3.2, zero extra dependencies).
 * Both methods call the Telegram Bot API on behalf of @zyrakuzbot (the manager bot)
 * using its token, not the managed bot's token.
 *
 * Docs:
 *   https://core.telegram.org/bots/api#getmanagedbottoken
 *   https://core.telegram.org/bots/api#replacemanagedbottoken
 */
@Slf4j
@Component
public class ManagedBotApiClient {

    private static final String TELEGRAM_API = "https://api.telegram.org";

    private final RestClient restClient;

    public ManagedBotApiClient(RestClient.Builder builder) {
        this.restClient = builder
                .baseUrl(TELEGRAM_API)
                .build();
    }

    /**
     * Fetches the Telegram bot token for a managed bot.
     * Must be called with the manager bot's token (@zyrakuzbot).
     *
     * @param managerToken the manager bot's token (BOT_TOKEN env var)
     * @param managedBotId the new bot's Telegram user ID (from ManagedBotUpdated.bot.id)
     * @return the managed bot's plain token
     * @throws ManagedBotApiException if Telegram returns ok=false or the call fails
     */
    public String getManagedBotToken(String managerToken, Long managedBotId) {
        log.info("[ManagedBotApi] getManagedBotToken userId={}", managedBotId);
        TelegramTokenResponse response = restClient.post()
                .uri("/bot{token}/getManagedBotToken", managerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("user_id", managedBotId))
                .retrieve()
                .body(TelegramTokenResponse.class);

        return unwrapToken(response, "getManagedBotToken", managedBotId);
    }

    /**
     * Rotates the token for an existing managed bot and returns the new token.
     * Call this when handling a ManagedBotUpdated update for an already-registered bot.
     *
     * @param managerToken the manager bot's token
     * @param managedBotId the managed bot's Telegram user ID
     * @return the new plain token
     * @throws ManagedBotApiException if Telegram returns ok=false or the call fails
     */
    public String replaceManagedBotToken(String managerToken, Long managedBotId) {
        log.info("[ManagedBotApi] replaceManagedBotToken userId={}", managedBotId);
        TelegramTokenResponse response = restClient.post()
                .uri("/bot{token}/replaceManagedBotToken", managerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("user_id", managedBotId))
                .retrieve()
                .body(TelegramTokenResponse.class);

        return unwrapToken(response, "replaceManagedBotToken", managedBotId);
    }

    private String unwrapToken(TelegramTokenResponse response, String method, Long botId) {
        if (response == null || !response.ok()) {
            String desc = response != null ? response.description() : "null response";
            log.error("[ManagedBotApi] {} failed for botId={}: {}", method, botId, desc);
            throw new ManagedBotApiException(method + " failed for botId=" + botId + ": " + desc);
        }
        if (response.result() == null || response.result().token() == null
                || response.result().token().isBlank()) {
            throw new ManagedBotApiException(method + " returned empty token for botId=" + botId);
        }
        log.info("[ManagedBotApi] {} succeeded for botId={}", method, botId);
        return response.result().token();
    }

    private record TelegramTokenResponse(
            @JsonProperty("ok")          boolean ok,
            @JsonProperty("result")      TokenResult result,
            @JsonProperty("description") String description
    ) {
        private record TokenResult(
                @JsonProperty("token") String token
        ) {}
    }
}