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
        // FIX: The secret key is the HMAC-SHA256 signature of the bot token
        // using the constant string "WebAppData" as the key.
        this.secretKey = hmac(
                botToken.getBytes(StandardCharsets.UTF_8),
                WEB_APP_DATA.getBytes(StandardCharsets.UTF_8)
        );
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    /**
     * Validates initData, checks auth_date freshness, and returns the extracted user.
     */
    public MiniAppUser validateAndExtract(String initData) {
        List<String[]> rawPairs = splitAndDecode(initData);

        String receivedHash = null;
        List<String[]> dataFields = new ArrayList<>();

        for (String[] pair : rawPairs) {
            String key = pair[0];
            String value = pair[1];

            if ("hash".equals(key)) {
                receivedHash = value;
            } else if (!"signature".equals(key)) {
                // "signature" is excluded from the check string (Bot API 8.0+)
                dataFields.add(pair);
            }
        }

        if (receivedHash == null || receivedHash.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing hash");
        }

        // Build data check string from URL-decoded key=value pairs, sorted by key
        dataFields.sort((a, b) -> a[0].compareTo(b[0]));
        String dataCheckString = dataFields.stream()
                .map(p -> p[0] + "=" + p[1])
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        verifyHash(dataCheckString, receivedHash);

        String authDateRaw = findValue(dataFields, "auth_date");
        String userRaw     = findValue(dataFields, "user");

        verifyAge(authDateRaw);
        return extractUser(userRaw);
    }

    // Split and URL-decode all values immediately for processing
    private List<String[]> splitAndDecode(String initData) {
        List<String[]> pairs = new ArrayList<>();
        for (String part : initData.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String key = part.substring(0, eq);
            String rawValue = part.substring(eq + 1);
            String decodedValue = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            pairs.add(new String[]{key, decodedValue});
        }
        return pairs;
    }

    private String findValue(List<String[]> pairs, String key) {
        return pairs.stream()
                .filter(p -> p[0].equals(key))
                .map(p -> p[1])
                .findFirst()
                .orElse(null);
    }

    private void verifyHash(String dataCheckString, String receivedHash) {
        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[MiniApp] Hash mismatch. Expected: {}, Received: {}", expected, receivedHash);
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }
    }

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

    private MiniAppUser extractUser(String userJson) {
        if (userJson == null || userJson.isBlank()) {
            throw new IllegalArgumentException("Telegram Mini App data is invalid: missing user field");
        }
        try {
            JsonNode node = objectMapper.readTree(userJson);
            Long id = node.get("id").asLong();
            String firstName = node.path("first_name").asText(null);
            String lastName = node.path("last_name").asText(null);
            String username = node.path("username").asText(null);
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