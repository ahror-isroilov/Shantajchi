package uz.shantajchi.media;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Single access point for all media file IDs.
 *
 * Hot path  : Redis Set  media:{TYPE}:{group}  → randomMember()
 * Cold path : DB query → populate Redis → randomMember()
 *
 * TTL is intentionally absent — sets are invalidated explicitly on writes
 * so the cache stays consistent without expiry churn.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaStore {
    private final MediaItemRepository repo;
    private final StringRedisTemplate redis;

    private static final String KEY_PREFIX = "media:";

    /**
     * Returns a random file ID for the given type + group, or null if none exist.
     */
    public String randomFileId(MediaType type, MediaGroup group) {
        String key = key(type, group);

        // 1. Try Redis first
        String fileId = redis.opsForSet().randomMember(key);
        if (fileId != null) {
            log.debug("[MediaStore] Cache hit  {}:{}", type, group);
            return fileId;
        }

        // 2. Cache miss — load from DB
        List<String> fileIds = repo.findActiveFileIds(type, group);
        if (fileIds.isEmpty()) {
            log.warn("[MediaStore] No active media for {}:{}", type, group);
            return null;
        }

        redis.opsForSet().add(key, fileIds.toArray(new String[0]));
        log.debug("[MediaStore] Cache miss {}:{} — loaded {} items", type, group, fileIds.size());

        return redis.opsForSet().randomMember(key);
    }

    /**
     * Adds a new media item to DB and invalidates the Redis cache for that group.
     * Returns false if the file ID already exists.
     */
    public boolean add(MediaType type, MediaGroup group, String fileId, String description) {
        if (repo.existsByFileId(fileId)) {
            log.warn("[MediaStore] Duplicate fileId skipped: {}", fileId);
            return false;
        }
        repo.save(MediaItem.builder()
                .type(type)
                .grp(group)
                .fileId(fileId)
                .description(description)
                .build());
        invalidate(type, group);
        log.info("[MediaStore] Added {}:{} → {}", type, group, fileId);
        return true;
    }

    /**
     * Soft-deletes a media item by file ID and invalidates its Redis cache entry.
     */
    public boolean deactivate(String fileId) {
        return repo.findAll().stream()
                .filter(m -> m.getFileId().equals(fileId))
                .findFirst()
                .map(m -> {
                    m.setActive(false);
                    repo.save(m);
                    invalidate(m.getType(), m.getGrp());
                    log.info("[MediaStore] Deactivated fileId: {}", fileId);
                    return true;
                })
                .orElse(false);
    }

    /** Drops the Redis cache for a type+group so the next read reloads from DB. */
    public void invalidate(MediaType type, MediaGroup group) {
        redis.delete(key(type, group));
        log.debug("[MediaStore] Invalidated cache for {}:{}", type, group);
    }

    /** Lists all groups that have at least one entry in Redis (diagnostic use). */
    public Set<String> cachedKeys() {
        return redis.keys(KEY_PREFIX + "*");
    }

    private String key(MediaType type, MediaGroup group) {
        return KEY_PREFIX + type.name() + ":" + group.name();
    }
}
