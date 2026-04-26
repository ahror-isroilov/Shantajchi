package uz.zyrak.media;


import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MediaItemRepository extends JpaRepository<MediaItem, Long> {

    /**
     * All active file IDs for a given type + group.
     * Called by MediaStore on a Redis cache miss — result is written to Redis Set.
     */
    @Query("SELECT m.fileId FROM MediaItem m WHERE m.type = :type AND m.grp = :grp AND m.active = true")
    List<String> findActiveFileIds(@Param("type") MediaType type,
                                   @Param("grp")  MediaGroup grp);

    boolean existsByFileId(String fileId);

    Optional<MediaItem> findByFileId(String fileId);

    @Query("""
            SELECT m FROM MediaItem m
            WHERE (:type IS NULL OR m.type = :type)
              AND (:grp IS NULL OR m.grp = :grp)
              AND (:active IS NULL OR m.active = :active)
            ORDER BY m.addedAt DESC
            """)
    Page<MediaItem> findFiltered(
            @Param("type")   MediaType type,
            @Param("grp")    MediaGroup grp,
            @Param("active") Boolean active,
            Pageable pageable
    );
}