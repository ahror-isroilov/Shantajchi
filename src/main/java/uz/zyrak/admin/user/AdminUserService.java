package uz.zyrak.admin.user;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.AdminUser;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.dto.AdminDtos;
import uz.zyrak.admin.subscription.SubscriptionService;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private static final int DELETION_GRACE_DAYS = 7;

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final SubscriptionService subscriptionService;

    @Transactional(readOnly = true)
    public Page<AdminDtos.AdminUserDto> listAll(Integer page, Integer size,
                                                String q, AdminRole role, Boolean active) {
        return adminUserRepository.search(
                        q != null && q.isBlank() ? null : q,
                        role, active,
                        PageRequest.of(page, size))
                .map(this::toDto);
    }

    @Transactional(readOnly = true)
    public AdminDtos.AdminUserDto getById(Long id) {
        return toDto(requireUser(id));
    }

    @Transactional
    public AdminDtos.AdminUserDto create(AdminDtos.CreateAdminUserRequest req) {
        if (adminUserRepository.existsByUsername(req.username())) {
            throw new IllegalStateException("Username already taken: " + req.username());
        }
        if (req.role() == AdminRole.OWNER && req.ownerId() == null) {
            throw new IllegalArgumentException("ownerId is required when role is OWNER.");
        }

        AdminUser user = AdminUser.builder()
                .username(req.username())
                .passwordHash(passwordEncoder.encode(req.password()))
                .role(req.role())
                .ownerId(req.role() == AdminRole.SUPER_ADMIN ? null : req.ownerId())
                .active(true)
                .build();

        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Created id={} username={} role={} ownerId={}",
                saved.getId(), saved.getUsername(), saved.getRole(), saved.getOwnerId());
        return toDto(saved);
    }

    @Transactional
    public AdminDtos.AdminUserDto update(Long id, AdminDtos.UpdateAdminUserRequest req) {
        AdminUser user = requireUser(id);

        if (req.username() != null && !req.username().isBlank()
                && !req.username().equals(user.getUsername())) {
            if (adminUserRepository.existsByUsernameAndIdNot(req.username(), id)) {
                throw new IllegalStateException("Username already taken: " + req.username());
            }
            user.setUsername(req.username());
        }

        if (req.displayName() != null) {
            user.setDisplayName(req.displayName().isBlank() ? null : req.displayName());
        }

        if (req.role() != null) {
            user.setRole(req.role());
            if (req.role() == AdminRole.SUPER_ADMIN) user.setOwnerId(null);
        }

        if (req.ownerId() != null) {
            if (user.getRole() == AdminRole.SUPER_ADMIN) {
                throw new IllegalArgumentException("SUPER_ADMIN accounts cannot have an ownerId.");
            }
            user.setOwnerId(req.ownerId());
        }

        if (req.active() != null) user.setActive(req.active());

        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Updated id={} username={}", id, saved.getUsername());
        return toDto(saved);
    }

    @Transactional
    public void changePassword(Long id, AdminDtos.ChangePasswordRequest req) {
        AdminUser user = requireUser(id);
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        adminUserRepository.save(user);
        log.info("[AdminUsers] Password changed for id={}", id);
    }

    @Transactional
    public void deactivate(Long id) {
        AdminUser user = requireUser(id);
        if (user.isSuperAdmin()) {
            throw new IllegalArgumentException("Cannot deactivate a SUPER_ADMIN account.");
        }
        user.setActive(false);
        adminUserRepository.save(user);
        log.info("[AdminUsers] Deactivated id={} username={}", id, user.getUsername());
    }

    @Transactional
    public AdminDtos.AdminUserDto reactivate(Long id) {
        AdminUser user = requireUser(id);
        user.setActive(true);
        user.setScheduledDeleteAt(null);
        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Reactivated id={} username={}", id, saved.getUsername());
        return toDto(saved);
    }

    @Transactional
    public void permanentDelete(Long id) {
        AdminUser user = requireUser(id);
        if (user.isSuperAdmin()) {
            throw new IllegalArgumentException("Cannot permanently delete a SUPER_ADMIN account.");
        }
        adminUserRepository.delete(user);
        log.info("[AdminUsers] Permanently deleted id={} username={}", id, user.getUsername());
    }

    @Transactional
    public AdminDtos.AdminUserDto cancelDeletion(Long id) {
        AdminUser user = requireUser(id);
        user.setScheduledDeleteAt(null);
        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Deletion cancelled for id={}", id);
        return toDto(saved);
    }

    // Scheduled permanent deletion

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void processScheduledDeletions() {
        List<AdminUser> due = adminUserRepository
                .findByScheduledDeleteAtBefore(OffsetDateTime.now());
        if (due.isEmpty()) return;
        for (AdminUser user : due) {
            if (user.isSuperAdmin()) continue; // never delete super admins
            adminUserRepository.delete(user);
            log.info("[AdminUsers] Scheduled deletion executed for id={} username={}",
                    user.getId(), user.getUsername());
        }
        log.info("[AdminUsers] Processed {} scheduled deletions", due.size());
    }

    AdminDtos.AdminUserDto toDto(AdminUser u) {
        return new AdminDtos.AdminUserDto(
                u.getId(),
                u.getUsername(),
                u.resolvedDisplayName(),
                u.getRole(),
                u.getOwnerId(),
                u.isActive(),
                u.getTelegramId(),
                u.getTelegramName(),
                u.hasPassword(),
                u.getScheduledDeleteAt(),
                u.getCreatedAt()
        );
    }

    AdminUser requireUser(Long id) {
        return adminUserRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Admin user not found: " + id));
    }
}