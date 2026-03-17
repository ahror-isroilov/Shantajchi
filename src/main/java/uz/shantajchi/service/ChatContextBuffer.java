package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;

/**
 * Per-chat sliding window of recent messages in Redis.
 *
 * Each entry is stored as:
 *   "[HH:mm] Sender → ReplyTo: text"   (when replying to someone)
 *   "[HH:mm] Sender: text"              (standalone message)
 *
 * The timestamp and reply-chain metadata give Gemini two things it didn't
 * have before: a sense of pacing (rapid vs slow exchange) and explicit
 * threading (who is responding to whom), without any extra Redis keys.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatContextBuffer {

    private final StringRedisTemplate redis;

    private static final int    MAX_BUFFER_SIZE  = 100;
    private static final long   BUFFER_TTL_DAYS  = 3;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");


    /**
     * Push a message with full metadata. Prefer this over the bare push().
     *
     * @param chatId       Telegram chat ID string
     * @param sender       display name of the sender
     * @param text         message text (or preprocessed description for voice/photo)
     * @param replyToName  display name of the person being replied to, or null
     */
    public void push(String chatId, String sender, String text, String replyToName) {
        if (text == null || text.isBlank()) return;

        String time  = LocalTime.now().format(TIME_FMT);
        String entry = replyToName != null && !replyToName.isBlank()
                ? "[" + time + "] " + sender + " → " + replyToName + ": " + text
                : "[" + time + "] " + sender + ": " + text;

        String key = bufferKey(chatId);
        redis.opsForList().rightPush(key, entry);
        redis.opsForList().trim(key, -MAX_BUFFER_SIZE, -1);
        redis.expire(key, Duration.ofDays(BUFFER_TTL_DAYS));

        log.debug("[Context] Buffered from {}{}", sender,
                replyToName != null ? " → " + replyToName : "");
    }

    /**
     * Bare push — no reply context. Used by MediaPreprocessor and fallback paths.
     */
    public void push(String chatId, String sender, String text) {
        push(chatId, sender, text, null);
    }

    /**
     * Returns the last {@code limit} messages, oldest first.
     */
    public List<String> getRecentMessages(String chatId, int limit) {
        String key = bufferKey(chatId);
        List<String> all = redis.opsForList().range(key, 0, -1);
        if (all == null || all.isEmpty()) return Collections.emptyList();
        int from = Math.max(0, all.size() - limit);
        return all.subList(from, all.size());
    }

    public String lastMessageKey(String chatId) {
        return "bot:last_msg:" + chatId;
    }

    private String bufferKey(String chatId) {
        return "bot:context:" + chatId;
    }
}