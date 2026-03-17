package uz.shantajchi.admin;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AdminUserRepository extends JpaRepository<AdminUser, Long> {

    Optional<AdminUser> findByUsernameAndActiveTrue(String username);

    Optional<AdminUser> findByIdAndActiveTrue(Long id);

    List<AdminUser> findAllByOrderByCreatedAtDesc();

    boolean existsByUsername(String username);
}
