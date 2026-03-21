package uz.shantajchi.admin.bots;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BotKnowledgeItemRepository extends JpaRepository<BotKnowledgeItem, Long> {

    List<BotKnowledgeItem> findByRegisteredBotIdAndActiveTrue(Long registeredBotId);

    List<BotKnowledgeItem> findByRegisteredBotIdAndCategoryAndActiveTrue(
            Long registeredBotId, BotKnowledgeItem.KnowledgeCategory category);

    Optional<BotKnowledgeItem> findByRegisteredBotIdAndItemKey(Long registeredBotId, String itemKey);

    @Modifying
    @Query("UPDATE BotKnowledgeItem k SET k.active = false " +
            "WHERE k.registeredBotId = :botId AND k.active = true")
    int deactivateAllForBot(@Param("botId") Long botId);
}