package uz.shantajchi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.generics.TelegramClient;

/**
 * Exposes OkHttpTelegramClient as a bean.
 * BotResponseService, MediaSenderService, and ReactionService all inject it.
 * Replaces the old AbsSender injection pattern from v6.
 */
@Configuration
public class TelegramClientConfig {
    @Bean
    public TelegramClient telegramClient(@Value("${bot.telegram.token}") String token) {
        return new OkHttpTelegramClient(token);
    }
}
