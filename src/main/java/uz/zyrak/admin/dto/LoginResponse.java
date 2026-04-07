package uz.zyrak.admin.dto;

import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.subscription.SubscriptionPlan;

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