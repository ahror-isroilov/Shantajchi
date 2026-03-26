package uz.shantajchi.admin.dto;

import uz.shantajchi.admin.AdminRole;
import uz.shantajchi.admin.subscription.SubscriptionPlan;

/**
 * POST /api/admin/auth/login  →  response body
 */
public record LoginResponse(
        String token,
        String username,
        AdminRole role,
        Long ownerId,
        SubscriptionPlan plan,
        String locale
) {
}