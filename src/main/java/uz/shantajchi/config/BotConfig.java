package uz.shantajchi.config;

import com.google.genai.Client;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Slf4j
@Configuration
public class BotConfig {
    @Value("${bot.system-prompt-file}")
    private String systemPromptFile;

    @Value("${bot.gemini.api-key}")
    private String geminiApiKey;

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

    /**
     * Single shared Gemini Client bean.
     * Injected into GeminiService (main conversations) and
     * MediaPreprocessor (voice transcription + image description).
     */
    @Bean
    public Client geminiClient() {
        log.info("[BotConfig] Initialising Gemini Client");
        return Client.builder().apiKey(geminiApiKey).build();
    }
}
