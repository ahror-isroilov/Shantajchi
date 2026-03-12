package uz.shantajchi.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.meta.api.objects.Update;

@Slf4j
@RestController
@RequiredArgsConstructor
public class WebhookController {

    private final TelegramUpdateListener listener;

    @PostMapping("/shantajchi-webhook")
    public ResponseEntity<Void> onUpdate(@RequestBody Update update) {
        if (update == null) return ResponseEntity.ok().build();
        log.debug("[Webhook] Update #{}", update.getUpdateId());
        listener.onUpdate(update);
        return ResponseEntity.ok().build();
    }
}
