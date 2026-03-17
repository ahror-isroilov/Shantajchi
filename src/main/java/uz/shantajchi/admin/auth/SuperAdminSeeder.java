package uz.shantajchi.admin.auth;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import uz.shantajchi.admin.AdminRole;
import uz.shantajchi.admin.AdminUser;
import uz.shantajchi.admin.AdminUserRepository;

/**
 * Seeds the initial SUPER_ADMIN account on first startup if no admin users exist.
 * <p>
 * Credentials are read from application properties so they can be set via
 * environment variables and never hard-coded:
 * <p>
 * admin.super.username=admin          (default: "admin")
 * admin.super.password=change_me_now  (REQUIRED — set this in .env)
 * <p>
 * If an account with that username already exists, this runner does nothing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SuperAdminSeeder implements CommandLineRunner {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${admin.super.username:admin}")
    private String superAdminUsername;

    @Value("${admin.super.password}")
    private String superAdminPassword;

    @Override
    public void run(String... args) {
        if (adminUserRepository.existsByUsername(superAdminUsername)) {
            log.info("[SuperAdminSeeder] SUPER_ADMIN '{}' already exists — skipping seed.",
                    superAdminUsername);
            return;
        }

        AdminUser superAdmin = AdminUser.builder()
                .username(superAdminUsername)
                .passwordHash(passwordEncoder.encode(superAdminPassword))
                .role(AdminRole.SUPER_ADMIN)
                .ownerId(null)
                .active(true)
                .build();

        adminUserRepository.save(superAdmin);
        log.warn("[SuperAdminSeeder] Created initial SUPER_ADMIN '{}'. " +
                "Change this password immediately via the admin users API.", superAdminUsername);
    }
}
