package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotMoodService {
    private final BotMoodRepository botMoodRepository;
    private final GroupRepository groupRepository;

    public static final String MOOD_NEUTRAL = "neutral";
    public static final String MOOD_AMUSED = "amused";
    public static final String MOOD_ENGAGED = "engaged";
    public static final String MOOD_BORED = "bored";
    public static final String MOOD_ANNOYED = "annoyed";
    public static final String MOOD_TIRED = "tired";

    private static final java.util.Set<String> VALID_MOODS = java.util.Set.of(
            MOOD_NEUTRAL, MOOD_AMUSED, MOOD_ENGAGED, MOOD_BORED, MOOD_ANNOYED, MOOD_TIRED
    );

    /**
     * Returns current mood for a group.
     * Falls back to a safe default if the row somehow doesn't exist yet.
     */
    @Transactional(readOnly = true)
    public BotMood getMood(Long groupId) {
        return botMoodRepository.findById(groupId)
                .orElseGet(() -> defaultMood(groupId));
    }

    /**
     * Formats the current mood as a prompt injection block for ContextAssemblyService.
     * <p>
     * Example output:
     * [BOT CURRENT STATE]
     * Mood: bored
     * Energy: 25/100
     * Note: Chat has been quiet for hours, nothing interesting happening.
     * [END BOT STATE]
     */
    @Transactional(readOnly = true)
    public String buildMoodBlock(Long groupId) {
        BotMood mood = getMood(groupId);

        String energyDescription = describeEnergy(mood.getEnergy());
        String reasonLine = (mood.getReason() != null && !mood.getReason().isBlank())
                ? "\nNote: " + mood.getReason()
                : "";

        return """
                [BOT CURRENT STATE]
                Mood: %s
                Energy: %d/100 (%s)%s
                [END BOT STATE]
                """.formatted(mood.getMood(), mood.getEnergy(), energyDescription, reasonLine);
    }

    /**
     * Updates the bot mood for a group.
     * Validates mood string — falls back to neutral if invalid.
     *
     * @param groupId  Telegram group ID
     * @param mood     one of: neutral amused engaged bored annoyed tired
     * @param energy   0-100
     * @param reason   short explanation of why mood changed
     */
    @Transactional
    public void updateMood(Long groupId, String mood, int energy, String reason) {
        String safeMood = VALID_MOODS.contains(mood) ? mood : MOOD_NEUTRAL;
        int safeEnergy  = Math.max(0, Math.min(100, energy));

        BotMood entity = botMoodRepository.findById(groupId)
                .orElseGet(() -> {
                    Group group = groupRepository.getReferenceById(groupId);
                    return BotMood.builder()
                            .groupId(groupId)
                            .group(group)
                            .build();
                });

        entity.setMood(safeMood);
        entity.setEnergy((short) safeEnergy);
        entity.setReason(reason);
        entity.setUpdatedAt(OffsetDateTime.now());

        botMoodRepository.save(entity);
        log.info("[BotMood] group={} mood={} energy={} reason={}",
                groupId, safeMood, safeEnergy, reason);
    }

    /**
     * Decays energy slightly over time — called by MoodUpdateService
     * even when there's nothing interesting to update mood for.
     * Prevents the bot from staying permanently high-energy.
     */
    @Transactional
    public void decayEnergy(Long groupId, int decayAmount) {
        BotMood mood = getMood(groupId);
        int newEnergy = Math.max(0, mood.getEnergy() - decayAmount);

        if (newEnergy <= 10 && !mood.getMood().equals(MOOD_TIRED) && !mood.getMood().equals(MOOD_BORED)) {
            mood.setMood(MOOD_TIRED);
            mood.setReason("Energy drained from inactivity.");
        }

        mood.setEnergy((short) newEnergy);
        mood.setUpdatedAt(OffsetDateTime.now());
        botMoodRepository.save(mood);
    }

    private BotMood defaultMood(Long groupId) {
        Group group = groupRepository.getReferenceById(groupId);
        return BotMood.builder()
                .groupId(groupId)
                .group(group)
                .mood(MOOD_NEUTRAL)
                .energy((short) 60)
                .reason("Default state.")
                .updatedAt(OffsetDateTime.now())
                .build();
    }

    private String describeEnergy(int energy) {
        if (energy >= 80) return "very active";
        if (energy >= 60) return "normal";
        if (energy >= 40) return "a bit low";
        if (energy >= 20) return "tired";
        return "almost checked out";
    }

}
