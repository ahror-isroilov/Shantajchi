package uz.shantajchi.config;

import com.google.genai.Client;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.methods.updates.SetWebhook;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Slf4j
@Configuration
public class BotConfig {

    @Value("${bot.system-prompt-file}")
    private String systemPromptFile;

    @Value("${bot.gemini.api-key}")
    private String geminiApiKey;

    @Value("${app.base-url}")
    private String baseUrl;

    private final TelegramClient telegramClient;

    public BotConfig(TelegramClient telegramClient) {
        this.telegramClient = telegramClient;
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

    @Bean("systemPrompt")
    public String systemPrompt() throws IOException {
        Path path = Path.of(systemPromptFile);

        if (!Files.exists(path)) {
            throw new IllegalStateException(
                    "[BotConfig] system-prompt.txt not found at: " + path.toAbsolutePath()
                            + "\nMount it via docker-compose: ./docker/system-prompt.txt:/app/system-prompt.txt:ro"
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
    public Client geminiClient() {
        log.info("[BotConfig] Initialising Gemini Client");
        return Client.builder().apiKey(geminiApiKey).build();
    }
}