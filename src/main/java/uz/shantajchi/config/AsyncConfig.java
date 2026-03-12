package uz.shantajchi.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Async executor for background jobs: MoodUpdateService, KnowledgeUpdateService.
 * These must never block the Telegram message processing thread.
 */
@Configuration
@EnableAsync
public class AsyncConfig {
    @Bean(name = "botBackgroundExecutor")
    public Executor botBackgroundExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
