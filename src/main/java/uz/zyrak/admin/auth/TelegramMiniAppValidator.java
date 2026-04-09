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
import java.util.*;

@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final String HMAC_ALGO = "HmacSHA256";
    private static final byte[] WEB_APP_DATA = "WebAppData".getBytes(StandardCharsets.UTF_8);

    private final byte[] secretKey;
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.token}") String botToken,
            ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;

        // trim is critical – properties files often have a trailing \n
        String cleanToken = botToken == null? "" : botToken.trim();
        this.secretKey = hmac(WEB_APP_DATA, cleanToken.getBytes(StandardCharsets.UTF_8));

        log.info("[Telegram] MiniApp validator initialized, botToken hash={}",
                sha256Hex(cleanToken)); // never log the token itself
        log.info("[Telegram] secretKey={}", HexFormat.of().formatHex(secretKey));
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    public MiniAppUser validateAndExtract(String initData) {
        String clean = initData.startsWith("?")? initData.substring(1) : initData;

        Map<String, String> params = new LinkedHashMap<>();
        String receivedHash = null;

        for (String part : clean.split("&")) {
            int i = part.indexOf('=');
            if (i < 0) continue;
            String k = part.substring(0, i);
            String v = part.substring(i + 1);

            if ("hash".equals(k)) {
                receivedHash = v;
            } else if (!"signature".equals(k)) {
                // Telegram uses percent-encoding, NOT application/x-www-form-urlencoded
                // URLDecoder turns '+' -> ' ', so preserve plus signs first
                String decoded = URLDecoder.decode(v.replace("+", "%2B"), StandardCharsets.UTF_8);
                params.put(k, decoded);
            }
        }

        if (receivedHash == null) throw new IllegalArgumentException("Missing hash");

        String dataCheckString = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a,b) -> a + "\n" + b)
                .orElse("");

        String calc = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(calc.getBytes(StandardCharsets.UTF_8),
                receivedHash.getBytes(StandardCharsets.UTF_8))) {
            log.error("Hash mismatch! Calculated: {}, Received: {}", calc, receivedHash);
            log.error("Data check string was:\n{}", dataCheckString);
            throw new IllegalArgumentException("Invalid hash");
        }

        String userJson = params.get("user");
        if (userJson == null) throw new IllegalArgumentException("Missing user");
        return extractUser(userJson);
    }

    private MiniAppUser extractUser(String json) {
        try {
            JsonNode n = objectMapper.readTree(json);
            return new MiniAppUser(
                    n.get("id").asLong(),
                    n.path("first_name").asText(null),
                    n.path("last_name").asText(null),
                    n.path("username").asText(null)
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to parse user", e);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key, HMAC_ALGO));
            return mac.doFinal(data);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String hmacHex(byte[] data, byte[] key) {
        return HexFormat.of().formatHex(hmac(key, data));
    }

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception e) { return ""; }
    }
}