package uz.zyrak.admin.bots;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RegisteredBotRepository extends JpaRepository<RegisteredBot, Long> {

    Page<RegisteredBot> findByOwnerIdAndActiveTrue(Long ownerId, Pageable pageable);
    List<RegisteredBot> findByOwnerIdAndActiveTrue(Long ownerId);
    long countByOwnerIdAndActiveTrue(Long ownerId);
    List<RegisteredBot> findByOwnerId(Long ownerId);

    Page<RegisteredBot> findAllByActiveTrue(Pageable pageable);
    List<RegisteredBot> findAllByActiveTrue();

    Optional<RegisteredBot> findByWebhookSecret(String webhookSecret);

    Optional<RegisteredBot> findByBotTokenEnc(String botTokenEnc);

    Optional<RegisteredBot> findByBotUsername(String botUsername);

    boolean existsByBotTokenEncAndActiveTrue(String botTokenEnc);

    boolean existsByBotUsernameAndActiveTrue(String botUsername);

    @Query("SELECT b FROM RegisteredBot b WHERE b.ownerId = :ownerId AND b.id = :id AND b.active = true")
    Optional<RegisteredBot> findByIdAndOwnerIdAndActiveTrue(@Param("id") Long id,
                                                            @Param("ownerId") Long ownerId);

    @Query("SELECT b FROM RegisteredBot b WHERE b.ownerId = :ownerId AND b.id = :id")
    Optional<RegisteredBot> findByIdAndOwnerIdAny(@Param("id") Long id,
                                                  @Param("ownerId") Long ownerId);

    Page<RegisteredBot> findByOwnerId(Long ownerId, Pageable pageable);

    Optional<RegisteredBot> findByIdAndOwnerId(Long id, Long ownerId);

    @Query("""
            SELECT b FROM RegisteredBot b
            WHERE b.active = true
              AND b.groupId IN (
                  SELECT a.id.groupId FROM GroupTelegramAdmin a
                  WHERE a.id.telegramUserId = :telegramUserId
              )
            """)
    List<RegisteredBot> findByGroupAdminTelegramUserId(@Param("telegramUserId") Long telegramUserId);

    @Query("""
            SELECT COUNT(b) > 0 FROM RegisteredBot b
            WHERE b.id = :botId
              AND b.active = true
              AND b.groupId IN (
                  SELECT a.id.groupId FROM GroupTelegramAdmin a
                  WHERE a.id.telegramUserId = :telegramUserId
              )
            """)
    boolean existsByIdAndGroupAdminTelegramUserId(
            @Param("botId") Long botId,
            @Param("telegramUserId") Long telegramUserId);

    @Query("SELECT b.groupId FROM RegisteredBot b WHERE b.chitChatMode = true AND b.active = true AND b.groupId IS NOT NULL")
    List<Long> findActiveChitChatGroupIds();

    @Query(value = "SELECT COUNT(*) FROM registered_bots WHERE active = true", nativeQuery = true)
    long countAllActive();

    @Query(value = "SELECT COUNT(*) FROM registered_bots WHERE active = true AND group_id IS NOT NULL", nativeQuery = true)
    long countAssigned();

    @Query(value = "SELECT COUNT(*) FROM registered_bots WHERE active = true AND onboarding_status = :status", nativeQuery = true)
    long countByOnboardingStatus(@Param("status") String status);

    @Query(value = "SELECT COUNT(*) FROM registered_bots WHERE active = true AND registered_at >= :since", nativeQuery = true)
    long countRegisteredAfter(@Param("since") java.time.OffsetDateTime since);
}