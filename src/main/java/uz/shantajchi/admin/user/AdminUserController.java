package uz.shantajchi.admin.user;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.auth.dto.AdminDtos;

import java.util.List;

/**
 * Admin user management — SUPER_ADMIN only.
 * <p>
 * SUPER_ADMIN can:
 * - List all dashboard accounts
 * - Create OWNER accounts and link them to a Telegram owner_id
 * - Update role / active status / owner_id
 * - Change any user's password
 * - Deactivate accounts (soft delete)
 */
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminUserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public ResponseEntity<Page<AdminDtos.AdminUserDto>> listAll(
            @RequestParam(value = "page") Integer page,
            @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return ResponseEntity.ok(adminUserService.listAll(page,size));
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
    public ResponseEntity<Void> deactivate(@PathVariable Long id) {
        adminUserService.deactivate(id);
        return ResponseEntity.noContent().build();
    }
}
