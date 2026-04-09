package uz.zyrak.admin;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AdminUserRepository extends JpaRepository<AdminUser, Long> {

    Optional<AdminUser> findByUsernameAndActiveTrue(String username);

    Optional<AdminUser> findByIdAndActiveTrue(Long id);

    Page<AdminUser> findAllByOrderByCreatedAtDesc(Pageable pageable);

    boolean existsByUsername(String username);

    Optional<AdminUser> findByTelegramId(Long telegramId);
}