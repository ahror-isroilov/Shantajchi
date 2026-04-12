package uz.zyrak.admin.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Validates Telegram Mini App initData using Telegram's Ed25519 public key.
 *
 * Does NOT require the bot token — Telegram signs initData with its own
 * Ed25519 private key and publishes the corresponding public key.
 *
 * Algorithm (per https://docs.telegram-mini-apps.com/platform/init-data):
 *
 * 1. Parse initData as URL-encoded key=value pairs. URL-decode both keys and values.
 * 2. Remove "hash" (discard). Remove "signature" (save — this is the Ed25519 signature).
 * 3. Sort remaining pairs alphabetically, join as "key=value" with "\n".
 * 4. Prepend "{botId}:WebAppData\n" to form the full data-check string.
 * 5. Verify Ed25519 signature over the data-check string using Telegram's public key.
 * 6. Check auth_date is not older than 10 minutes.
 *
 * Production public key (hex):
 *   e7bf03a2fa4602af4580703d88dda5bb59f32ed8b02a56c187fe7d34caed242d
 */
@Slf4j
@Service
public class TelegramMiniAppValidator {

    private static final long MAX_AGE_SECONDS = 600;

    private static final String PUBLIC_KEY_HEX =
            "e7bf03a2fa4602af4580703d88dda5bb59f32ed8b02a56c187fe7d34caed242d";

    // ASN.1 X.509 header for Ed25519 — required by Java KeyFactory
    private static final byte[] ED25519_ASN1_PREFIX = {
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    };

    private final PublicKey publicKey;
    private final String botId;
    private final ObjectMapper objectMapper;

    public TelegramMiniAppValidator(
            @Value("${bot.telegram.token}") String botToken,
            ObjectMapper objectMapper
    ) {
        this.objectMapper = objectMapper;
        this.botId = botToken.contains(":") ? botToken.split(":")[0] : botToken;
        this.publicKey = loadPublicKey(PUBLIC_KEY_HEX);
        log.info("[MiniApp] Initialised. botId={}", botId);
    }

    public record MiniAppUser(Long id, String firstName, String lastName, String username) {}

    /**
     * Validates initData signature, checks auth_date freshness, returns extracted user.
     *
     * @throws IllegalArgumentException if signature invalid or data expired
     */
    public MiniAppUser validateAndExtract(String initData) {
        Map<String, String> params = parse(initData);

        params.remove("hash");

        String sigB64 = params.remove("signature");
        if (sigB64 == null || sigB64.isBlank()) {
            throw new IllegalArgumentException(
                    "Telegram Mini App data is invalid: missing signature");
        }

        // Sort pairs and join with \n
        String pairs = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        // Full data-check string: "{botId}:WebAppData\n{pairs}"
        String dataCheckString = botId + ":WebAppData\n" + pairs;

        verifySignature(dataCheckString, sigB64);
        verifyAge(params.get("auth_date"));

        return extractUser(params.get("user"));
    }

    private void verifySignature(String dataCheckString, String sigB64) {
        try {
            // Telegram sends URL-safe base64 without padding
            byte[] sigBytes = Base64.getUrlDecoder().decode(sigB64);

            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(publicKey);
            sig.update(dataCheckString.getBytes(StandardCharsets.UTF_8));

            if (!sig.verify(sigBytes)) {
                log.warn("[MiniApp] Ed25519 signature invalid");
                throw new IllegalArgumentException("Telegram Mini App data is invalid");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[MiniApp] Ed25519 verification error: {}", e.getMessage());
            throw new IllegalArgumentException("Telegram Mini App data is invalid");
        }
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

    private static PublicKey loadPublicKey(String hexKey) {
        try {
            byte[] keyBytes = hexToBytes(hexKey);
            byte[] encoded  = new byte[ED25519_ASN1_PREFIX.length + keyBytes.length];
            System.arraycopy(ED25519_ASN1_PREFIX, 0, encoded, 0, ED25519_ASN1_PREFIX.length);
            System.arraycopy(keyBytes, 0, encoded, ED25519_ASN1_PREFIX.length, keyBytes.length);
            return KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(encoded));
        } catch (Exception e) {
            throw new RuntimeException("Failed to load Telegram Ed25519 public key", e);
        }
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4)
                    + Character.digit(hex.charAt(i + 1), 16));
        }
        return data;
    }
}