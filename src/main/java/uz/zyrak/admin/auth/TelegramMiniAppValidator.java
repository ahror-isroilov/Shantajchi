package uz.zyrak.admin.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Validates Telegram Mini App initData using HMAC-SHA256.
 *
 * The bot token used here MUST be the token of the bot that has
 * admin.zyrak.uz registered as its Mini App domain in BotFather.
 * This may differ from the main BOT_TOKEN. Configure via:
 *   BOT_MINIAPP_TOKEN (falls back to BOT_TOKEN if not set)
 *
 * Algorithm (per https://docs.telegram-mini-apps.com/platform/init-data):
 * 1. Parse initData as URL-encoded key=value pairs. URL-decode both keys and values.
 * 2. Remove "hash" (save it). Remove "signature" (discard — Bot API 8.0 field).
 * 3. Sort remaining pairs alphabetically by key.
 * 4. Join as "key=value" strings separated by "\n".
 * 5. secret_key = HMAC-SHA256(bot_token, "WebAppData")
 * 6. expected   = HMAC-SHA256(data_check_string, secret_key)
 * 7. Compare hex(expected) == hash  (constant-time).
 * 8. Check auth_date is not older than 10 minutes.
 */
@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final long   MAX_AGE_SECONDS = 600;
    private static final String HMAC_ALGO       = "HmacSHA256";

    private final byte[]       secretKey;
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.miniapp-token:${bot.telegram.token}}") String botToken,
            ObjectMapper objectMapper
    ) {
        this.objectMapper = objectMapper;
        this.secretKey = hmac(botToken.getBytes(StandardCharsets.UTF_8),
                "WebAppData".getBytes(StandardCharsets.UTF_8));
        log.info("[MiniApp] Initialised with token prefix={}",
                botToken.length() > 10 ? botToken.substring(0, 10) + "..." : "???");
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    /**
     * Validates initData, checks auth_date freshness, returns the extracted user.
     *
     * @throws IllegalArgumentException if the signature is invalid or data is expired
     */
    public MiniAppUser validateAndExtract(String initData) {
        Map<String, String> params = parse(initData);

        String hash = params.remove("hash");
        params.remove("signature"); // Bot API 8.0 — excluded from check string

        if (hash == null || hash.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing hash");
        }

        String dataCheckString = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                hash.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[MiniApp] Hash mismatch. Expected={} Received={}", expected, hash);
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }

        verifyAge(params.get("auth_date"));
        return extractUser(params.get("user"));
    }

    private Map<String, String> parse(String initData) {
        Map<String, String> params = new LinkedHashMap<>();
        for (String part : initData.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String key   = URLDecoder.decode(part.substring(0, eq),  StandardCharsets.UTF_8);
            String value = URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            params.put(key, value);
        }
        return params;
    }

    private void verifyAge(String authDateStr) {
        if (authDateStr == null) {
            throw new IllegalArgumentException(
                    "Telegram Mini App data is invalid: missing auth_date");
        }
        long age = Instant.now().getEpochSecond() - Long.parseLong(authDateStr);
        if (age > MAX_AGE_SECONDS) {
            log.warn("[MiniApp] Expired auth_date: age={}s", age);
            throw new IllegalArgumentException("Telegram Mini App data has expired");
        }
    }

    private MiniAppUser extractUser(String userJson) {
        if (userJson == null || userJson.isBlank()) {
            throw new IllegalArgumentException(
                    "Telegram Mini App data is invalid: missing user field");
        }
        try {
            JsonNode node = objectMapper.readTree(userJson);
            return new MiniAppUser(
                    node.get("id").asLong(),
                    node.path("first_name").asText(null),
                    node.path("last_name").asText(null),
                    node.path("username").asText(null)
            );
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Telegram Mini App data is invalid: cannot parse user");
        }
    }

    private static byte[] hmac(byte[] data, byte[] key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key, HMAC_ALGO));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException("HMAC-SHA256 unavailable", e);
        }
    }

    private static String hmacHex(byte[] data, byte[] key) {
        return HexFormat.of().formatHex(hmac(data, key));
    }
}