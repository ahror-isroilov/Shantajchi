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
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Validates Telegram Mini App initData and extracts the user payload.
 *
 * Key difference from TelegramAuthVerifier (widget):
 *   Widget:   secretKey = SHA-256(botToken)
 *   Mini App: secretKey = HMAC-SHA256("WebAppData", botToken)
 *
 * Per Telegram docs: https://core.telegram.org/bots/webapps#validating-data-received-via-the-mini-app
 */
@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final long   MAX_AGE_SECONDS = 600;
    private static final String HMAC_ALGO       = "HmacSHA256";
    private static final String WEB_APP_DATA    = "WebAppData";

    private final byte[]       secretKey;
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.token}") String botToken,
            ObjectMapper objectMapper
    ) {
        this.objectMapper = objectMapper;
        this.secretKey    = hmac(WEB_APP_DATA.getBytes(StandardCharsets.UTF_8),
                botToken.getBytes(StandardCharsets.UTF_8));
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    /**
     * Validates initData, checks auth_date freshness, and returns the extracted user.
     *
     * @throws IllegalArgumentException if the signature is invalid or data is expired
     */
    public MiniAppUser validateAndExtract(String initData) {
        Map<String, String> params = parseParams(initData);

        String hash = params.remove("hash");
        if (hash == null || hash.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing hash");
        }

        verifyAge(params);
        verifyHash(params, hash);

        return extractUser(params.get("user"));
    }

    // Parse URL-encoded key=value pairs

    private Map<String, String> parseParams(String initData) {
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

    // Verify auth_date not older than MAX_AGE_SECONDS

    private void verifyAge(Map<String, String> params) {
        String authDateStr = params.get("auth_date");
        if (authDateStr == null) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing auth_date");
        }
        long authDate = Long.parseLong(authDateStr);
        long age = Instant.now().getEpochSecond() - authDate;
        if (age > MAX_AGE_SECONDS) {
            log.warn("[MiniApp] Expired auth_date: age={}s", age);
            throw new IllegalArgumentException("Telegram Mini App data has expired");
        }
    }

    // Build data_check_string (sorted keys, join with \n), HMAC, compare

    private void verifyHash(Map<String, String> params, String receivedHash) {
        String dataCheckString = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[MiniApp] Hash mismatch");
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }
    }

    // Parse user JSON from the "user" field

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

    // Crypto helpers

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