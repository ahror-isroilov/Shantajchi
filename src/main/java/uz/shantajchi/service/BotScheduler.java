package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Scheduled heartbeat that checks if the silence-waker trigger should fire.
 * <p>
 * Runs every 5 minutes — lightweight Redis read, no LLM call unless threshold met.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BotScheduler {

    private final BotTriggerService botTriggerService;

    @Value("#{'${bot.target-chat-ids}'.split(',')}")
    private List<String> targetGroupIds;

    /**
     * Silence-waker check.
     * Fires every 5 minutes but only acts when the random silence window has expired.
     * This avoids a fixed "every 4 hours" pattern while still being reliable.
     */
    @Scheduled(fixedDelayString = "${bot.scheduler.silence-check-ms:300000}")
    public void silenceWakerCheck() {
        log.debug("[BotScheduler] Silence waker heartbeat");
        botTriggerService.onScheduledSilenceCheck(targetGroupIds);
    }
}