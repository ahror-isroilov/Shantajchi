package uz.zyrak.admin.user;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos;

/**
 * Admin user management — SUPER_ADMIN only.
 *
 * SUPER_ADMIN can:
 * - List/search all dashboard accounts
 * - Create OWNER accounts and link them to a Telegram owner_id
 * - Update role, active status, owner_id, display name, username
 * - Change any user's password
 * - Deactivate (soft delete) and reactivate accounts
 * - Permanently delete accounts immediately
 * - Cancel a user's scheduled self-deletion
 *
 * Restriction: a super admin cannot deactivate or permanently delete their own account.
 * Use DELETE /api/admin/account for self-deletion with the 7-day grace period.
 */
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminUserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public ResponseEntity<Page<AdminDtos.AdminUserDto>> listAll(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "10") Integer size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) AdminRole role,
            @RequestParam(required = false) Boolean active) {
        return ResponseEntity.ok(adminUserService.listAll(page, size, q, role, active));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminDtos.AdminUserDto> getById(@PathVariable Long id) {
        return ResponseEntity.ok(adminUserService.getById(id));
    }

    @PostMapping
    public ResponseEntity<AdminDtos.AdminUserDto> create(
            @Valid @RequestBody AdminDtos.CreateAdminUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminUserService.create(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AdminDtos.AdminUserDto> update(
            @PathVariable Long id,
            @RequestBody AdminDtos.UpdateAdminUserRequest request) {
        return ResponseEntity.ok(adminUserService.update(id, request));
    }

    @PatchMapping("/{id}/password")
    public ResponseEntity<Void> changePassword(
            @PathVariable Long id,
            @Valid @RequestBody AdminDtos.ChangePasswordRequest request) {
        adminUserService.changePassword(id, request);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deactivate(
            @PathVariable Long id,
            @AuthenticationPrincipal AdminUserDetails principal) {
        if (principal.getId().equals(id)) {
            throw new IllegalArgumentException(
                    "You cannot deactivate your own account. Use account settings instead.");
        }
        adminUserService.deactivate(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<AdminDtos.AdminUserDto> reactivate(@PathVariable Long id) {
        return ResponseEntity.ok(adminUserService.reactivate(id));
    }

    @DeleteMapping("/{id}/permanent")
    public ResponseEntity<Void> permanentDelete(
            @PathVariable Long id,
            @AuthenticationPrincipal AdminUserDetails principal) {
        if (principal.getId().equals(id)) {
            throw new IllegalArgumentException(
                    "You cannot permanently delete your own account. Use account settings instead.");
        }
        adminUserService.permanentDelete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/cancel-deletion")
    public ResponseEntity<AdminDtos.AdminUserDto> cancelDeletion(@PathVariable Long id) {
        return ResponseEntity.ok(adminUserService.cancelDeletion(id));
    }
}