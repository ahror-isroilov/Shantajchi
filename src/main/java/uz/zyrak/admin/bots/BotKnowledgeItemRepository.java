package uz.zyrak.admin.bots;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface BotKnowledgeItemRepository extends JpaRepository<BotKnowledgeItem, Long> {

    @Query("SELECT k FROM BotKnowledgeItem k WHERE k.registeredBotId = :botId " +
            "AND k.active = true AND (k.expiresAt IS NULL OR k.expiresAt > :now)")
    List<BotKnowledgeItem> findActiveNonExpired(@Param("botId") Long botId,
                                                @Param("now") OffsetDateTime now);

    Page<BotKnowledgeItem> findByRegisteredBotIdAndCategoryAndActiveTrue(
            Long registeredBotId, BotKnowledgeItem.KnowledgeCategory category, Pageable pageable);

    Optional<BotKnowledgeItem> findByRegisteredBotIdAndItemKey(Long registeredBotId, String itemKey);

    @Query("SELECT k.category, COUNT(k) FROM BotKnowledgeItem k " +
            "WHERE k.registeredBotId = :botId AND k.active = true " +
            "AND (k.expiresAt IS NULL OR k.expiresAt > CURRENT_TIMESTAMP) GROUP BY k.category")
    List<Object[]> countByCategory(@Param("botId") Long botId);

    @Modifying
    @Query("UPDATE BotKnowledgeItem k SET k.active = false " +
            "WHERE k.registeredBotId = :botId AND k.active = true")
    int deactivateAllForBot(@Param("botId") Long botId);

    @Modifying
    @Query("UPDATE BotKnowledgeItem k SET k.active = false " +
            "WHERE k.active = true AND k.expiresAt IS NOT NULL AND k.expiresAt < :now")
    int deactivateExpired(@Param("now") OffsetDateTime now);

    @Modifying
    @Transactional
    @Query(value = "UPDATE bot_knowledge_items SET embedding = CAST(:embedding AS vector) WHERE id = :id",
            nativeQuery = true)
    void updateEmbedding(@Param("id") Long id, @Param("embedding") String embedding);
}