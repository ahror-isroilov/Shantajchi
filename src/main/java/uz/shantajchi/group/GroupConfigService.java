package uz.shantajchi.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.group.repository.GroupConfigRepository;
import uz.shantajchi.media.MediaType;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupConfigService {

    private final GroupConfigRepository groupConfigRepository;

    /**
     * Returns true if the given MediaType is currently allowed to be sent in this group.
     * Defaults to true if no config row exists (should never happen after onBotAdded).
     */
    @Transactional(readOnly = true)
    public boolean isMediaTypeEnabled(Long groupId, MediaType type) {
        return groupConfigRepository.findByGroupGroupId(groupId)
                .map(c -> switch (type) {
                    case ST    -> Boolean.TRUE.equals(c.getMediaStickersEnabled());
                    case GIF   -> Boolean.TRUE.equals(c.getMediaGifsEnabled());
                    case VOICE -> Boolean.TRUE.equals(c.getMediaVoiceEnabled());
                })
                .orElse(true); // default: enabled
    }

    /**
     * Returns true if ALL media types are disabled for this group.
     */
    @Transactional(readOnly = true)
    public boolean isAllMediaDisabled(Long groupId) {
        return groupConfigRepository.findByGroupGroupId(groupId)
                .map(c -> !Boolean.TRUE.equals(c.getMediaStickersEnabled())
                        && !Boolean.TRUE.equals(c.getMediaGifsEnabled())
                        && !Boolean.TRUE.equals(c.getMediaVoiceEnabled()))
                .orElse(false);
    }

    /**
     * Sets the media flags. Called by OwnerIntentClassifier when Gemini
     * detects a media-settings directive.
     */
    @Transactional
    public void updateMediaSettings(Long groupId,
                                    boolean stickers, boolean gifs, boolean voice) {
        int updated = groupConfigRepository.updateMediaSettings(groupId, stickers, gifs, voice);
        if (updated == 0) {
            log.warn("[GroupConfig] updateMediaSettings found no row for group={} — config missing?", groupId);
        } else {
            log.info("[GroupConfig] group={} media settings: ST={} GIF={} VOICE={}",
                    groupId, stickers, gifs, voice);
        }
    }
}