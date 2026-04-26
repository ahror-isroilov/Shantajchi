package uz.zyrak.bot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.bot.OwnerDirective;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface OwnerDirectiveRepository extends JpaRepository<OwnerDirective, Long> {

    @Query("""
        SELECT d FROM OwnerDirective d
        WHERE d.group.groupId = :groupId
          AND d.active = true
          AND (d.expiresAt IS NULL OR d.expiresAt > :now)
        ORDER BY d.issuedAt ASC
    """)
    List<OwnerDirective> findActiveByGroupId(@Param("groupId") Long groupId,
                                             @Param("now") OffsetDateTime now);

    @Query("""
        SELECT COUNT(d) FROM OwnerDirective d
        WHERE d.group.groupId IN :groupIds
          AND d.active = true
          AND (d.expiresAt IS NULL OR d.expiresAt > :now)
    """)
    long countActiveByGroupIdIn(@Param("groupIds") List<Long> groupIds,
                                @Param("now") OffsetDateTime now);

    @Modifying
    @Transactional
    @Query("""
        UPDATE OwnerDirective d
        SET d.active = false, d.revokedAt = :now
        WHERE d.group.groupId = :groupId
          AND d.active = true
    """)
    int deactivateAllByGroupId(@Param("groupId") Long groupId,
                               @Param("now") OffsetDateTime now);

    @Modifying
    @Transactional
    @Query("""
        UPDATE OwnerDirective d
        SET d.active = false, d.revokedAt = :now
        WHERE d.active = true AND d.expiresAt IS NOT NULL AND d.expiresAt <= :now
    """)
    int expireOldDirectives(@Param("now") OffsetDateTime now);
}