package uz.zyrak.admin.bots;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface BotInteractionRepository extends JpaRepository<BotInteraction, Long> {

    // Unanswered / low-confidence
    @Query("SELECT i FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId " +
            "AND (i.wasAnswered = false OR i.confidence = 'LOW') " +
            "AND i.occurredAt >= :since " +
            "ORDER BY i.occurredAt DESC")
    Page<BotInteraction> findUnanswered(
            @Param("botId") Long botId,
            @Param("since") OffsetDateTime since,
            Pageable pageable);

    // Top questions
    @Query("SELECT i FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId " +
            "AND i.intent = 'QUESTION' " +
            "AND i.occurredAt >= :since " +
            "ORDER BY i.occurredAt DESC")
    List<BotInteraction> findQuestions(
            @Param("botId") Long botId,
            @Param("since") OffsetDateTime since);

    // Handoff queue
    @Query("SELECT i FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId " +
            "AND i.needsHandoff = true " +
            "AND i.occurredAt >= :since " +
            "ORDER BY i.occurredAt DESC")
    Page<BotInteraction> findHandoffQueue(
            @Param("botId") Long botId,
            @Param("since") OffsetDateTime since,
            Pageable pageable);

    // Sentiment by day
    @Query(value = """
            SELECT DATE_TRUNC('day', occurred_at) AS day,
                   sentiment,
                   COUNT(*) AS cnt
            FROM bot_interactions
            WHERE registered_bot_id = :botId
              AND occurred_at >= :since
            GROUP BY 1, 2
            ORDER BY 1
            """, nativeQuery = true)
    List<Object[]> sentimentByDay(
            @Param("botId") Long botId,
            @Param("since") OffsetDateTime since);

    // Summary counts
    @Query("SELECT COUNT(i) FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId AND i.occurredAt >= :since")
    long countTotal(@Param("botId") Long botId, @Param("since") OffsetDateTime since);

    @Query("SELECT COUNT(i) FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId " +
            "AND (i.wasAnswered = false OR i.confidence = 'LOW') " +
            "AND i.occurredAt >= :since")
    long countUnanswered(@Param("botId") Long botId, @Param("since") OffsetDateTime since);

    @Query("SELECT COUNT(i) FROM BotInteraction i " +
            "WHERE i.registeredBotId = :botId " +
            "AND i.needsHandoff = true " +
            "AND i.occurredAt >= :since")
    long countPendingHandoff(@Param("botId") Long botId, @Param("since") OffsetDateTime since);

    @Query(value = "SELECT COUNT(*) FROM bot_interactions WHERE occurred_at >= :since", nativeQuery = true)
    long countAllSince(@Param("since") OffsetDateTime since);

    @Query(value = "SELECT COUNT(*) FROM bot_interactions WHERE occurred_at >= :since AND was_answered = true", nativeQuery = true)
    long countAnsweredSince(@Param("since") OffsetDateTime since);

    @Query(value = "SELECT COUNT(*) FROM bot_interactions WHERE occurred_at >= :since AND needs_handoff = true", nativeQuery = true)
    long countHandoffSince(@Param("since") OffsetDateTime since);

    @Query(value = """
            SELECT intent, COUNT(*) AS cnt
            FROM bot_interactions
            WHERE occurred_at >= :since
            GROUP BY intent
            """, nativeQuery = true)
    List<Object[]> countByIntentSince(@Param("since") OffsetDateTime since);
}