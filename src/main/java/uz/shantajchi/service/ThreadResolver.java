package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.message.Message;

import java.time.Duration;

/**
 * Resolves the "thread root ID" for a Telegram message.
 * <p>
 * PROBLEM:
 * Telegram gives you only the DIRECT parent (reply_to_message).
 * If A sends msg#100, bot replies with msg#101, user replies to msg#101 with msg#102,
 * msg#102.replyToMessageId == 101, NOT 100.
 * We need to trace the whole chain back to the root to use a single Redis key.
 * <p>
 * SOLUTION:
 * We store a mapping: "thread_root:{chatId}:{msgId}" в†’ rootMsgId in Redis.
 * Every time a message arrives in a reply chain, we resolve and store its root.
 * <p>
 * RESULT:
 * All messages in the same reply chain share one threadRootId в†’ one Redis history key.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ThreadResolver {

    private final StringRedisTemplate redis;

    private static final Duration TTL = Duration.ofDays(3);

    /**
     * Returns the thread root message ID for a given Telegram message.
     * <p>
     * - If the message is NOT a reply в†’ returns the message's own ID
     * (it starts a new thread if the bot responds to it)
     * - If the message IS a reply в†’ walks the stored mapping to find root
     *
     * @param chatId Telegram chat ID
     * @param msg    incoming Telegram Message object
     * @return the root message ID of this reply chain
     */
    public int resolveThreadRoot(String chatId, Message msg) {
        int msgId = msg.getMessageId();

        if (!msg.isReply() || msg.getReplyToMessage() == null) {
            // This message is not a reply вЂ” it IS the potential root
            return msgId;
        }

        int parentId = msg.getReplyToMessage().getMessageId();

        // Check if parent's root is already cached
        String parentRoot = redis.opsForValue().get(rootKey(chatId, parentId));

        int root;
        if (parentRoot != null) {
            root = Integer.parseInt(parentRoot);
        } else {
            // Parent not in cache вЂ” parent IS the root (oldest known point)
            root = parentId;
            // Cache it for future lookups
            redis.opsForValue().set(rootKey(chatId, parentId), String.valueOf(root), TTL);
        }

        // Cache current message's root
        redis.opsForValue().set(rootKey(chatId, msgId), String.valueOf(root), TTL);

        log.debug("[ThreadResolver] msg={} в†’ root={}", msgId, root);
        return root;
    }

    /**
     * Register a bot-sent message as the root of a new potential thread.
     * Call this after the bot sends a proactive message so that if someone
     * replies to it, we can trace back to this message as the chain root.
     *
     * @param chatId   Telegram chat ID
     * @param botMsgId message ID of the message the bot just sent
     */
    public void registerBotMessageAsRoot(String chatId, int botMsgId) {
        redis.opsForValue().set(
                rootKey(chatId, botMsgId),
                String.valueOf(botMsgId),
                TTL
        );
        log.debug("[ThreadResolver] Registered bot msg={} as thread root", botMsgId);
    }

    private String rootKey(String chatId, int msgId) {
        return "thread_root:" + chatId + ":" + msgId;
    }
}
