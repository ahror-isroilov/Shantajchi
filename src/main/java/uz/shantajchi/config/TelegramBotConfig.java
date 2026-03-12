package uz.shantajchi.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.webhook.starter.SpringTelegramWebhookBot;
import uz.shantajchi.telegram.TelegramUpdateListener;

/**
 * Registers the webhook bot bean.
 * <p>
 * SpringTelegramWebhookBot is a @Data class (not an interface).
 * The starter auto-maps POST /{botPath} ? consumeUpdate() via the registered bean.
 * We don't write a @RestController — the starter handles that.
 */
@Slf4j
@Configuration
public class TelegramBotConfig {
    private final TelegramUpdateListener listener;

    @Value("${bot.telegram.token}")
    private String token;

    public TelegramBotConfig(TelegramUpdateListener listener) {
        this.listener = listener;
    }

    @Bean
    public SpringTelegramWebhookBot springWebhookBot() {
        return SpringTelegramWebhookBot.builder()
                .botPath("/shantajchi-webhook")
                .updateHandler(this::handleUpdate)
                .setWebhook(null)
                .deleteWebhook(null)
                .build();
    }

    private BotApiMethod<?> handleUpdate(Update update) {
        if (update == null) return null;
        log.info("[Bot] Update received: {}", update.getUpdateId());
        listener.onUpdate(update);
        return null;
    }
}
