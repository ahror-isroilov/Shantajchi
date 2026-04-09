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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final long MAX_AGE_SECONDS = 3600; // 1 hour recommended for security
    private static final String HMAC_ALGO = "HmacSHA256";
    private static final String WEB_APP_DATA = "WebAppData";

    private final byte[] secretKey;  // HMAC(bot_token, "WebAppData")
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.token}") String botToken,
            ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;

        // Correct secret key: HMAC-SHA256("WebAppData" as key, botToken as data)
        this.secretKey = hmac(
                WEB_APP_DATA.getBytes(StandardCharsets.UTF_8),   // key
                botToken.getBytes(StandardCharsets.UTF_8)        // data
        );
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    public MiniAppUser validateAndExtract(String initData) {
        String cleanData = initData.startsWith("?") ? initData.substring(1) : initData;

        List<String[]> dataFields = new ArrayList<>();
        String receivedHash = null;

        for (String part : cleanData.split("&")) {
            int eqIndex = part.indexOf('=');
            if (eqIndex < 0) continue;

            String key = part.substring(0, eqIndex);
            String rawValue = part.substring(eqIndex + 1);   // raw, possibly percent-encoded

            if ("hash".equals(key)) {
                receivedHash = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            } else if (!"signature".equals(key)) {
                // Use RAW value for data_check_string (do NOT decode here)
                dataFields.add(new String[]{key, rawValue});
            }
        }

        if (receivedHash == null) {
            throw new IllegalArgumentException("Missing hash in initData");
        }

        // Sort by key alphabetically
        dataFields.sort((a, b) -> a[0].compareTo(b[0]));

        // Build data_check_string with RAW values
        String dataCheckString = dataFields.stream()
                .map(p -> p[0] + "=" + p[1])
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        verifyHash(dataCheckString, receivedHash);

        // Now decode the user field for JSON parsing
        String userRaw = dataFields.stream()
                .filter(p -> "user".equals(p[0]))
                .map(p -> p[1])
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Missing user field"));

        String userJson = URLDecoder.decode(userRaw, StandardCharsets.UTF_8);
        return extractUser(userJson);
    }

    private void verifyHash(String dataCheckString, String receivedHash) {
        byte[] dataBytes = dataCheckString.getBytes(StandardCharsets.UTF_8);
        String calculatedHash = hmacHex(dataBytes, secretKey);

        if (!MessageDigest.isEqual(
                calculatedHash.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {

            log.error("Hash mismatch!");
            log.error("Calculated: {}", calculatedHash);
            log.error("Received:   {}", receivedHash);
            log.error("Data check string:\n{}", dataCheckString);
            throw new IllegalArgumentException("Invalid hash");
        }

        log.info("Telegram Mini App initData validated successfully");
    }

    private MiniAppUser extractUser(String userJson) {
        try {
            JsonNode node = objectMapper.readTree(userJson);
            return new MiniAppUser(
                    node.get("id").asLong(),
                    node.path("first_name").asText(null),
                    node.path("last_name").asText(null),
                    node.path("username").asText(null)
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to parse user JSON: " + userJson, e);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key, HMAC_ALGO));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException("HMAC computation failed", e);
        }
    }

    private static String hmacHex(byte[] data, byte[] key) {
        return HexFormat.of().formatHex(hmac(key, data));
    }
}