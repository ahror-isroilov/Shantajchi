package uz.zyrak.gemini;

import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight in-process circuit breaker for the Gemini API pool.
 *
 * Tracks non-rate-limit failures (5xx, timeouts) separately from 429s.
 * When consecutive failures exceed the threshold within the window,
 * the circuit opens and all calls are rejected immediately rather than
 * piling up against an unresponsive API.
 *
 * States:
 *   CLOSED  — normal operation
 *   OPEN    — rejecting all calls (Gemini appears down)
 *   HALF_OPEN — one probe call allowed; if it succeeds, circuit closes
 *
 * This is intentionally simple — no sliding window, no percentages.
 * The goal is to shed load during a clear outage, not fine-tune thresholds.
 */
@Slf4j
public class GeminiCircuitBreaker {

    private static final int    FAILURE_THRESHOLD  = 5;    // consecutive failures to open
    private static final long   OPEN_DURATION_MS   = 30_000; // 30s open window
    private static final long   PROBE_INTERVAL_MS  = 10_000; // 10s before half-open probe

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong    openUntil           = new AtomicLong(0);
    private final AtomicLong    lastFailureMs       = new AtomicLong(0);

    public enum State { CLOSED, OPEN, HALF_OPEN }

    public State getState() {
        long now = System.currentTimeMillis();
        long openUntilMs = openUntil.get();
        if (openUntilMs == 0) return State.CLOSED;
        if (now >= openUntilMs) {
            // Allow one probe attempt
            if (now >= openUntilMs + PROBE_INTERVAL_MS) return State.HALF_OPEN;
            return State.OPEN;
        }
        return State.OPEN;
    }

    /**
     * Returns true if the call should be allowed through.
     * CLOSED and HALF_OPEN → allow. OPEN → reject.
     */
    public boolean allowRequest() {
        return getState() != State.OPEN;
    }

    /**
     * Record a successful Gemini call. Resets the failure counter and closes the circuit.
     */
    public void recordSuccess() {
        int prev = consecutiveFailures.getAndSet(0);
        if (prev > 0) {
            openUntil.set(0);
            log.info("[CircuitBreaker] Circuit CLOSED after successful call (was {} consecutive failures)", prev);
        }
    }

    /**
     * Record a non-rate-limit failure (5xx, timeout, connection error).
     * Rate limit (429) errors are NOT counted — they are handled by GeminiKeyPool back-off.
     */
    public void recordFailure() {
        long now = System.currentTimeMillis();
        lastFailureMs.set(now);
        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= FAILURE_THRESHOLD) {
            long openUntilMs = now + OPEN_DURATION_MS;
            openUntil.set(openUntilMs);
            log.error("[CircuitBreaker] Circuit OPEN after {} consecutive failures. Rejecting calls for {}ms",
                    failures, OPEN_DURATION_MS);
        }
    }

    public int getConsecutiveFailures() { return consecutiveFailures.get(); }
    public long getOpenUntilMs()        { return openUntil.get(); }
}