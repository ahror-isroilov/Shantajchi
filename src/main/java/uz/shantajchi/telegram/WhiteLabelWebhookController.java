package uz.shantajchi.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.meta.api.objects.Update;
import uz.shantajchi.admin.bots.BotContext;
import uz.shantajchi.admin.bots.BotRegistryService;

import java.util.Optional;

@Slf4j
@RestController
@RequiredArgsConstructor
public class WhiteLabelWebhookController {

    private final BotRegistryService botRegistry;
    private final TelegramUpdateListener listener;

    @PostMapping("/webhook/{secret}")
    public ResponseEntity<Void> onUpdate(@PathVariable String secret,
                                         @RequestBody Update update) {
        if (update == null) return ResponseEntity.ok().build();

        Long groupId = extractGroupId(update);
        if (groupId == null) return ResponseEntity.ok().build();

        if (update.hasMyChatMember() && groupId > 0) return ResponseEntity.ok().build();

        Optional<BotContext> ctx = botRegistry.resolveContext(secret, groupId);
        if (ctx.isEmpty()) {
            log.warn("[WLWebhook] No bot found for secret={} group={} — ignoring", secret, groupId);
            return ResponseEntity.ok().build();
        }

        log.info("[WLWebhook] Update #{} → bot=@{} group={}",
                update.getUpdateId(), ctx.get().botUsername(), groupId);
        listener.onUpdate(update, ctx.get());
        return ResponseEntity.ok().build();
    }

    private Long extractGroupId(Update update) {
        if (update.hasMessage()) return update.getMessage().getChatId();
        if (update.hasMyChatMember()) return update.getMyChatMember().getChat().getId();
        if (update.hasCallbackQuery() && update.getCallbackQuery().getMessage() != null)
            return update.getCallbackQuery().getMessage().getChatId();
        return null;
    }
}