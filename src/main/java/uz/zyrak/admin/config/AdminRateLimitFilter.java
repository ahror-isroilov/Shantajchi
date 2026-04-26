package uz.zyrak.admin.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import uz.zyrak.admin.AdminUserDetails;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/**
 * Per-user rate limiting for expensive admin endpoints that trigger Gemini calls.
 * Uses Redis INCR counters with a 60-second TTL — no additional dependencies.
 *
 * Limits (per user per 60 seconds):
 *   POST /api/admin/bots/{id}/persona/optimize-description  → 5
 *   POST /api/admin/bots/{id}/persona/generate              → 3
 *   GET  /api/admin/analytics/gemini-keys                   → 12  (once per 5s)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminRateLimitFilter extends OncePerRequestFilter {

    private final StringRedisTemplate redis;

    // Pattern → max requests per 60-second window
    private static final Map<String, Integer> LIMITS = Map.of(
            "/persona/optimize-description", 5,
            "/persona/generate",             3,
            "/analytics/gemini-keys",        12
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();

        String matchedPattern = LIMITS.keySet().stream()
                .filter(path::contains)
                .findFirst()
                .orElse(null);

        if (matchedPattern == null) {
            chain.doFilter(request, response);
            return;
        }

        String userId = resolveUserId();
        if (userId == null) {
            // Not authenticated yet — let the security filter handle it
            chain.doFilter(request, response);
            return;
        }

        int limit = LIMITS.get(matchedPattern);
        String key = "rate:" + userId + ":" + matchedPattern;

        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1) {
            redis.expire(key, Duration.ofSeconds(60));
        }

        if (count != null && count > limit) {
            log.warn("[RateLimit] User={} exceeded limit for pattern={} count={}/{}",
                    userId, matchedPattern, count, limit);
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"error\":\"Too many requests. Limit: " + limit + " per 60 seconds.\"}");
            return;
        }

        chain.doFilter(request, response);
    }

    private String resolveUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) return null;
        if (auth.getPrincipal() instanceof AdminUserDetails details) {
            return String.valueOf(details.getId());
        }
        return null;
    }
}