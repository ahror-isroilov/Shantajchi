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
import java.util.TreeMap;

/**
 * Validates Telegram Mini App initData and extracts the user payload.
 *
 * Algorithm (per https://docs.telegram-mini-apps.com/platform/init-data):
 *
 * 1. Parse initData as URL-encoded key=value pairs. URL-decode both keys and values.
 * 2. Remove "hash" (save it). Remove "signature" if present (ignore it — Bot API 8.0 field).
 * 3. Sort remaining pairs alphabetically by key.
 * 4. Join as "key=value" strings separated by "\n" to produce data_check_string.
 * 5. secret_key = HMAC-SHA256(bot_token, "WebAppData")   ← note argument order
 * 6. expected   = HMAC-SHA256(data_check_string, secret_key)
 * 7. Compare hex(expected) == hash  (constant-time)
 * 8. Check auth_date is not older than 10 minutes.
 *
 * Key difference from TelegramAuthVerifier (widget login):
 *   Widget:   secret_key = SHA-256(bot_token)
 *   Mini App: secret_key = HMAC-SHA256(bot_token, "WebAppData")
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
        log.info("[MiniApp] Initialised with token prefix={}",
                botToken.length() > 10 ? botToken.substring(0, 10) + "..." : "???");
        // secret_key = HMAC-SHA256(bot_token_bytes, "WebAppData")
        this.secretKey = hmac(botToken.getBytes(StandardCharsets.UTF_8),
                "WebAppData".getBytes(StandardCharsets.UTF_8));
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    /**
     * Validates initData signature, checks auth_date freshness, returns the extracted user.
     *
     * @throws IllegalArgumentException if the signature is invalid or data is expired
     */
    public MiniAppUser validateAndExtract(String initData) {
        log.warn("[MiniApp] Raw initData received: {}", initData);
        // Step 1: URL-decode all key=value pairs
        Map<String, String> params = parse(initData);

        // Step 2: extract hash and remove both hash and signature
        String hash = params.remove("hash");
        params.remove("signature"); // Bot API 8.0 field — excluded from check string

        if (hash == null || hash.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing hash");
        }

        // Step 3+4: sort alphabetically and join with \n
        String dataCheckString = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        log.warn("[MiniApp] data_check_string: {}", dataCheckString);

        // Step 6: verify HMAC
        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                hash.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[MiniApp] Hash mismatch. Expected={} Received={}", expected, hash);
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }

        // Step 8: check auth_date
        String authDateStr = params.get("auth_date");
        if (authDateStr == null) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing auth_date");
        }
        long age = Instant.now().getEpochSecond() - Long.parseLong(authDateStr);
        if (age > MAX_AGE_SECONDS) {
            log.warn("[MiniApp] Expired auth_date: age={}s", age);
            throw new IllegalArgumentException("Telegram Mini App data has expired");
        }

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

    private MiniAppUser extractUser(String userJson) {
        if (userJson == null || userJson.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing user field");
        }
        try {
            JsonNode node = objectMapper.readTree(userJson);
            Long   id        = node.get("id").asLong();
            String firstName = node.path("first_name").asText(null);
            String lastName  = node.path("last_name").asText(null);
            String username  = node.path("username").asText(null);
            return new MiniAppUser(id, firstName, lastName, username);
        } catch (Exception e) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: cannot parse user");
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