package uz.shantajchi.admin.auth.dto;

import uz.shantajchi.admin.AdminRole;

/**
 * POST /api/admin/auth/login  →  response body
 */
public record LoginResponse(
        String token,
        String username,
        AdminRole role,
        Long ownerId      // null for SUPER_ADMIN
) {
}
