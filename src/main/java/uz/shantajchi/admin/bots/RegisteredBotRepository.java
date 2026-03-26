package uz.shantajchi.admin.bots;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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
}