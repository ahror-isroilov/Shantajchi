package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;

import java.time.OffsetDateTime;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotMoodService {

    private final BotMoodRepository botMoodRepository;
    // GroupRepository no longer needed — BotMood.groupId IS the Telegram chat ID

    public static final String MOOD_NEUTRAL  = "neutral";
    public static final String MOOD_AMUSED   = "amused";
    public static final String MOOD_ENGAGED  = "engaged";
    public static final String MOOD_BORED    = "bored";
    public static final String MOOD_ANNOYED  = "annoyed";
    public static final String MOOD_TIRED    = "tired";

    private static final Set<String> VALID_MOODS = Set.of(
            MOOD_NEUTRAL, MOOD_AMUSED, MOOD_ENGAGED, MOOD_BORED, MOOD_ANNOYED, MOOD_TIRED
    );

    @Transactional(readOnly = true)
    public BotMood getMood(Long groupId) {
        return botMoodRepository.findByGroupId(groupId)
                .orElseGet(() -> defaultMood());
    }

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

    @Transactional
    public void updateMood(Long groupId, String mood, int energy, String reason) {
        String safeMood   = VALID_MOODS.contains(mood) ? mood : MOOD_NEUTRAL;
        int    safeEnergy = Math.max(0, Math.min(100, energy));

        BotMood entity = botMoodRepository.findByGroupId(groupId)
                .orElseGet(() -> BotMood.builder()
                        .groupId(groupId)
                        .build());

        entity.setMood(safeMood);
        entity.setEnergy((short) safeEnergy);
        entity.setReason(reason);
        entity.setUpdatedAt(OffsetDateTime.now());

        botMoodRepository.save(entity);
        log.info("[BotMood] group={} mood={} energy={} reason={}", groupId, safeMood, safeEnergy, reason);
    }

    @Transactional
    public void decayEnergy(Long groupId, int decayAmount) {
        BotMood mood     = getMood(groupId);
        int     newEnergy = Math.max(0, mood.getEnergy() - decayAmount);

        if (newEnergy <= 10
                && !mood.getMood().equals(MOOD_TIRED)
                && !mood.getMood().equals(MOOD_BORED)) {
            mood.setMood(MOOD_TIRED);
            mood.setReason("Energy drained from inactivity.");
        }

        mood.setEnergy((short) newEnergy);
        mood.setUpdatedAt(OffsetDateTime.now());
        botMoodRepository.save(mood);
    }

    private BotMood defaultMood() {
        BotMood fallback = new BotMood();
        fallback.setMood(MOOD_NEUTRAL);
        fallback.setEnergy((short) 60);
        fallback.setReason("Default state.");
        fallback.setUpdatedAt(OffsetDateTime.now());
        return fallback;
    }

    private String describeEnergy(int energy) {
        if (energy >= 80) return "very active";
        if (energy >= 60) return "normal";
        if (energy >= 40) return "a bit low";
        if (energy >= 20) return "tired";
        return "almost checked out";
    }
}