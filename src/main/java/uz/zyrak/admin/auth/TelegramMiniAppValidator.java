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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Validates Telegram Mini App initData and extracts the user payload.
 *
 * Key difference from TelegramAuthVerifier (widget):
 *   Widget:   secretKey = SHA-256(botToken)
 *   Mini App: secretKey = HMAC-SHA256("WebAppData", botToken)
 *
 * IMPORTANT — data check string construction:
 *   The raw key=value pairs (with values still URL-encoded) are sorted
 *   alphabetically and joined with "\n". Only the hash field is excluded.
 *   Values are NOT URL-decoded before building the check string.
 *   The "user" field value in initData is URL-encoded JSON — it must stay
 *   encoded in the check string, exactly as received from Telegram.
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
        // Split raw pairs — values stay URL-encoded at this stage
        List<String[]> rawPairs = splitRaw(initData);

        // Extract hash from raw pairs (it is a plain hex string, no encoding)
        String hash = null;
        List<String[]> dataFields = new ArrayList<>();
        for (String[] pair : rawPairs) {
            if ("hash".equals(pair[0])) {
                hash = pair[1];
            } else if (!"signature".equals(pair[0])) {
                // "signature" is excluded from the check string (Bot API 8.0+)
                dataFields.add(pair);
            }
        }

        if (hash == null || hash.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing hash");
        }

        // Build data check string from raw (still URL-encoded) key=value pairs, sorted by key
        dataFields.sort((a, b) -> a[0].compareTo(b[0]));
        String dataCheckString = dataFields.stream()
                .map(p -> p[0] + "=" + p[1])
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        verifyHash(dataCheckString, hash);

        // Extract auth_date and user directly
        String authDateRaw = findField(dataFields, "auth_date");
        String userRaw     = findField(dataFields, "user");

        verifyAge(authDateRaw);
        return extractUser(userRaw);
    }

    // Split initData into pairs and URL-decode the values
    private List<String[]> splitRaw(String initData) {
        List<String[]> pairs = new ArrayList<>();
        for (String part : initData.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String key      = part.substring(0, eq);
            String rawValue = part.substring(eq + 1);
            // Decode value before adding it to the list
            String decodedValue = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            pairs.add(new String[]{key, decodedValue});
        }
        return pairs;
    }

    // Find a field value in raw pairs and URL-decode it

    private String findField(List<String[]> pairs, String key) {
        for (String[] pair : pairs) {
            if (key.equals(pair[0])) {
                return pair[1];
            }
        }
        return null;
    }

    // Verify HMAC

    private void verifyHash(String dataCheckString, String receivedHash) {
        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[MiniApp] Hash mismatch");
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }
    }

    // Verify auth_date not older than MAX_AGE_SECONDS

    private void verifyAge(String authDateStr) {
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

    // Parse user JSON from the URL-decoded "user" field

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