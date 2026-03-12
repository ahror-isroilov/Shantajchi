package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.shantajchi.group.GroupService;

/**
 * Scheduled heartbeat for the silence-waker.
 * <p>
 * Changes from old version:
 * - Removed BotTriggerService dependency (deleted)
 * - Removed hardcoded `bot.target-chat-ids` config вЂ” active groups come from DB via GroupService
 * - Calls DecisionEngine.onSilenceCheck() per active group
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BotScheduler {

    private final GroupService groupService;
    private final DecisionEngine decisionEngine;

    @Scheduled(fixedDelayString = "${bot.scheduler.silence-check-ms:300000}")
    public void silenceWakerCheck() {
        log.debug("[BotScheduler] Silence waker heartbeat");

        groupService.getActiveGroupIds().forEach(groupId -> {
            String chatId = String.valueOf(groupId);
            decisionEngine.onSilenceCheck(groupId, chatId);
        });
    }
}
