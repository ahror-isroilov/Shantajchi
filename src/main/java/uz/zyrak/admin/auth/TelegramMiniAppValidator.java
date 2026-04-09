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

@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final long   MAX_AGE_SECONDS = 86400; // Adjust as needed
    private static final String HMAC_ALGO       = "HmacSHA256";
    private static final String WEB_APP_DATA    = "WebAppData";

    private final byte[]       secretKey;
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.token}") String botToken,
            ObjectMapper objectMapper
    ) {
        this.objectMapper = objectMapper;
        // FIX 1: KEY = "WebAppData", DATA = botToken
        this.secretKey = hmac(
                botToken.getBytes(StandardCharsets.UTF_8), // data
                WEB_APP_DATA.getBytes(StandardCharsets.UTF_8) // key
        );
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    public MiniAppUser validateAndExtract(String initData) {
        // Remove leading '?' if present
        String cleanData = initData.startsWith("?") ? initData.substring(1) : initData;

        List<String[]> dataFields = new ArrayList<>();
        String receivedHash = null;

        // FIX 2: Split by '&' then URL-decode the value
        for (String part : cleanData.split("&")) {
            int eqIndex = part.indexOf('=');
            if (eqIndex < 0) continue;

            String key = part.substring(0, eqIndex);
            String rawValue = part.substring(eqIndex + 1);
            String decodedValue = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);

            if ("hash".equals(key)) {
                receivedHash = decodedValue;
            } else if (!"signature".equals(key)) {
                // Exclude both 'hash' and 'signature' from check string
                dataFields.add(new String[]{key, decodedValue});
            }
        }

        if (receivedHash == null) {
            throw new IllegalArgumentException("Missing hash in initData");
        }

        // Sort alphabetically by key
        dataFields.sort((a, b) -> a[0].compareTo(b[0]));

        // Construct data_check_string: key1=value1\nkey2=value2
        String dataCheckString = dataFields.stream()
                .map(p -> p[0] + "=" + p[1])
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        verifyHash(dataCheckString, receivedHash);

        // Extracting user data from the already decoded fields
        String userJson = dataFields.stream()
                .filter(p -> "user".equals(p[0]))
                .map(p -> p[1])
                .findFirst()
                .orElse(null);

        return extractUser(userJson);
    }

    private void verifyHash(String dataCheckString, String receivedHash) {
        String calculatedHash = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                calculatedHash.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {
            log.error("Hash mismatch! Calculated: {}, Received: {}", calculatedHash, receivedHash);
            throw new IllegalArgumentException("Invalid hash");
        }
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
            throw new IllegalArgumentException("Failed to parse user data");
        }
    }

    private static byte[] hmac(byte[] data, byte[] key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key, HMAC_ALGO));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String hmacHex(byte[] data, byte[] key) {
        return HexFormat.of().formatHex(hmac(data, key));
    }
}