package uz.zyrak.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Payload forwarded from the Telegram Login Widget.
 * The frontend receives this from Telegram and POSTs it as-is to
 * POST /api/admin/auth/telegram. The backend verifies the hash before
 * trusting any field.
 */
public record TelegramAuthRequest(
        @NotNull  Long   id,
        @NotBlank String firstName,
        String lastName,
        String username,
        String photoUrl,
        @NotNull  Long   authDate,
        @NotBlank String hash
) {}