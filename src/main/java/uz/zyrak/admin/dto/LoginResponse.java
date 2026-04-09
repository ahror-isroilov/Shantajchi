package uz.zyrak.admin.dto;

import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.subscription.SubscriptionPlan;

/**
 * Response for both classic login and Telegram login.
 *
 * isNewUser — true only on Telegram login when the account was just created.
 *             Frontend uses this to show an onboarding screen.
 * telegramName — display name from Telegram. null for classic login.
 */
public record LoginResponse(
        String token,
        String username,
        AdminRole role,
        Long ownerId,
        SubscriptionPlan plan,
        String locale,
        boolean isNewUser,
        String telegramName
) {
    public static LoginResponse classic(String token, String username,
                                        AdminRole role, Long ownerId,
                                        SubscriptionPlan plan, String locale) {
        return new LoginResponse(token, username, role, ownerId, plan, locale, false, null);
    }

    public static LoginResponse telegram(String token, String username,
                                         AdminRole role, Long ownerId,
                                         SubscriptionPlan plan, String locale,
                                         boolean isNewUser, String telegramName) {
        return new LoginResponse(token, username, role, ownerId, plan, locale, isNewUser, telegramName);
    }
}