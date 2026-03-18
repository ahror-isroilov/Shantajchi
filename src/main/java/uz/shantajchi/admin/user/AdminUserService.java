package uz.shantajchi.admin.user;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminRole;
import uz.shantajchi.admin.AdminUser;
import uz.shantajchi.admin.AdminUserRepository;
import uz.shantajchi.admin.auth.dto.AdminDtos;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public List<AdminDtos.AdminUserDto> listAll(Integer page, Integer size) {
        return adminUserRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(page, size))
                .stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public AdminDtos.AdminUserDto getById(Long id) {
        return toDto(requireUser(id));
    }

    @Transactional
    public AdminDtos.AdminUserDto create(AdminDtos.CreateAdminUserRequest req) {
        if (adminUserRepository.existsByUsername(req.username())) {
            throw new IllegalStateException(
                    "Username already taken: " + req.username());
        }

        if (req.role() == AdminRole.OWNER && req.ownerId() == null) {
            throw new IllegalArgumentException(
                    "ownerId is required when role is OWNER.");
        }

        AdminUser user = AdminUser.builder()
                .username(req.username())
                .passwordHash(passwordEncoder.encode(req.password()))
                .role(req.role())
                .ownerId(req.role() == AdminRole.SUPER_ADMIN ? null : req.ownerId())
                .active(true)
                .build();

        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Created user id={} username={} role={} ownerId={}",
                saved.getId(), saved.getUsername(), saved.getRole(), saved.getOwnerId());
        return toDto(saved);
    }

    @Transactional
    public AdminDtos.AdminUserDto update(Long id, AdminDtos.UpdateAdminUserRequest req) {
        AdminUser user = requireUser(id);

        if (req.role() != null) {
            user.setRole(req.role());
            // Clear ownerId if promoted to SUPER_ADMIN
            if (req.role() == AdminRole.SUPER_ADMIN) {
                user.setOwnerId(null);
            }
        }

        if (req.ownerId() != null) {
            if (user.getRole() == AdminRole.SUPER_ADMIN) {
                throw new IllegalArgumentException(
                        "SUPER_ADMIN accounts cannot have an ownerId.");
            }
            user.setOwnerId(req.ownerId());
        }

        if (req.active() != null) {
            user.setActive(req.active());
        }

        AdminUser saved = adminUserRepository.save(user);
        log.info("[AdminUsers] Updated user id={} username={}", id, saved.getUsername());
        return toDto(saved);
    }

    @Transactional
    public void changePassword(Long id, AdminDtos.ChangePasswordRequest req) {
        AdminUser user = requireUser(id);
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        adminUserRepository.save(user);
        log.info("[AdminUsers] Password changed for id={} username={}", id, user.getUsername());
    }

    @Transactional
    public void deactivate(Long id) {
        AdminUser user = requireUser(id);
        user.setActive(false);
        adminUserRepository.save(user);
        log.info("[AdminUsers] Deactivated id={} username={}", id, user.getUsername());
    }

    private AdminDtos.AdminUserDto toDto(AdminUser u) {
        return new AdminDtos.AdminUserDto(
                u.getId(),
                u.getUsername(),
                u.getRole(),
                u.getOwnerId(),
                u.isActive(),
                u.getCreatedAt()
        );
    }


    private AdminUser requireUser(Long id) {
        return adminUserRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException(
                        "Admin user not found: " + id));
    }
}