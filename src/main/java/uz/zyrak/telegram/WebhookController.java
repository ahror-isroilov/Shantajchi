package uz.zyrak.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.meta.api.objects.Update;
import uz.zyrak.telegram.managed.ManagedBotRegistrationService;
import uz.zyrak.telegram.managed.ManagedBotUpdated;

@Slf4j
@RestController
@RequiredArgsConstructor
public class WebhookController {

    private final TelegramUpdateListener listener;
    private final ManagedBotRegistrationService managedBotService;
    private final ObjectMapper objectMapper;

    /**
     * Main webhook for @zyrakuzbot.
     *
     * Managed bot creation arrives as a regular message update with a
     * "managed_bot_created" field inside message — NOT as a top-level
     * "managed_bot" field on the Update object as initially assumed.
     *
     * Real structure confirmed from live Telegram update:
     *   update.message.from         → the Telegram user who created the bot (creator)
     *   update.message.managed_bot_created.bot → the new bot's id/username/name
     *
     * We check for this before deserializing to the telegrambots Update type
     * since the library (9.5.0) does not model managed_bot_created yet.
     */
    @PostMapping("/zyrak-webhook")
    public ResponseEntity<Void> onUpdate(@RequestBody String rawBody) {
        if (rawBody == null || rawBody.isBlank()) return ResponseEntity.ok().build();

        try {
            JsonNode root = objectMapper.readTree(rawBody);

            // Detect managed bot creation: message.managed_bot_created exists
            JsonNode messageNode = root.path("message");
            if (!messageNode.isMissingNode() && messageNode.has("managed_bot_created")) {
                handleManagedBotCreated(root, messageNode);
                return ResponseEntity.ok().build();
            }

            Update update = objectMapper.treeToValue(root, Update.class);
            if (update == null) return ResponseEntity.ok().build();

            log.info("[Webhook] Update #{}", update.getUpdateId());
            listener.onUpdate(update);

        } catch (Exception e) {
            // Never return non-200 to Telegram — it would cause repeated redelivery.
            log.error("[Webhook] Failed to process update: {}", e.getMessage(), e);
        }

        return ResponseEntity.ok().build();
    }

    private void handleManagedBotCreated(JsonNode root, JsonNode messageNode) {
        try {
            int updateId = root.path("update_id").asInt();

            // Creator = the user in message.from
            JsonNode fromNode = messageNode.path("from");
            Long creatorTelegramId = fromNode.path("id").asLong();
            String creatorUsername = fromNode.path("username").asText(null);

            // New bot info = message.managed_bot_created.bot
            JsonNode managedBotNode = messageNode.path("managed_bot_created");
            ManagedBotUpdated update = objectMapper.treeToValue(managedBotNode, ManagedBotUpdated.class);

            if (update == null || update.bot() == null || update.bot().id() == null) {
                log.warn("[Webhook] managed_bot_created update #{} missing bot info — ignoring", updateId);
                return;
            }

            if (creatorTelegramId == 0) {
                log.warn("[Webhook] managed_bot_created update #{} missing creator (message.from) — ignoring", updateId);
                return;
            }

            log.info("[Webhook] managed_bot_created #{} botId={} botUsername=@{} creatorId={} creatorUsername=@{}",
                    updateId, update.bot().id(), update.bot().username(),
                    creatorTelegramId, creatorUsername);

            final long finalCreatorId = creatorTelegramId;
            managedBotService.scheduleRegistration(update, finalCreatorId);

        } catch (Exception e) {
            log.error("[Webhook] Failed to handle managed_bot_created: {}", e.getMessage(), e);
        }
    }
}