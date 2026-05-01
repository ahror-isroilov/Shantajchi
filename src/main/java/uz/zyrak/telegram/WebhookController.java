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
     * Bot API 9.6 added the managed_bot field to Update objects. The telegrambots-client
     * library (9.5.0) doesn't model this field yet, so we pre-check the raw JSON body
     * before deserializing into the library's Update type. When managed_bot is present,
     * we route to ManagedBotRegistrationService and skip the normal update pipeline.
     */
    @PostMapping("/zyrak-webhook")
    public ResponseEntity<Void> onUpdate(@RequestBody String rawBody) {
        if (rawBody == null || rawBody.isBlank()) return ResponseEntity.ok().build();

        try {
            JsonNode root = objectMapper.readTree(rawBody);

            if (root.has("managed_bot")) {
                handleManagedBotUpdate(root);
                return ResponseEntity.ok().build();
            }

            Update update = objectMapper.treeToValue(root, Update.class);
            if (update == null) return ResponseEntity.ok().build();

            log.info("[Webhook] Update #{}", update.getUpdateId());
            listener.onUpdate(update);

        } catch (Exception e) {
            log.error("[Webhook] Failed to process update: {}", e.getMessage(), e);
        }

        return ResponseEntity.ok().build();
    }

    private void handleManagedBotUpdate(JsonNode root) {
        try {
            int updateId = root.path("update_id").asInt();
            JsonNode managedBotNode = root.get("managed_bot");
            ManagedBotUpdated update = objectMapper.treeToValue(managedBotNode, ManagedBotUpdated.class);

            if (update == null || update.bot() == null || update.creator() == null) {
                log.warn("[Webhook] Received managed_bot update #{} with missing fields — ignoring", updateId);
                return;
            }

            log.info("[Webhook] managed_bot update #{} botId={} botUsername=@{} creatorId={}",
                    updateId, update.bot().id(), update.bot().username(), update.creator().userId());

            Thread.ofVirtual().name("managed-bot-reg-" + update.bot().id()).start(
                    () -> managedBotService.handleManagedBotUpdate(update)
            );

        } catch (Exception e) {
            log.error("[Webhook] Failed to parse managed_bot update: {}", e.getMessage(), e);
        }
    }
}