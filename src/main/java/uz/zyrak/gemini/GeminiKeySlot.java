package uz.zyrak.gemini;

import com.google.genai.Client;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class GeminiKeySlot {

    private final String keyHash;
    private final Client client;
    private final AtomicInteger inFlight = new AtomicInteger(0);
    private final AtomicLong backOffUntil = new AtomicLong(0);

    GeminiKeySlot(String apiKey) {
        this.keyHash = apiKey.substring(0, Math.min(8, apiKey.length())) + "...";
        this.client = Client.builder().apiKey(apiKey).build();
    }

    Client client() {
        return client;
    }

    String keyHash() {
        return keyHash;
    }

    int inFlight() {
        return inFlight.get();
    }

    void acquire() {
        inFlight.incrementAndGet();
    }

    void release() {
        inFlight.decrementAndGet();
    }

    boolean isBackingOff() {
        return System.currentTimeMillis() < backOffUntil.get();
    }

    long backOffRemainingMs() {
        long remaining = backOffUntil.get() - System.currentTimeMillis();
        return Math.max(0, remaining);
    }

    void backOff(long durationMs) {
        backOffUntil.set(System.currentTimeMillis() + durationMs);
    }
}