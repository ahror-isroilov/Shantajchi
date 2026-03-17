package uz.shantajchi.admin.bots;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM encryption for Telegram bot tokens stored in the database.
 *
 * Format of encrypted value stored in DB:
 *   Base64( IV_12_BYTES || CIPHERTEXT || AUTH_TAG_16_BYTES )
 *
 * Config:
 *   admin.token-encryption.key = <base64-encoded 32-byte key>
 *   Generate: openssl rand -base64 32
 */
@Slf4j
@Service
public class TokenEncryptionService {

    private static final String ALGORITHM  = "AES/GCM/NoPadding";
    private static final int    IV_LENGTH  = 12;   // 96-bit IV recommended for GCM
    private static final int    TAG_BITS   = 128;  // 128-bit auth tag

    private final SecretKey secretKey;

    public TokenEncryptionService(
            @Value("${admin.token-encryption.key}") String base64Key) {
        byte[] keyBytes = Base64.getDecoder().decode(base64Key);
        if (keyBytes.length != 32) {
            throw new IllegalStateException(
                    "[TokenEncryption] Key must be exactly 32 bytes (256 bits). " +
                            "Generate with: openssl rand -base64 32");
        }
        this.secretKey = new SecretKeySpec(keyBytes, "AES");
        log.info("[TokenEncryption] Service initialised with AES-256-GCM");
    }

    /**
     * Encrypts a plaintext bot token.
     * Returns a Base64-encoded string safe to store in the database.
     */
    public String encrypt(String plainToken) {
        try {
            byte[] iv = generateIv();

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));

            byte[] cipherBytes = cipher.doFinal(plainToken.getBytes());

            // Prepend IV so we can use it during decryption
            byte[] combined = new byte[IV_LENGTH + cipherBytes.length];
            System.arraycopy(iv, 0, combined, 0, IV_LENGTH);
            System.arraycopy(cipherBytes, 0, combined, IV_LENGTH, cipherBytes.length);

            return Base64.getEncoder().encodeToString(combined);

        } catch (Exception e) {
            throw new RuntimeException("[TokenEncryption] Encryption failed", e);
        }
    }

    /**
     * Decrypts a previously encrypted bot token.
     */
    public String decrypt(String encryptedBase64) {
        try {
            byte[] combined = Base64.getDecoder().decode(encryptedBase64);

            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH);

            byte[] cipherBytes = new byte[combined.length - IV_LENGTH];
            System.arraycopy(combined, IV_LENGTH, cipherBytes, 0, cipherBytes.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));

            return new String(cipher.doFinal(cipherBytes));

        } catch (Exception e) {
            throw new RuntimeException("[TokenEncryption] Decryption failed — key mismatch or corrupted data", e);
        }
    }

    private byte[] generateIv() {
        byte[] iv = new byte[IV_LENGTH];
        new SecureRandom().nextBytes(iv);
        return iv;
    }
}