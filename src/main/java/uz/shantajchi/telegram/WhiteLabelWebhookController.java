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

        Long chatId = extractChatId(update);
        if (chatId == null) return ResponseEntity.ok().build();

        // Private DM (e.g. /start) — resolve by secret only, no group filter
        if (chatId > 0) {
            if (update.hasMessage() && update.getMessage().hasText()
                    && update.getMessage().getText().startsWith("/start")) {
                Optional<BotContext> ctx = botRegistry.resolveBySecret(secret);
                if (ctx.isEmpty()) {
                    log.warn("[WLWebhook] No bot found for secret={} — ignoring DM", secret);
                    return ResponseEntity.ok().build();
                }
                log.info("[WLWebhook] DM /start → bot=@{}", ctx.get().botUsername());
                listener.onUpdate(update, ctx.get());
            }
            return ResponseEntity.ok().build();
        }

        // Group update — resolve with group filter
        Optional<BotContext> ctx = botRegistry.resolveContext(secret, chatId);
        if (ctx.isEmpty()) {
            log.warn("[WLWebhook] No bot found for secret={} group={} — ignoring", secret, chatId);
            return ResponseEntity.ok().build();
        }

        log.info("[WLWebhook] Update #{} → bot=@{} group={}",
                update.getUpdateId(), ctx.get().botUsername(), chatId);
        listener.onUpdate(update, ctx.get());
        return ResponseEntity.ok().build();
    }

    private Long extractChatId(Update update) {
        if (update.hasMessage()) return update.getMessage().getChatId();
        if (update.hasMyChatMember()) return update.getMyChatMember().getChat().getId();
        if (update.hasCallbackQuery() && update.getCallbackQuery().getMessage() != null)
            return update.getCallbackQuery().getMessage().getChatId();
        return null;
    }
}