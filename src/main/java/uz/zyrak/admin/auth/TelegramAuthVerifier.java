package uz.zyrak.admin.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.dto.TelegramAuthRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.TreeMap;

/**
 * Verifies the hash produced by the Telegram Login Widget.
 *
 * Algorithm (per Telegram docs):
 *   1. Build data_check_string: all fields except hash sorted alphabetically
 *      as "key=value", joined with "\n"
 *   2. secret_key = SHA-256(bot_token)
 *   3. hash = hex( HMAC-SHA256(data_check_string, secret_key) )
 *   4. Compare with hash from payload
 *   5. Reject if auth_date is older than MAX_AGE_SECONDS
 */
@Slf4j
@Service
public class TelegramAuthVerifier {

    private static final long MAX_AGE_SECONDS = 600; // 10 minutes
    private static final String HMAC_ALGO = "HmacSHA256";

    private final byte[] secretKey;

    public TelegramAuthVerifier(
            @Value("${bot.telegram.token}") String botToken
    ) {
        this.secretKey = sha256(botToken.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Verifies the Telegram auth payload.
     *
     * @throws IllegalArgumentException if the hash is invalid or the data is expired
     */
    public void verify(TelegramAuthRequest req) {
        verifyAge(req.authDate());
        verifyHash(req);
    }

    private void verifyAge(long authDate) {
        long age = Instant.now().getEpochSecond() - authDate;
        if (age > MAX_AGE_SECONDS) {
            log.warn("[TgAuth] Expired auth_date: age={}s", age);
            throw new IllegalArgumentException("Telegram auth data has expired");
        }
    }

    private void verifyHash(TelegramAuthRequest req) {
        TreeMap<String, String> fields = new TreeMap<>();
        fields.put("id", String.valueOf(req.id()));
        fields.put("first_name", req.firstName());
        if (req.lastName()  != null && !req.lastName().isBlank())  fields.put("last_name",  req.lastName());
        if (req.username()  != null && !req.username().isBlank())  fields.put("username",   req.username());
        if (req.photoUrl()  != null && !req.photoUrl().isBlank())  fields.put("photo_url",  req.photoUrl());
        fields.put("auth_date", String.valueOf(req.authDate()));

        String dataCheckString = fields.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        String expected = hmacHex(dataCheckString.getBytes(StandardCharsets.UTF_8), secretKey);

        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                req.hash().getBytes(StandardCharsets.UTF_8))) {
            log.warn("[TgAuth] Hash mismatch for telegramId={}", req.id());
            throw new IllegalArgumentException("Telegram auth data is invalid");
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            throw new RuntimeException("SHA-256 unavailable", e);
        }
    }

    private static String hmacHex(byte[] data, byte[] key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key, HMAC_ALGO));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (Exception e) {
            throw new RuntimeException("HMAC-SHA256 unavailable", e);
        }
    }
}