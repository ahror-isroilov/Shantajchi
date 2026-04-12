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

    Optional<AdminUser> findByIdAndActiveTrue(Long id);

    Optional<AdminUser> findByTelegramId(Long telegramId);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, Long id);

    Page<AdminUser> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Query("SELECT u FROM AdminUser u WHERE " +
            "(:q IS NULL OR LOWER(u.username) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "   OR LOWER(u.displayName) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "   OR LOWER(u.telegramName) LIKE LOWER(CONCAT('%', :q, '%'))) " +
            "AND (:role IS NULL OR u.role = :role) " +
            "AND (:active IS NULL OR u.active = :active) " +
            "ORDER BY u.createdAt DESC")
    Page<AdminUser> search(
            @Param("q") String q,
            @Param("role") AdminRole role,
            @Param("active") Boolean active,
            Pageable pageable);

    List<AdminUser> findByScheduledDeleteAtBefore(OffsetDateTime cutoff);
}