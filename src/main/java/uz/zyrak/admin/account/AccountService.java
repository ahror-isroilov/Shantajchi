package uz.zyrak.admin.account;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUser;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.auth.JwtService;
import uz.zyrak.admin.dto.AdminDtos.*;
import uz.zyrak.admin.subscription.SubscriptionService;

import java.time.OffsetDateTime;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

    private static final int DELETION_GRACE_DAYS = 7;

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final SubscriptionService subscriptionService;
    private final JwtService jwtService;

    @Transactional(readOnly = true)
    public AccountProfileDto getProfile(AdminUserDetails principal) {
        AdminUser user = requireUser(principal.getId());
        return toProfileDto(user);
    }

    @Transactional
    public AccountProfileDto updateProfile(AdminUserDetails principal, UpdateProfileRequest req) {
        AdminUser user = requireUser(principal.getId());
        boolean usernameChanged = false;

        if (req.displayName() != null) {
            user.setDisplayName(req.displayName().isBlank() ? null : req.displayName().trim());
        }

        // Username update: only for classic accounts, silently ignored for Telegram accounts
        if (req.username() != null && !req.username().isBlank() && !user.isTelegramAccount()) {
            String newUsername = req.username().trim();
            if (!newUsername.equals(user.getUsername())) {
                if (adminUserRepository.existsByUsernameAndIdNot(newUsername, user.getId())) {
                    throw new IllegalStateException("Username already taken: " + newUsername);
                }
                user.setUsername(newUsername);
                usernameChanged = true;
            }
        }

        AdminUser saved = adminUserRepository.save(user);
        log.info("[Account] Profile updated for id={} usernameChanged={}", saved.getId(), usernameChanged);

        String newToken = null;
        if (usernameChanged) {
            var plan = subscriptionService.getActivePlan(saved.getOwnerId());
            newToken = jwtService.generateToken(new AdminUserDetails(saved, plan));
            log.info("[Account] Fresh JWT issued after username change for id={}", saved.getId());
        }

        return toProfileDto(saved, newToken);
    }

    @Transactional
    public void changePassword(AdminUserDetails principal, ChangeOwnPasswordRequest req) {
        AdminUser user = requireUser(principal.getId());

        // If account already has a password, verify current one first
        if (user.hasPassword()) {
            if (req.currentPassword() == null || req.currentPassword().isBlank()) {
                throw new BadCredentialsException("Current password is required.");
            }
            if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
                throw new BadCredentialsException("Current password is incorrect.");
            }
        }

        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        adminUserRepository.save(user);
        log.info("[Account] Password {} for id={}",
                user.hasPassword() ? "changed" : "set", user.getId());
    }

    @Transactional
    public ScheduleDeletionResponse scheduleDeletion(AdminUserDetails principal) {
        AdminUser user = requireUser(principal.getId());
        if (user.isSuperAdmin()) {
            throw new IllegalArgumentException("Super admin accounts cannot be deleted.");
        }
        OffsetDateTime deleteAt = OffsetDateTime.now().plusDays(DELETION_GRACE_DAYS);
        user.setScheduledDeleteAt(deleteAt);
        user.setActive(false);
        adminUserRepository.save(user);
        log.info("[Account] Deletion scheduled for id={} at={}", user.getId(), deleteAt);
        return new ScheduleDeletionResponse(deleteAt);
    }

    @Transactional
    public AccountProfileDto cancelDeletion(Long userId) {
        AdminUser user = requireUser(userId);
        if (user.getScheduledDeleteAt() == null) {
            throw new IllegalStateException("No deletion scheduled for this account.");
        }
        user.setScheduledDeleteAt(null);
        user.setActive(true);
        AdminUser saved = adminUserRepository.save(user);
        log.info("[Account] Deletion cancelled for id={}", saved.getId());
        return toProfileDto(saved);
    }

    @Transactional
    public AccountProfileDto cancelDeletionByUsername(String username) {
        AdminUser user = adminUserRepository.findByUsername(username)
                .orElseThrow(() -> new java.util.NoSuchElementException("Admin user not found"));
        if (user.getScheduledDeleteAt() == null) {
            throw new IllegalStateException("No deletion scheduled for this account.");
        }
        user.setScheduledDeleteAt(null);
        user.setActive(true);
        AdminUser saved = adminUserRepository.save(user);
        log.info("[Account] Deletion cancelled by username for id={}", saved.getId());
        return toProfileDto(saved);
    }

    private AccountProfileDto toProfileDto(AdminUser user) {
        return toProfileDto(user, null);
    }

    private AccountProfileDto toProfileDto(AdminUser user, String token) {
        String plan = subscriptionService.getActivePlan(user.getOwnerId()).name();
        return new AccountProfileDto(
                user.getId(),
                user.getUsername(),
                user.resolvedDisplayName(),
                user.getRole(),
                user.getOwnerId(),
                plan,
                user.getLocale(),
                user.isTelegramAccount() ? "TELEGRAM" : "CLASSIC",
                user.getTelegramId(),
                user.getTelegramName(),
                user.hasPassword(),
                user.getScheduledDeleteAt(),
                user.getCreatedAt(),
                token
        );
    }

    private AdminUser requireUser(Long id) {
        return adminUserRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + id));
    }
}