package uz.zyrak.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface AdminUserRepository extends JpaRepository<AdminUser, Long> {

    Optional<AdminUser> findByUsernameAndActiveTrue(String username);

    Optional<AdminUser> findByUsername(String username);

    Optional<AdminUser> findByIdAndActiveTrue(Long id);

    Optional<AdminUser> findByTelegramId(Long telegramId);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, Long id);

    Page<AdminUser> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Query(value =
            "SELECT * FROM admin_users u WHERE " +
                    "(:q IS NULL OR " +
                    "   LOWER(u.username) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%')) OR " +
                    "   LOWER(COALESCE(u.display_name, '')) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%')) OR " +
                    "   LOWER(COALESCE(u.telegram_name, '')) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%'))) " +
                    "AND (CAST(:role AS text) IS NULL OR u.role = CAST(:role AS text)) " +
                    "AND (:active IS NULL OR u.active = :active) " +
                    "ORDER BY u.created_at DESC",
            countQuery =
                    "SELECT COUNT(*) FROM admin_users u WHERE " +
                            "(:q IS NULL OR " +
                            "   LOWER(u.username) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%')) OR " +
                            "   LOWER(COALESCE(u.display_name, '')) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%')) OR " +
                            "   LOWER(COALESCE(u.telegram_name, '')) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%'))) " +
                            "AND (CAST(:role AS text) IS NULL OR u.role = CAST(:role AS text)) " +
                            "AND (:active IS NULL OR u.active = :active)",
            nativeQuery = true)
    Page<AdminUser> search(
            @Param("q") String q,
            @Param("role") String role,
            @Param("active") Boolean active,
            Pageable pageable);

    List<AdminUser> findByScheduledDeleteAtBefore(OffsetDateTime cutoff);

    @Query("SELECT COUNT(u) FROM AdminUser u WHERE u.role = 'OWNER' AND u.active = true")
    long countActiveOwners();

    @Query("SELECT COUNT(u) FROM AdminUser u WHERE u.role = 'OWNER' AND u.active = true AND u.createdAt >= :since")
    long countActiveOwnersCreatedAfter(@Param("since") OffsetDateTime since);

    @Query("SELECT COUNT(u) FROM AdminUser u WHERE u.role = 'OWNER' AND u.active = true AND u.telegramId IS NOT NULL")
    long countTelegramOwners();

    @Query("SELECT COUNT(u) FROM AdminUser u WHERE u.role = 'OWNER' AND u.active = true AND u.passwordHash IS NOT NULL")
    long countClassicOwners();
}