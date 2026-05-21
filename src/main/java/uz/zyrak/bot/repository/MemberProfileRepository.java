package uz.zyrak.bot.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.MemberProfileId;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface MemberProfileRepository extends JpaRepository<MemberProfile, Long> {
    @Query(value = "SELECT * FROM member_profiles WHERE group_id = :groupId ORDER BY RANDOM() LIMIT 25", nativeQuery = true)
    List<MemberProfile> findRandom25ByGroupId(@Param("groupId") Long groupId);

    List<MemberProfile> findByIdGroupId(Long groupId);
    Page<MemberProfile> findByIdGroupId(Long groupId, Pageable pageable);

    Optional<MemberProfile> findById(MemberProfileId id);

    Optional<MemberProfile> findByIdGroupIdAndUsername(Long groupId, String username);

    long countByIdGroupId(Long groupId);

    @Query("SELECT COUNT(mp) FROM MemberProfile mp WHERE mp.id.groupId IN :groupIds")
    long countByGroupIdIn(@Param("groupIds") List<Long> groupIds);

    /**
     * Atomic upsert — safe against concurrent inserts from parallel webhook threads.
     * Uses ON CONFLICT DO UPDATE so two threads racing on the same (group_id, user_id)
     * will never both succeed with an INSERT.
     */
    @Modifying
    @Query(value = """
            INSERT INTO member_profiles (group_id, user_id, name, username, traits, last_updated)
            VALUES (:groupId, :userId, :name, :username, :traits, :lastUpdated)
            ON CONFLICT (group_id, user_id) DO UPDATE SET
                name         = COALESCE(NULLIF(EXCLUDED.name, ''), member_profiles.name),
                username     = COALESCE(NULLIF(EXCLUDED.username, ''), member_profiles.username),
                traits       = COALESCE(NULLIF(EXCLUDED.traits, ''), member_profiles.traits),
                last_updated = EXCLUDED.last_updated
            """, nativeQuery = true)
    void upsert(
            @Param("groupId")     Long groupId,
            @Param("userId")      Long userId,
            @Param("name")        String name,
            @Param("username")    String username,
            @Param("traits")      String traits,
            @Param("lastUpdated") OffsetDateTime lastUpdated
    );

    @Modifying
    @Query("DELETE FROM MemberProfile mp WHERE mp.id.groupId = :groupId AND mp.id.userId = :userId")
    void deleteByGroupAndUser(@Param("groupId") Long groupId, @Param("userId") Long userId);
}