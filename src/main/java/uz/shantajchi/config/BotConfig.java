package uz.shantajchi.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.telegram.telegrambots.meta.api.methods.updates.SetWebhook;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.gemini.GeminiKeyPool;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

@Slf4j
@Configuration
public class BotConfig {

    @Value("${bot.system-prompt-file}")
    private String systemPromptFile;

    @Value("${bot.gemini.keys}")
    private String geminiKeys;

    @Value("${bot.gemini.rpm-limit:55}")
    private int rpmLimit;

    @Value("${app.base-url}")
    private String baseUrl;

    private final TelegramClient telegramClient;
    private final StringRedisTemplate redis;

    public BotConfig(TelegramClient telegramClient, StringRedisTemplate redis) {
        this.telegramClient = telegramClient;
        this.redis = redis;
    }

    @PostConstruct
    public void registerWebhook() {
        String webhookUrl = baseUrl + "/shantajchi-webhook";
        try {
            telegramClient.execute(SetWebhook.builder()
                    .url(webhookUrl)
                    .maxConnections(40)
                    .allowedUpdates(List.of(
                            "message",
                            "callback_query",
                            "my_chat_member",
                            "chat_member"
                    ))
                    .build());
            log.info("[BotConfig] Main bot webhook registered: {}", webhookUrl);
        } catch (Exception e) {
            log.error("[BotConfig] Failed to register main bot webhook: {}", e.getMessage());
        }
    }

    @Bean(name = "systemPrompt")
    public String systemPrompt() throws IOException {
        Path path = Path.of(systemPromptFile);

        if (!Files.exists(path)) {
            throw new IllegalStateException(
                    "[BotConfig] system-prompt.txt not found at: " + path.toAbsolutePath()
            );
        }

        String prompt = Files.readString(path).strip();

        if (prompt.isBlank()) {
            throw new IllegalStateException(
                    "[BotConfig] system-prompt.txt is empty at: " + path.toAbsolutePath());
        }

        log.info("[BotConfig] Loaded system prompt ({} chars) from {}",
                prompt.length(), path.toAbsolutePath());
        return prompt;
    }

    @Bean
    public GeminiKeyPool geminiKeyPool() {
        List<String> keys = Arrays.stream(geminiKeys.split(","))
                .map(String::trim)
                .filter(k -> !k.isBlank())
                .toList();
        return new GeminiKeyPool(keys, redis, rpmLimit);
    }
}