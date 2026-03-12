package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

/**
 * Maintains a per-chat sliding window of recent messages in Redis.
 * Used to provide context to the LLM when the bot decides to speak.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatContextBuffer {

    private final StringRedisTemplate redis;

    private static final int MAX_BUFFER_SIZE = 50;           // keep last 50 messages
    private static final long BUFFER_TTL_DAYS = 3;            // expire after 3 days of inactivity

    private String bufferKey(String chatId) {
        return "bot:context:" + chatId;
    }

    /**
     * Push a new message into the sliding window.
     * Call this from your Telegram update listener BEFORE BotTriggerService.onNewMessage().
     *
     * @param chatId Telegram chat ID
     * @param sender display name of the sender
     * @param text   raw message text
     */
    public void push(String chatId, String sender, String text) {
        String key = bufferKey(chatId);
        String entry = sender + ": " + text;

        redis.opsForList().rightPush(key, entry);
        redis.opsForList().trim(key, -MAX_BUFFER_SIZE, -1);   // keep only last N
        redis.expire(key, Duration.ofDays(BUFFER_TTL_DAYS));

        log.info("Message pushed to redis cache. Sender: {}", sender);
    }

    /**
     * Returns the last `limit` messages for LLM context building.
     *
     * @param chatId Telegram chat ID
     * @param limit  how many recent messages to return
     * @return ordered list (oldest first), empty if none
     */
    public List<String> getRecentMessages(String chatId, int limit) {
        String key = bufferKey(chatId);
        List<String> all = redis.opsForList().range(key, 0, -1);
        if (all == null || all.isEmpty()) return Collections.emptyList();

        int from = Math.max(0, all.size() - limit);
        return all.subList(from, all.size());
    }

    /**
     * Returns the last message timestamp key.
     * Useful for silence-waker to confirm chat is actually quiet.
     */
    public String lastMessageKey(String chatId) {
        return "bot:last_msg:" + chatId;
    }
}
