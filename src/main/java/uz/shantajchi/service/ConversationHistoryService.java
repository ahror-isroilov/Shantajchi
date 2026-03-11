package uz.shantajchi.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ConversationHistoryService {

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    private static final Duration THREAD_TTL = Duration.ofHours(48);
    private static final int MAX_TURNS = 20; // 10 user+model pairs

    // ─────────────────────────────────────────────────────────────────────────
    // LOAD — called before creating a Chat session
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Load stored history for a thread as a list of Content objects.
     * Returns empty list if no history exists — bot starts fresh.
     */
    public List<Content> loadHistory(String chatId, int threadRootId) {
        String key = redisKey(chatId, threadRootId);
        String json = redis.opsForValue().get(key);

        if (json == null || json.isBlank()) return new ArrayList<>();

        try {
            List<Map<String, String>> raw = objectMapper.readValue(
                    json, new TypeReference<>() {
                    }
            );
            List<Content> history = new ArrayList<>();
            for (Map<String, String> entry : raw) {
                history.add(buildContent(entry.get("role"), entry.get("text")));
            }
            log.debug("[History] Loaded {} turns for thread {}", history.size(), threadRootId);
            return history;
        } catch (Exception e) {
            log.warn("[History] Failed to deserialise thread {}, starting fresh", threadRootId, e);
            return new ArrayList<>();
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SAVE — called after chat.sendMessage() using chat.getHistory(true)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Saves the full history snapshot returned by chat.getHistory(true).
     * Replaces whatever was stored before — no manual appending needed.
     * Trims to MAX_TURNS automatically.
     *
     * @param chatId       Telegram chat ID
     * @param threadRootId root message ID of this reply chain
     * @param history      result of chatSession.getHistory(true)
     */
    public void saveHistory(String chatId, int threadRootId, ImmutableList<Content> history) {
        String key = redisKey(chatId, threadRootId);

        try {
            List<Map<String, String>> raw = new ArrayList<>();

            for (Content content : history) {
                String role = content.role().orElse("user");
                // Extract all text parts and join them
                String text = content.parts().isPresent()
                        ? content.parts().get().stream()
                        .filter(p -> p.text().isPresent())
                        .map(p -> p.text().get())
                        .collect(Collectors.joining(" "))
                        : "";
                raw.add(Map.of("role", role, "text", text));
            }

            // Trim from the front, keeping whole pairs (user + model = 2)
            while (raw.size() > MAX_TURNS) {
                raw.remove(0);
                if (!raw.isEmpty()) raw.remove(0);
            }

            redis.opsForValue().set(key, objectMapper.writeValueAsString(raw), THREAD_TTL);
            log.debug("[History] Saved {} turns for thread {}", raw.size(), threadRootId);

        } catch (Exception e) {
            log.error("[History] Failed to save history for thread {}", threadRootId, e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // UTILITY
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns true if a prior conversation exists for this thread.
     * Used by TelegramUpdateListener to detect reply-chain continuations.
     */
    public boolean hasHistory(String chatId, int threadRootId) {
        return Boolean.TRUE.equals(redis.hasKey(redisKey(chatId, threadRootId)));
    }

    public void clearThread(String chatId, int threadRootId) {
        redis.delete(redisKey(chatId, threadRootId));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PRIVATE HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private String redisKey(String chatId, int threadRootId) {
        return "conv:" + chatId + ":" + threadRootId;
    }

    private Content buildContent(String role, String text) {
        return Content.builder()
                .role(role)
                .parts(List.of(Part.fromText(text)))
                .build();
    }
}