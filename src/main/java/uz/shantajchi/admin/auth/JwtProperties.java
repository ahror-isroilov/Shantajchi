package uz.shantajchi.admin.auth;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Binds to:
 *
 * admin:
 *   jwt:
 *     secret: "your-256-bit-base64-secret"   # at least 32 random bytes, base64-encoded
 *     expiration-ms: 86400000                 # 24 h default
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "admin.jwt")
public class JwtProperties {

    private String secret;

    private long expirationMs = 86_400_000L;
}