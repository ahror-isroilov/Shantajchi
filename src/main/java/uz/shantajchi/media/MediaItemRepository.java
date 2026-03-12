package uz.shantajchi.media;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MediaItemRepository extends JpaRepository<MediaItem, Long> {

    /**
     * All active file IDs for a given type + group.
     * Called by MediaStore on a Redis cache miss — result is written to Redis Set.
     */
    @Query("SELECT m.fileId FROM MediaItem m WHERE m.type = :type AND m.grp = :grp AND m.active = true")
    List<String> findActiveFileIds(@Param("type") MediaType type,
                                   @Param("grp")  MediaGroup grp);

    boolean existsByFileId(String fileId);
}
