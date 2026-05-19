package uz.zyrak.admin.subscription;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    @Query("SELECT s FROM Subscription s WHERE s.ownerId = :ownerId AND s.status = 'active'")
    Optional<Subscription> findActiveByOwnerId(@Param("ownerId") Long ownerId);

    List<Subscription> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);

    List<Subscription> findByStatusOrderByCreatedAtDesc(String status);

    @Modifying
    @Query("UPDATE Subscription s SET s.status = :status WHERE s.ownerId = :ownerId AND s.status = 'active'")
    int deactivateAllActiveForOwner(@Param("ownerId") Long ownerId, @Param("status") String status);

    @Modifying
    @Query("UPDATE Subscription s SET s.status = 'expired' " +
            "WHERE s.status = 'active' AND s.expiresAt IS NOT NULL AND s.expiresAt < :now")
    int expireAllOverdue(@Param("now") java.time.OffsetDateTime now);

    @Query(value = """
            SELECT s.plan, COUNT(*) AS cnt
            FROM subscriptions s
            WHERE s.status = 'active'
            GROUP BY s.plan
            """, nativeQuery = true)
    List<Object[]> countActivePlanDistribution();

    @Query(value = """
            SELECT COUNT(*) FROM subscriptions
            WHERE status = 'active'
              AND plan != 'FREE'
              AND expires_at IS NOT NULL
              AND expires_at BETWEEN :now AND :horizon
            """, nativeQuery = true)
    long countExpiringPaidSubscriptions(
            @Param("now") java.time.OffsetDateTime now,
            @Param("horizon") java.time.OffsetDateTime horizon);

    /**
     * Active paid subscriptions whose expires_at falls in [from, to) and whose
     * reminder slot for the given bucket has not yet been sent. FREE and ENTERPRISE
     * are excluded — neither is purchased through Payme.
     */
    @Query("""
            SELECT s FROM Subscription s
            WHERE s.status = 'active'
              AND s.plan NOT IN (uz.zyrak.admin.subscription.SubscriptionPlan.FREE,
                                 uz.zyrak.admin.subscription.SubscriptionPlan.ENTERPRISE)
              AND s.expiresAt IS NOT NULL
              AND s.expiresAt >= :from
              AND s.expiresAt <  :to
              AND ( (:bucket = 3 AND s.reminder3dSentAt IS NULL)
                 OR (:bucket = 2 AND s.reminder2dSentAt IS NULL)
                 OR (:bucket = 1 AND s.reminder1dSentAt IS NULL) )
            """)
    List<Subscription> findPendingRenewalReminders(
            @Param("from")   java.time.OffsetDateTime from,
            @Param("to")     java.time.OffsetDateTime to,
            @Param("bucket") int bucket);
}