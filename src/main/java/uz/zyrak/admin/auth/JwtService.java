package uz.zyrak.admin.auth;


import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.AdminUserDetails;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;

/**
 * Issues and validates JWT tokens for the admin dashboard.
 * <p>
 * Token claims:
 * sub   — username
 * role  — "SUPER_ADMIN" or "OWNER"
 * oid   — ownerId (Long, may be absent for SUPER_ADMIN)
 * iat   — issued-at
 * exp   — expiry
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtService {

    private final JwtProperties jwtProperties;

    public String generateToken(AdminUserDetails principal) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + jwtProperties.getExpirationMs());

        JwtBuilder builder = Jwts.builder()
                .subject(principal.getUsername())
                .claim("role", principal.getRole().name())
                .claim("uid", principal.getId())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(secretKey());

        if (principal.getOwnerId() != null) {
            builder.claim("oid", principal.getOwnerId());
        }

        return builder.compact();
    }


    /**
     * Returns parsed claims if the token is valid, or throws a JwtException.
     */
    public Claims validateAndExtract(String token) {
        return Jwts.parser()
                .verifyWith(secretKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * Returns true if the token signature is valid and it has not expired.
     * Never throws — safe to call in the filter chain.
     */
    public boolean isValid(String token) {
        try {
            validateAndExtract(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("[JWT] Invalid token: {}", e.getMessage());
            return false;
        }
    }

    public String extractUsername(String token) {
        return validateAndExtract(token).getSubject();
    }

    public String extractRole(String token) {
        return validateAndExtract(token).get("role", String.class);
    }

    public Long extractOwnerId(String token) {
        return validateAndExtract(token).get("oid", Long.class);
    }

    public Long extractUserId(String token) {
        try {
            return validateAndExtract(token).get("uid", Long.class);
        } catch (Exception e) {
            return null;
        }
    }

    private SecretKey secretKey() {
        byte[] keyBytes = Base64.getDecoder().decode(jwtProperties.getSecret());
        return Keys.hmacShaKeyFor(keyBytes);
    }
}