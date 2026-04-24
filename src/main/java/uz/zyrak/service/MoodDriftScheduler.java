package uz.zyrak.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.zyrak.admin.bots.RegisteredBotRepository;
import uz.zyrak.group.GroupService;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Periodically drifts Zyrak's mood in groups that have gone quiet.
 * A real person's mood changes over time even without interaction —
 * boredom sets in, energy drops, attitude shifts.
 *
 * Runs every 4 hours. Only affects Zyrak groups (not white-label bots).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MoodDriftScheduler {

    private final GroupService groupService;
    private final BotMoodService botMoodService;
    private final RegisteredBotRepository botRepo;

    @Scheduled(fixedDelay = 4 * 60 * 60 * 1_000L)
    public void driftIdleGroupMoods() {
        OffsetDateTime now = OffsetDateTime.now();

        // Collect all group IDs that should have mood drift:
        // 1. Active Zyrak groups
        // 2. Active chit-chat custom bot groups (deduplicated)
        Set<Long> seen = new HashSet<>();
        List<Long> allGroupIds = new ArrayList<>();

        groupService.getActiveGroupIds().forEach(id -> {
            if (seen.add(id)) allGroupIds.add(id);
        });
        botRepo.findActiveChitChatGroupIds().forEach(id -> {
            if (seen.add(id)) allGroupIds.add(id);
        });

        for (Long groupId : allGroupIds) {
            try {
                groupService.getLastActiveAt(groupId).ifPresent(lastActive -> {
                    long idleHours = java.time.Duration.between(lastActive, now).toHours();
                    if (idleHours >= 4) {
                        applyMoodDrift(groupId, idleHours);
                    }
                });
            } catch (Exception e) {
                log.warn("[MoodDrift] Failed for group={}: {}", groupId, e.getMessage());
            }
        }
    }

    private void applyMoodDrift(Long groupId, long idleHours) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        String newMood;
        int newEnergy;

        if (idleHours >= 72) {
            // 72h+ idle — reset to neutral, low energy
            newMood = BotMoodService.MOOD_NEUTRAL;
            newEnergy = rng.nextInt(25, 45);
        } else if (idleHours >= 24) {
            // 24–72h idle — strong drift toward bored or tired
            double roll = rng.nextDouble();
            if (roll < 0.45) {
                newMood = BotMoodService.MOOD_BORED;
                newEnergy = rng.nextInt(20, 40);
            } else if (roll < 0.75) {
                newMood = BotMoodService.MOOD_TIRED;
                newEnergy = rng.nextInt(15, 35);
            } else {
                newMood = BotMoodService.MOOD_NEUTRAL;
                newEnergy = rng.nextInt(30, 50);
            }
        } else {
            // 4–24h idle — gentle drift; 60% chance of any change at all
            if (rng.nextDouble() > 0.60) return;
            double roll = rng.nextDouble();
            if (roll < 0.40) {
                newMood = BotMoodService.MOOD_NEUTRAL;
                newEnergy = rng.nextInt(35, 65);
            } else if (roll < 0.70) {
                newMood = BotMoodService.MOOD_BORED;
                newEnergy = rng.nextInt(30, 55);
            } else {
                // Small chance of mood swing in any direction
                String[] options = {
                        BotMoodService.MOOD_AMUSED,
                        BotMoodService.MOOD_ANNOYED,
                        BotMoodService.MOOD_ENGAGED
                };
                newMood = options[rng.nextInt(options.length)];
                newEnergy = rng.nextInt(40, 75);
            }
        }

        botMoodService.updateMood(groupId, newMood, newEnergy,
                "Mood drifted after " + idleHours + "h of silence.");
        log.info("[MoodDrift] group={} idleHours={} → mood={} energy={}",
                groupId, idleHours, newMood, newEnergy);
    }
}