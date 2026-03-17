package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import uz.shantajchi.bot.OwnerDirective;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
import uz.shantajchi.media.MediaType;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Reads active owner directives and returns which MediaTypes are currently
 * disabled for a group.
 *
 * Results are cached in Redis for 60 seconds to avoid hitting the DB on
 * every single message. Cache is invalidated by OwnerDirectiveService
 * whenever a directive is saved, revoked, or expired.
 *
 * Recognized directive keywords (case-insensitive, partial match):
 *   ST    disabled: "no sticker", "sticker yuborma", "no stickers", "disable sticker"
 *   GIF   disabled: "no gif", "gif yuborma", "disable gif"
 *   VOICE disabled: "no voice", "voice yuborma", "ovoz yuborma", "disable voice"
 *   ALL   disabled: "no media", "media yuborma", "media yuborme", "disable media",
 *                   "mediasiz", "faqat matn", "only text"
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaFilterService {

    private final OwnerDirectiveRepository directiveRepository;
    private final StringRedisTemplate      redis;

    private static final Duration CACHE_TTL    = Duration.ofSeconds(60);
    private static final String   KEY_PREFIX   = "bot:media_filter:";

    // Keywords that disable each type — checked against directive text (lowercase)
    private static final List<String> ST_DISABLE_KEYWORDS = List.of(
            "no sticker", "sticker yuborma", "sticker yuborme",
            "disable sticker", "stickerñèç", "stickersiz"
    );
    private static final List<String> GIF_DISABLE_KEYWORDS = List.of(
            "no gif", "gif yuborma", "gif yuborme", "disable gif"
    );
    private static final List<String> VOICE_DISABLE_KEYWORDS = List.of(
            "no voice", "voice yuborma", "voice yuborme",
            "ovoz yuborma", "ovoz yuborme", "disable voice"
    );
    private static final List<String> ALL_DISABLE_KEYWORDS = List.of(
            "no media", "media yuborma", "media yuborme",
            "disable media", "mediasiz", "faqat matn", "only text",
            "hech qanday media", "media yo'q", "media yoq"
    );

    /**
     * Returns the set of MediaTypes currently disabled for this group.
     * Empty set = no restrictions.
     */
    public Set<MediaType> getDisabledTypes(Long groupId) {
        // 1. Try Redis cache
        String cached = redis.opsForValue().get(KEY_PREFIX + groupId);
        if (cached != null) {
            return deserialize(cached);
        }

        // 2. Read from DB
        Set<MediaType> disabled = computeFromDirectives(groupId);

        // 3. Cache result (even empty set — prevents repeated DB hits)
        redis.opsForValue().set(KEY_PREFIX + groupId, serialize(disabled), CACHE_TTL);

        return disabled;
    }

    /**
     * Call this whenever directives change for a group so the next
     * getDisabledTypes() call re-reads from DB.
     */
    public void invalidate(Long groupId) {
        redis.delete(KEY_PREFIX + groupId);
        log.debug("[MediaFilter] Cache invalidated for group={}", groupId);
    }

    /**
     * Convenience: returns true if the given type is currently disabled.
     */
    public boolean isDisabled(Long groupId, MediaType type) {
        return getDisabledTypes(groupId).contains(type);
    }

    /**
     * Convenience: returns true if ALL media types are disabled.
     */
    public boolean isAllDisabled(Long groupId) {
        Set<MediaType> disabled = getDisabledTypes(groupId);
        return disabled.containsAll(EnumSet.allOf(MediaType.class));
    }

    // ?? Internal ??????????????????????????????????????????????????????????????

    private Set<MediaType> computeFromDirectives(Long groupId) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());

        if (active.isEmpty()) return EnumSet.noneOf(MediaType.class);

        Set<MediaType> disabled = EnumSet.noneOf(MediaType.class);

        for (OwnerDirective d : active) {
            String text = d.getDirective().toLowerCase();

            boolean disableAll = ALL_DISABLE_KEYWORDS.stream().anyMatch(text::contains);
            if (disableAll) {
                log.debug("[MediaFilter] All media disabled for group={} by directive: {}", groupId, d.getDirective());
                return EnumSet.allOf(MediaType.class);
            }

            if (ST_DISABLE_KEYWORDS.stream().anyMatch(text::contains)) {
                disabled.add(MediaType.ST);
                log.debug("[MediaFilter] ST disabled for group={}", groupId);
            }
            if (GIF_DISABLE_KEYWORDS.stream().anyMatch(text::contains)) {
                disabled.add(MediaType.GIF);
                log.debug("[MediaFilter] GIF disabled for group={}", groupId);
            }
            if (VOICE_DISABLE_KEYWORDS.stream().anyMatch(text::contains)) {
                disabled.add(MediaType.VOICE);
                log.debug("[MediaFilter] VOICE disabled for group={}", groupId);
            }
        }

        return disabled;
    }

    // Serialize as comma-separated type names, or "NONE" for empty set
    private String serialize(Set<MediaType> types) {
        if (types.isEmpty()) return "NONE";
        StringBuilder sb = new StringBuilder();
        for (MediaType t : types) {
            if (!sb.isEmpty()) sb.append(",");
            sb.append(t.name());
        }
        return sb.toString();
    }

    private Set<MediaType> deserialize(String s) {
        if ("NONE".equals(s)) return EnumSet.noneOf(MediaType.class);
        Set<MediaType> result = EnumSet.noneOf(MediaType.class);
        for (String part : s.split(",")) {
            try { result.add(MediaType.valueOf(part.trim())); }
            catch (IllegalArgumentException ignored) {}
        }
        return result;
    }
}