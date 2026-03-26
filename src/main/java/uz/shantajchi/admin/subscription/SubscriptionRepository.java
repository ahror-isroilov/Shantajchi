package uz.shantajchi.admin.subscription;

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
}