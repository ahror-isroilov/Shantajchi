package uz.zyrak.gemini;

import com.google.genai.Client;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Round-robin pool of Gemini API keys.
 *
 * Selection logic (in order):
 *   1. Skip keys that are in back-off (recent 429).
 *   2. Skip keys that have hit their RPM ceiling (tracked in Redis).
 *   3. Among eligible keys pick the one with the fewest in-flight requests.
 *   4. If all keys are unavailable, fall back to least-loaded key regardless
 *      (lets the caller surface the rate-limit error naturally).
 *
 * RPM tracking: a Redis counter keyed by "gemini:rpm:{keyHash}" is incremented
 * on each acquire() and expires after 60 s. The ceiling is configurable via
 * {@code bot.gemini.rpm-limit} (default 60, well under the 60 RPM free quota).
 */
@Slf4j
public class GeminiKeyPool {

    private static final long BACK_OFF_MS = 30_000;
    private static final String RPM_KEY_PREFIX = "gemini:rpm:";

    private final List<GeminiKeySlot> slots;
    private final StringRedisTemplate redis;
    private final int rpmLimit;
    private final AtomicInteger robin = new AtomicInteger(0);
    private final GeminiCircuitBreaker circuitBreaker = new GeminiCircuitBreaker();

    public GeminiKeyPool(List<String> apiKeys, StringRedisTemplate redis, int rpmLimit) {
        if (apiKeys == null || apiKeys.isEmpty()) {
            throw new IllegalArgumentException("[GeminiKeyPool] No API keys provided");
        }
        this.slots = apiKeys.stream().map(GeminiKeySlot::new).toList();
        this.redis = redis;
        this.rpmLimit = rpmLimit;
        log.info("[GeminiKeyPool] Initialised with {} key(s), rpmLimit={}", slots.size(), rpmLimit);
    }

    /**
     * Acquires a {@link Client} from the best available slot.
     * Throws {@link GeminiUnavailableException} if the circuit breaker is OPEN.
     * Caller MUST call {@link #release(Client)} in a finally block.
     *
     * Use {@link #acquire(CallPriority)} for background calls.
     */
    public Client acquire() {
        return acquire(CallPriority.FOREGROUND);
    }

    /**
     * Acquires a client with the given priority.
     *
     * FOREGROUND — user-facing reply calls. Always use any available slot.
     * BACKGROUND — classifiers, knowledge extraction, mood updates.
     *   Only proceeds if the best slot has in-flight count below BACKGROUND_MAX_IN_FLIGHT.
     *   If all slots are loaded, throws {@link GeminiUnavailableException} so the background
     *   task is skipped rather than starving foreground calls.
     */
    public Client acquire(CallPriority priority) {
        if (!circuitBreaker.allowRequest()) {
            throw new GeminiUnavailableException("Gemini circuit breaker is OPEN — skipping call");
        }
        GeminiKeySlot chosen = priority == CallPriority.BACKGROUND
                ? selectSlotForBackground()
                : selectSlot();
        chosen.acquire();
        incrementRpm(chosen);
        log.debug("[GeminiKeyPool] Acquired key={} inFlight={} priority={}", chosen.keyHash(), chosen.inFlight(), priority);
        return chosen.client();
    }

    public enum CallPriority { FOREGROUND, BACKGROUND }

    /** Max in-flight a background call will tolerate before yielding. */
    private static final int BACKGROUND_MAX_IN_FLIGHT = 2;

    private GeminiKeySlot selectSlotForBackground() {
        // Only select a slot that has headroom — don't compete with foreground calls
        GeminiKeySlot best = null;
        for (GeminiKeySlot slot : slots) {
            if (slot.isBackingOff()) continue;
            if (currentRpm(slot) >= rpmLimit) continue;
            if (slot.inFlight() >= BACKGROUND_MAX_IN_FLIGHT) continue;
            if (best == null || slot.inFlight() < best.inFlight()) best = slot;
        }
        if (best != null) return best;
        throw new GeminiUnavailableException("No slot available for background call — all slots busy with foreground work");
    }

    public void recordSuccess() {
        circuitBreaker.recordSuccess();
    }

    public void recordFailure() {
        circuitBreaker.recordFailure();
    }

    public GeminiCircuitBreaker.State circuitState() {
        return circuitBreaker.getState();
    }

    /**
     * Releases the in-flight counter for the slot that owns this client.
     * Must be called from a finally block after every acquire().
     */
    public void release(Client client) {
        for (GeminiKeySlot slot : slots) {
            if (slot.client() == client) {
                slot.release();
                log.debug("[GeminiKeyPool] Released key={} inFlight={}", slot.keyHash(), slot.inFlight());
                return;
            }
        }
    }

    /**
     * Signals that the given client received a 429 response.
     * The slot is put into back-off for {@value BACK_OFF_MS} ms.
     */
    public void reportRateLimit(Client client) {
        for (GeminiKeySlot slot : slots) {
            if (slot.client() == client) {
                slot.backOff(BACK_OFF_MS);
                log.warn("[GeminiKeyPool] Key={} rate-limited, backing off {}ms",
                        slot.keyHash(), BACK_OFF_MS);
                return;
            }
        }
    }

    public int size() {
        return slots.size();
    }

    /**
     * Returns a live snapshot of each key slot's status for the super admin dashboard.
     */
    public String keyHashFor(Client client) {
        for (GeminiKeySlot slot : slots) {
            if (slot.client() == client) return slot.keyHash();
        }
        return "unknown";
    }

    public List<KeyStatus> getKeyStatuses(TokenUsageTracker tokenTracker) {
        String circuit = circuitBreaker.getState().name();
        return slots.stream().map(slot -> new KeyStatus(
                slot.keyHash(),
                currentRpm(slot),
                rpmLimit,
                slot.inFlight(),
                slot.isBackingOff(),
                slot.backOffRemainingMs(),
                tokenTracker.getKeyPromptTokens(slot.keyHash()),
                tokenTracker.getKeyOutputTokens(slot.keyHash()),
                circuit
        )).toList();
    }

    public record KeyStatus(
            String keyHash,
            long rpm,
            int rpmLimit,
            int inFlight,
            boolean backingOff,
            long backOffRemainingMs,
            long promptTokens24h,
            long outputTokens24h,
            String circuitState
    ) {}

    private GeminiKeySlot selectSlot() {
        // Pass 1: eligible slots (not backing off, under RPM limit)
        GeminiKeySlot best = null;
        for (GeminiKeySlot slot : slots) {
            if (slot.isBackingOff()) continue;
            if (currentRpm(slot) >= rpmLimit) continue;
            if (best == null || slot.inFlight() < best.inFlight()) {
                best = slot;
            }
        }
        if (best != null) return best;

        // Pass 2: all keys unavailable — pick least in-flight as fallback
        log.warn("[GeminiKeyPool] All keys unavailable (back-off or RPM); using fallback");
        GeminiKeySlot fallback = slots.getFirst();
        for (GeminiKeySlot slot : slots) {
            if (slot.inFlight() < fallback.inFlight()) fallback = slot;
        }
        return fallback;
    }

    private void incrementRpm(GeminiKeySlot slot) {
        String key = RPM_KEY_PREFIX + slot.keyHash();
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1) {
            redis.expire(key, Duration.ofSeconds(60));
        }
    }

    private long currentRpm(GeminiKeySlot slot) {
        String key = RPM_KEY_PREFIX + slot.keyHash();
        String val = redis.opsForValue().get(key);
        if (val == null) return 0;
        try {
            return Long.parseLong(val);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}