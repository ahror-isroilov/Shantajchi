package uz.shantajchi.bot.repository;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.MemberQuote;

import java.util.List;

@Repository
public interface MemberQuoteRepository extends JpaRepository<MemberQuote, Long> {

    List<MemberQuote> findTop5ByGroupGroupIdAndUserIdOrderByRecordedAtDesc(
            Long groupId, Long userId);

    int countByGroupGroupIdAndUserId(Long groupId, Long userId);

    @Modifying
    @Transactional
    @Query(value = """
        DELETE FROM member_quotes
        WHERE group_id = :groupId AND user_id = :userId
          AND id NOT IN (
              SELECT id FROM member_quotes
              WHERE group_id = :groupId AND user_id = :userId
              ORDER BY recorded_at DESC
              LIMIT :keep
          )
        """, nativeQuery = true)
    void pruneOldest(@Param("groupId") Long groupId,
                     @Param("userId") Long userId,
                     @Param("keep") int keep);
}