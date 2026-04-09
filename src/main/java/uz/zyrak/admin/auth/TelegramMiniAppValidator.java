package uz.zyrak.admin.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

@Component
public class TelegramMiniAppValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final byte[] TELEGRAM_PUBLIC_KEY = hexToBytes("e7bf03a2fa4602af4580703d88dda5bb59f32ed8b02a56c187fe7d34caed242d");

    private final byte[] botSecret;
    private final long botId;

    @Value("${bot.telegram.token}")
    private String botToken;

    public TelegramMiniAppValidator() {
        try {
            this.botId = Long.parseLong(botToken.split(":")[0]);
            this.botSecret = hmacSha256("WebAppData".getBytes(StandardCharsets.UTF_8), botToken.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid bot token", e);
        }
    }

    public ValidatedUser validate(String initData) {
        return validate(initData, 86400);
    }

    public ValidatedUser validate(String initData, long maxAgeSeconds) {
        try {
            Parsed parsed = parse(initData);
            String dataCheckString = buildDataCheckString(parsed.params);

            if (parsed.signature != null) {
                String toVerify = botId + ":WebAppData\n" + dataCheckString;
                boolean ok = verifyEd25519(toVerify.getBytes(StandardCharsets.UTF_8), parsed.signature, TELEGRAM_PUBLIC_KEY);
                if (!ok) {
                    throw new SecurityException("Invalid Telegram signature");
                }
            } else if (parsed.hash != null) {
                String calc = toHex(hmacSha256(botSecret, dataCheckString.getBytes(StandardCharsets.UTF_8)));
                if (!calc.equalsIgnoreCase(parsed.hash)) {
                    throw new SecurityException("Hash mismatch! Calculated: " + calc + ", Received: " + parsed.hash);
                }
            } else {
                throw new SecurityException("No hash or signature in initData");
            }

            long authDate = Long.parseLong(parsed.params.getOrDefault("auth_date", "0"));
            long now = Instant.now().getEpochSecond();
            if (maxAgeSeconds > 0 && Math.abs(now - authDate) > maxAgeSeconds) {
                throw new SecurityException("initData expired");
            }

            String userJson = parsed.params.get("user");
            if (userJson == null) {
                throw new SecurityException("No user in initData");
            }
            JsonNode user = MAPPER.readTree(userJson);
            return new ValidatedUser(
                    user.get("id").asLong(),
                    user.path("first_name").asText(null),
                    user.path("last_name").asText(null),
                    user.path("username").asText(null),
                    user.path("language_code").asText(null),
                    user.path("is_premium").asBoolean(false),
                    user.path("photo_url").asText(null),
                    parsed.params.get("query_id"),
                    parsed.params.get("chat_instance"),
                    parsed.params.get("chat_type"),
                    authDate
            );
        } catch (SecurityException se) {
            throw se;
        } catch (Exception e) {
            throw new SecurityException("Failed to validate initData", e);
        }
    }

    private Parsed parse(String initData) throws Exception {
        Map<String, String> params = new TreeMap<>();
        String hash = null;
        String signature = null;
        for (String pair : initData.split("&")) {
            int idx = pair.indexOf('=');
            if (idx < 0) continue;
            String key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(idx + 1).replace("+", "%2B"), StandardCharsets.UTF_8);
            if ("hash".equals(key)) {
                hash = value;
            } else if ("signature".equals(key)) {
                signature = value;
            } else {
                params.put(key, value);
            }
        }
        return new Parsed(params, hash, signature);
    }

    private String buildDataCheckString(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private boolean verifyEd25519(byte[] data, String signatureB64, byte[] publicKeyRaw) throws Exception {
        Signature sig = Signature.getInstance("Ed25519");
        PublicKey pk = toPublicKey(publicKeyRaw);
        sig.initVerify(pk);
        sig.update(data);
        byte[] sigBytes = Base64.getUrlDecoder().decode(padBase64(signatureB64));
        return sig.verify(sigBytes);
    }

    private PublicKey toPublicKey(byte[] raw32) throws Exception {
        byte[] x509 = new byte[44];
        byte[] prefix = new byte[]{0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
        System.arraycopy(prefix, 0, x509, 0, 12);
        System.arraycopy(raw32, 0, x509, 12, 32);
        X509EncodedKeySpec spec = new X509EncodedKeySpec(x509);
        return KeyFactory.getInstance("Ed25519").generatePublic(spec);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static byte[] hexToBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String padBase64(String s) {
        int mod = s.length() % 4;
        if (mod == 0) return s;
        return s + "=".repeat(4 - mod);
    }

    private record Parsed(Map<String, String> params, String hash, String signature) {
    }

    public record ValidatedUser(
            Long id,
            String firstName,
            String lastName,
            String username,
            String languageCode,
            boolean isPremium,
            String photoUrl,
            String queryId,
            String chatInstance,
            String chatType,
            long authDate
    ) {
    }
}