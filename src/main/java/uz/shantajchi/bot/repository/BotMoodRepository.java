package uz.shantajchi.bot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.BotMood;

import java.util.Optional;

@Repository
public interface BotMoodRepository extends JpaRepository<BotMood, Long> {

    Optional<BotMood> findByGroupGroupId(Long groupId);

    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO bot_mood (group_id, mood, energy, reason, updated_at)
            SELECT group_id, 'neutral', 60, 'Just joined the group.', NOW()
            FROM groups WHERE group_id = :groupId
            ON CONFLICT (group_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("groupId") Long groupId);
}
