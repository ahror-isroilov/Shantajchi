package uz.shantajchi.admin.bots;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BotGroupAssignmentRepository extends JpaRepository<BotGroupAssignment, Long> {

    List<BotGroupAssignment> findByRegisteredBotIdAndActiveTrue(Long registeredBotId);
    List<BotGroupAssignment> findByRegisteredBotId(Long registeredBotId);

    Optional<BotGroupAssignment> findByRegisteredBotIdAndGroupIdAndActiveTrue(
            Long registeredBotId, Long groupId);

    boolean existsByRegisteredBotIdAndGroupIdAndActiveTrue(Long registeredBotId, Long groupId);

    /**
     * All assignments for a given Telegram group (across all bots).
     */
    List<BotGroupAssignment> findByGroupIdAndActiveTrue(Long groupId);

    /**
     * Assignments that haven't been verified yet or have issues — for dashboard alerts.
     */
    @Query("""
                SELECT a FROM BotGroupAssignment a
                WHERE a.registeredBot.id = :botId
                  AND a.active = true
                  AND a.onboardingStatus IN ('pending','warning','blocked')
                ORDER BY a.addedAt DESC
            """)
    List<BotGroupAssignment> findUnhealthyByBotId(@Param("botId") Long botId);

    @Query("""
                SELECT COUNT(a) FROM BotGroupAssignment a
                WHERE a.registeredBot.ownerId = :ownerId
                  AND a.active = true
            """)
    int countActiveGroupsByOwnerId(@Param("ownerId") Long ownerId);

    @Query("""
                SELECT COUNT(a) FROM BotGroupAssignment a
                WHERE a.registeredBot.ownerId = :ownerId
                  AND a.active = true
            """)
    int countUnhealthyGroupsByOwnerId(@Param("ownerId") Long ownerId);
}
