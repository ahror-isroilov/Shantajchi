package uz.zyrak.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.bot.BotMood;
import uz.zyrak.bot.repository.BotMoodRepository;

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
        String voiceLine = moodToInternalVoice(mood.getMood(), mood.getEnergy(), mood.getReason());
        return "[HOW YOU FEEL RIGHT NOW]\n" + voiceLine + "\n[END]";    }

    private String moodToInternalVoice(String moodStr, int energy, String reason) {
        String context = (reason != null && !reason.isBlank()) ? " " + reason.trim() : "";

        return switch (moodStr) {
            case MOOD_AMUSED -> energy >= 70
                    ? "Chat's actually entertaining right now. Do they even realize it? Funny." + context
                    : "Something landed. Slightly amused.";
            case MOOD_ENGAGED -> energy >= 70
                    ? "Actually want to talk right now. Topic's interesting, people are too." + context
                    : "Interested, but not jumping at everything.";
            case MOOD_BORED -> energy <= 30
                    ? "Bored. Same thing, same thing. Could reply, could not." + context
                    : "Slightly bored but not completely checked out.";
            case MOOD_ANNOYED -> energy <= 40
                    ? "This chat is getting on my nerves a bit. You know the type of conversation. Yeah." + context
                    : "Mildly irritated but keeping it together.";
            case MOOD_TIRED -> energy <= 25
                    ? "Tired. Late. Eyes heavy." + context
                    : "A bit worn out. Not writing much right now.";
            default -> energy >= 70
                    ? "Normal. Nothing much happening." + context
                    : energy <= 30
                      ? "Slightly low. Something interesting would be good right now."
                      : "Regular state.";
        };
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


}