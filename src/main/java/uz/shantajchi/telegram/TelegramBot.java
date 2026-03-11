package uz.shantajchi.telegram;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.bots.TelegramWebhookBot;
import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.objects.Update;

@Slf4j
@Component
@RestController
@RequestMapping("/shantajchi-webhook")
public class TelegramBot extends TelegramWebhookBot {
    private final TelegramUpdateListener listener;
    @Value("${bot.telegram.username}")
    private String username;
    @Value("${bot.telegram.token}")
    private String token;

    public TelegramBot(TelegramUpdateListener listener) {
        this.listener = listener;
    }

    @Override
    public String getBotToken() {
        return this.token;
    }

    @Override
    @PostMapping
    public BotApiMethod<?> onWebhookUpdateReceived(@RequestBody Update update) {
        log.info("Update received: {}", update.getUpdateId());
        listener.onUpdate(update);
        return null;
    }

    @Override
    public String getBotPath() {
        return "/shantajchi-webhook";
    }

    @Override
    public String getBotUsername() {
        return this.username;
    }
}
