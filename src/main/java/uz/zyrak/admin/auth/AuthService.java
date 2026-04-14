package uz.zyrak.admin.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.AdminUser;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.dto.LoginRequest;
import uz.zyrak.admin.dto.LoginResponse;
import uz.zyrak.admin.dto.TelegramAuthRequest;
import uz.zyrak.admin.dto.TelegramMiniAppRequest;
import uz.zyrak.admin.auth.TelegramMiniAppValidator;
import uz.zyrak.admin.auth.TelegramMiniAppValidator.MiniAppUser;
import uz.zyrak.admin.auth.AccountPendingDeletionException;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;

import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final AdminUserRepository adminUserRepository;
    private final SubscriptionService subscriptionService;
    private final TelegramAuthVerifier telegramAuthVerifier;
    private final TelegramMiniAppValidator miniAppValidator;
    private final PasswordEncoder passwordEncoder;

    public LoginResponse login(LoginRequest request) {
        AdminUser user = adminUserRepository.findByUsername(request.username())
                .orElseThrow(() -> new BadCredentialsException("Invalid credentials"));

        if (user.getPasswordHash() == null) {
            throw new DisabledException(
                    "This account uses Telegram login. Please sign in with Telegram.");
        }

        // Verify password manually first so we can give the correct error regardless
        // of account active state. authenticationManager.authenticate would reject
        // inactive accounts before we can check why they're inactive.
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BadCredentialsException("Invalid credentials");
        }

        // Password is correct — now check deletion status before allowing login.
        if (user.getScheduledDeleteAt() != null) {
            throw new AccountPendingDeletionException(user.getUsername(), user.getScheduledDeleteAt());
        }

        if (!user.isActive()) {
            throw new DisabledException("Account is disabled");
        }

        SubscriptionPlan plan = user.isSuperAdmin()
                ? SubscriptionPlan.ENTERPRISE
                : subscriptionService.getActivePlan(user.getOwnerId());
        AdminUserDetails principal = new AdminUserDetails(user, plan);
        String token = jwtService.generateToken(principal);

        log.info("[Auth] Login success: username={} role={} plan={}",
                principal.getUsername(), principal.getRole(), principal.getPlan());

        return LoginResponse.classic(
                token,
                principal.getUsername(),
                principal.getRole(),
                principal.getOwnerId(),
                principal.getPlan(),
                principal.getLocale()
        );
    }

    @Transactional
    public LoginResponse telegramLogin(TelegramAuthRequest req) {
        telegramAuthVerifier.verify(req);

        String telegramName = buildTelegramName(req.firstName(), req.lastName());
        boolean isNewUser = false;

        AdminUser user = adminUserRepository.findByTelegramId(req.id())
                .orElse(null);

        if (user == null) {
            user = createTelegramUser(req.id(), telegramName);
            isNewUser = true;
            log.info("[Auth] New user registered via Telegram: telegramId={} name={}",
                    req.id(), telegramName);
        } else {
            if (user.getScheduledDeleteAt() != null) {
                throw new AccountPendingDeletionException(user.getUsername(), user.getScheduledDeleteAt());
            }
            if (!user.isActive()) {
                throw new org.springframework.security.authentication.DisabledException(
                        "Account is disabled");
            }
            user.setTelegramName(telegramName);
            adminUserRepository.save(user);
            log.info("[Auth] Telegram login: telegramId={} username={}",
                    req.id(), user.getUsername());
        }

        SubscriptionPlan plan = user.isSuperAdmin()
                ? SubscriptionPlan.ENTERPRISE
                : subscriptionService.getActivePlan(user.getOwnerId());
        AdminUserDetails principal = new AdminUserDetails(user, plan);
        String token = jwtService.generateToken(principal);

        return LoginResponse.telegram(
                token,
                principal.getUsername(),
                principal.getRole(),
                principal.getOwnerId(),
                principal.getPlan(),
                principal.getLocale(),
                isNewUser,
                telegramName
        );
    }

    @Transactional
    public void updateLocale(Long userId, String locale) {
        adminUserRepository.findByIdAndActiveTrue(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + userId))
                .setLocale(locale);
        log.info("[Auth] Locale updated to '{}' for userId={}", locale, userId);
    }

    @Transactional
    public LoginResponse loginWithMiniApp(String initData) {
        MiniAppUser miniAppUser = miniAppValidator.validateAndExtract(initData);

        String telegramName = buildTelegramName(miniAppUser.firstName(), miniAppUser.lastName());
        boolean isNewUser = false;

        AdminUser user = adminUserRepository.findByTelegramId(miniAppUser.id()).orElse(null);

        if (user == null) {
            user = createTelegramUser(miniAppUser.id(), telegramName);
            isNewUser = true;
            log.info("[Auth] New user registered via Mini App: telegramId={} name={}",
                    miniAppUser.id(), telegramName);
        } else {
            if (user.getScheduledDeleteAt() != null) {
                throw new AccountPendingDeletionException(user.getUsername(), user.getScheduledDeleteAt());
            }
            if (!user.isActive()) {
                throw new DisabledException("Account is disabled");
            }
            user.setTelegramName(telegramName);
            adminUserRepository.save(user);
            log.info("[Auth] Mini App login: telegramId={} username={}",
                    miniAppUser.id(), user.getUsername());
        }

        SubscriptionPlan plan = user.isSuperAdmin()
                ? SubscriptionPlan.ENTERPRISE
                : subscriptionService.getActivePlan(user.getOwnerId());
        AdminUserDetails principal = new AdminUserDetails(user, plan);
        String token = jwtService.generateToken(principal);

        return LoginResponse.telegram(
                token,
                principal.getUsername(),
                principal.getRole(),
                principal.getOwnerId(),
                principal.getPlan(),
                principal.getLocale(),
                isNewUser,
                telegramName
        );
    }

    // Helpers

    private AdminUser createTelegramUser(Long telegramId, String telegramName) {
        String username = "tg_" + telegramId;

        AdminUser user = AdminUser.builder()
                .username(username)
                .passwordHash(null)
                .role(AdminRole.OWNER)
                .ownerId(telegramId)
                .telegramId(telegramId)
                .telegramName(telegramName)
                .active(true)
                .build();

        user = adminUserRepository.save(user);

        subscriptionService.assignPlan(
                telegramId,
                SubscriptionPlan.FREE,
                null,
                "Auto-assigned on Telegram registration"
        );

        return user;
    }

    private String buildTelegramName(String firstName, String lastName) {
        if (lastName != null && !lastName.isBlank()) {
            return firstName + " " + lastName;
        }
        return firstName;
    }
}