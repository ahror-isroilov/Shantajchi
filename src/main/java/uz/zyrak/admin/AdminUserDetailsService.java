package uz.zyrak.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;

@Service
@RequiredArgsConstructor
public class AdminUserDetailsService implements UserDetailsService {

    private final AdminUserRepository adminUserRepository;
    private final SubscriptionService subscriptionService;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AdminUser user = adminUserRepository
                .findByUsernameAndActiveTrue(username)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "Admin user not found or inactive: " + username));

        // Telegram-only accounts have no password — block classic login attempts
        if (user.getPasswordHash() == null) {
            throw new DisabledException(
                    "This account uses Telegram login. Please sign in with Telegram.");
        }

        SubscriptionPlan plan = user.isSuperAdmin()
                ? SubscriptionPlan.ENTERPRISE
                : subscriptionService.getActivePlan(user.getOwnerId());

        return new AdminUserDetails(user, plan);
    }
}