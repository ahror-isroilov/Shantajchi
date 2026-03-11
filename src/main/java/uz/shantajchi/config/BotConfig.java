package uz.shantajchi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class BotConfig {
    @Value("${bot.system-prompt-file}")
    private String systemPromptFile;

    @Bean
    public String systemPrompt() throws IOException {
        return Files.readString(Path.of(systemPromptFile));
    }
}
