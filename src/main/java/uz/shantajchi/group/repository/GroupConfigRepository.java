package uz.shantajchi.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.group.GroupConfig;

import java.util.Optional;

@Repository
public interface GroupConfigRepository extends JpaRepository<GroupConfig, Long> {

    Optional<GroupConfig> findByGroupGroupId(Long groupId);

    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO group_config (group_id, bot_name, base_mood, response_rate, updated_at)
            SELECT group_id, 'Shantajchi', 'neutral', 50, NOW()
            FROM groups WHERE group_id = :groupId
            ON CONFLICT (group_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("groupId") Long groupId);

    @Modifying
    @Transactional
    @Query("""
            UPDATE GroupConfig c SET
                c.mediaStickersEnabled = :stickers,
                c.mediaGifsEnabled     = :gifs,
                c.mediaVoiceEnabled    = :voice,
                c.updatedAt            = CURRENT_TIMESTAMP
            WHERE c.group.groupId = :groupId
            """)
    int updateMediaSettings(@Param("groupId")  Long    groupId,
                            @Param("stickers") boolean stickers,
                            @Param("gifs")     boolean gifs,
                            @Param("voice")    boolean voice);
}
