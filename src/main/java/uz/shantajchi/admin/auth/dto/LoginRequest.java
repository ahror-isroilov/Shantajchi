package uz.shantajchi.admin.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /api/admin/auth/login  →  request body
 */
public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password
) {}
