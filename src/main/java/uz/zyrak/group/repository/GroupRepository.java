package uz.zyrak.group.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import uz.zyrak.admin.dto.GroupSummaryDto;
import uz.zyrak.group.Group;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface GroupRepository extends JpaRepository<Group, Long> {

    Optional<Group> findByGroupId(Long groupId);

    Optional<Group> findByGroupIdAndActiveTrue(Long groupId);

    List<Group> findAllByActiveTrue();

    long countByActiveTrue();

    long countByOwnerIdAndActiveTrue(Long ownerId);

    @Query("SELECT g.groupId FROM Group g")
    List<Long> findAllGroupIds();

    @Query("SELECT g.groupId FROM Group g WHERE g.ownerId = :ownerId")
    List<Long> findGroupIdsByOwnerId(@Param("ownerId") Long ownerId);

    @Modifying
    @Query(value = """
            INSERT INTO groups (group_id, owner_id, title, language, active, added_at, last_active_at)
            VALUES (:groupId, :ownerId, :title, 'uz', true, NOW(), NOW())
            ON CONFLICT (group_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("groupId") Long groupId,
                       @Param("ownerId") Long ownerId,
                       @Param("title") String title);

    @Modifying
    @Query(value = """
            UPDATE groups SET active = true, title = :title, last_active_at = NOW()
            WHERE group_id = :groupId
            """, nativeQuery = true)
    void reactivate(@Param("groupId") Long groupId, @Param("title") String title);

    @Query("""
                SELECT new uz.zyrak.admin.dto.GroupSummaryDto(
                    g.groupId, g.title, g.active,
                    COUNT(DISTINCT mp),
                    bm.mood, bm.energy,
                    COUNT(DISTINCT od),
                    g.lastActiveAt,
                    g.onboardingStatus,
                    g.onboardingNotes,
                    g.lastVerifiedAt
                )
                FROM Group g
                LEFT JOIN BotMood bm ON bm.groupId = g.groupId
                LEFT JOIN MemberProfile mp ON mp.id.groupId = g.groupId
                LEFT JOIN OwnerDirective od ON od.group.groupId = g.groupId AND od.expiresAt > :now
                GROUP BY g.groupId, g.title, g.active, bm.mood, bm.energy,
                         g.lastActiveAt, g.onboardingStatus, g.onboardingNotes, g.lastVerifiedAt
            """)
    Page<GroupSummaryDto> findAllGroupSummaries(@Param("now") OffsetDateTime now, Pageable pageable);

    @Query("""
                SELECT new uz.zyrak.admin.dto.GroupSummaryDto(
                    g.groupId, g.title, g.active,
                    COUNT(DISTINCT mp),
                    bm.mood, bm.energy,
                    COUNT(DISTINCT od),
                    g.lastActiveAt,
                    g.onboardingStatus,
                    g.onboardingNotes,
                    g.lastVerifiedAt
                )
                FROM Group g
                LEFT JOIN BotMood bm ON bm.groupId = g.groupId
                LEFT JOIN MemberProfile mp ON mp.id.groupId = g.groupId
                LEFT JOIN OwnerDirective od ON od.group.groupId = g.groupId AND od.expiresAt > :now
                WHERE g.ownerId = :ownerId
                GROUP BY g.groupId, g.title, g.active, bm.mood, bm.energy,
                         g.lastActiveAt, g.onboardingStatus, g.onboardingNotes, g.lastVerifiedAt
            """)
    Page<GroupSummaryDto> findGroupSummariesByOwnerId(
            @Param("ownerId") Long ownerId,
            @Param("now") OffsetDateTime now,
            Pageable pageable);

    @Query("""
                SELECT new uz.zyrak.admin.dto.GroupSummaryDto(
                    g.groupId, g.title, g.active,
                    COUNT(DISTINCT mp),
                    bm.mood, bm.energy,
                    COUNT(DISTINCT od),
                    g.lastActiveAt,
                    g.onboardingStatus,
                    g.onboardingNotes,
                    g.lastVerifiedAt
                )
                FROM Group g
                JOIN GroupTelegramAdmin gta ON gta.id.groupId = g.groupId
                LEFT JOIN BotMood bm ON bm.groupId = g.groupId
                LEFT JOIN MemberProfile mp ON mp.id.groupId = g.groupId
                LEFT JOIN OwnerDirective od ON od.group.groupId = g.groupId AND od.expiresAt > :now
                WHERE gta.id.telegramUserId = :telegramUserId
                GROUP BY g.groupId, g.title, g.active, bm.mood, bm.energy,
                         g.lastActiveAt, g.onboardingStatus, g.onboardingNotes, g.lastVerifiedAt
            """)
    Page<GroupSummaryDto> findGroupSummariesByTelegramUserId(
            @Param("telegramUserId") Long telegramUserId,
            @Param("now") OffsetDateTime now,
            Pageable pageable);

    void deleteByGroupId(Long groupId);

    @Query(value = "SELECT COUNT(*) FROM groups WHERE added_at >= :since", nativeQuery = true)
    long countGroupsAddedAfter(@Param("since") OffsetDateTime since);

    @Query(value = "SELECT COUNT(*) FROM groups WHERE active = true AND last_active_at >= :since", nativeQuery = true)
    long countGroupsLastActiveAfter(@Param("since") OffsetDateTime since);

    @Query(value = "SELECT COUNT(*) FROM groups WHERE onboarding_status = 'blocked'", nativeQuery = true)
    long countBlockedGroups();

    @Query(value = """
            SELECT g.owner_id,
                   COUNT(DISTINCT g.group_id)                        AS group_count,
                   COUNT(DISTINCT mp.user_id)                        AS member_count,
                   MAX(g.last_active_at)                             AS last_activity
            FROM groups g
            LEFT JOIN member_profiles mp ON mp.group_id = g.group_id
            WHERE g.active = true
            GROUP BY g.owner_id
            ORDER BY last_activity DESC NULLS LAST
            LIMIT 5
            """, nativeQuery = true)
    List<Object[]> findTopOwners();
}