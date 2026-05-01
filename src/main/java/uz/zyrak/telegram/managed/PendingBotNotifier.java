package uz.zyrak.telegram.managed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Tracks the pending state between the user clicking "Create Bot" in the admin panel
 * and the managed_bot update arriving from Telegram.
 *
 * Flow:
 *   1. Admin frontend calls GET /api/admin/bots/managed-creation-link
 *   2. Backend calls createPending(telegramUserId) → returns a pendingId (UUID)
 *   3. Frontend polls GET /api/admin/bots/pending/{pendingId} every 2 seconds
 *   4. When managed_bot update arrives, backend calls markReady(telegramUserId, botId)
 *   5. Next poll returns { "status": "ready", "botId": 123 }
 *
 * Keys:
 *   managed:pending:{telegramUserId}  → pendingId  (10min TTL, overwritten on re-click)
 *   managed:result:{pendingId}        → botId      (10min TTL, set when bot is ready)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingBotNotifier {

    private static final String KEY_PENDING = "managed:pending:%d";
    private static final String KEY_RESULT  = "managed:result:%s";
    private static final Duration TTL       = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;

    /**
     * Creates a pending slot for the given Telegram user.
     * Returns a pendingId the frontend can use to poll for the result.
     */
    public String createPending(Long telegramUserId) {
        String pendingId = UUID.randomUUID().toString();
        redis.opsForValue().set(KEY_PENDING.formatted(telegramUserId), pendingId, TTL);
        log.debug("[PendingBot] Created pending slot. telegramUserId={} pendingId={}", telegramUserId, pendingId);
        return pendingId;
    }

    /**
     * Marks the pending slot as ready once the managed_bot update has been processed.
     * Resolves the pendingId from the telegramUserId, then writes the botId result.
     */
    public void markReady(Long telegramUserId, Long botId) {
        String pendingId = redis.opsForValue().get(KEY_PENDING.formatted(telegramUserId));
        if (pendingId == null) {
            log.warn("[PendingBot] No pending slot for telegramUserId={} — user may have timed out or not initiated from admin panel", telegramUserId);
            return;
        }
        redis.opsForValue().set(KEY_RESULT.formatted(pendingId), String.valueOf(botId), TTL);
        log.info("[PendingBot] Marked ready. telegramUserId={} pendingId={} botId={}", telegramUserId, pendingId, botId);
    }

    /**
     * Polls for the result of a pending bot creation.
     * Returns the botId if ready, empty if still pending or expired.
     */
    public Optional<Long> pollResult(String pendingId) {
        String val = redis.opsForValue().get(KEY_RESULT.formatted(pendingId));
        if (val == null) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(val));
        } catch (NumberFormatException e) {
            log.warn("[PendingBot] Malformed result value for pendingId={}: {}", pendingId, val);
            return Optional.empty();
        }
    }
}