package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.message.Message;

import java.time.Duration;

@Slf4j
@Component
@RequiredArgsConstructor
public class ThreadResolver {

    private final StringRedisTemplate redis;
    private static final Duration TTL = Duration.ofDays(3);

    /**
     * Resolves the thread root for an incoming user message.
     * If not a reply → the message itself is the root.
     * If a reply → walks the cache to find the original root.
     */
    public int resolveThreadRoot(String chatId, Message msg) {
        int msgId = msg.getMessageId();

        if (!msg.isReply() || msg.getReplyToMessage() == null) {
            return msgId;
        }

        int parentId = msg.getReplyToMessage().getMessageId();
        String parentRoot = redis.opsForValue().get(rootKey(chatId, parentId));

        int root;
        if (parentRoot != null) {
            root = Integer.parseInt(parentRoot);
        } else {
            // Parent not cached — treat parent as the root
            root = parentId;
            redis.opsForValue().set(rootKey(chatId, parentId), String.valueOf(root), TTL);
        }

        // Always cache the current message's root too
        redis.opsForValue().set(rootKey(chatId, msgId), String.valueOf(root), TTL);

        log.debug("[ThreadResolver] msg={} → root={}", msgId, root);
        return root;
    }

    /**
     * Register a bot-sent message under the same root as the thread it belongs to.
     * MUST be called after every bot reply so the chain doesn't break.
     * Without this, if someone replies to the bot's message, resolveThreadRoot
     * won't find the parent in cache and will start a brand new thread.
     *
     * @param chatId   Telegram chat ID
     * @param botMsgId message ID of the bot's reply
     * @param rootId   the thread root this reply belongs to
     */
    public void registerBotMessageUnderRoot(String chatId, int botMsgId, int rootId) {
        redis.opsForValue().set(rootKey(chatId, botMsgId), String.valueOf(rootId), TTL);
        log.debug("[ThreadResolver] Registered bot msg={} under root={}", botMsgId, rootId);
    }

    /**
     * Register a bot-initiated message as the root of a new thread.
     * Call this for proactive messages so replies to them start a tracked thread.
     */
    public void registerBotMessageAsRoot(String chatId, int botMsgId) {
        redis.opsForValue().set(rootKey(chatId, botMsgId), String.valueOf(botMsgId), TTL);
        log.debug("[ThreadResolver] Registered bot msg={} as new thread root", botMsgId);
    }

    private String rootKey(String chatId, int msgId) {
        return "thread_root:" + chatId + ":" + msgId;
    }
}