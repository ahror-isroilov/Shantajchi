package uz.shantajchi.admin.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.AdminUserRepository;
import uz.shantajchi.admin.dto.LoginRequest;
import uz.shantajchi.admin.dto.LoginResponse;

import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService            jwtService;
    private final AdminUserRepository   adminUserRepository;

    public LoginResponse login(LoginRequest request) {
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.username(), request.password()));

        AdminUserDetails principal = (AdminUserDetails) auth.getPrincipal();
        String token = jwtService.generateToken(principal);

        log.info("[Auth] Login success: username={} role={} plan={}",
                principal.getUsername(), principal.getRole(), principal.getPlan());

        return new LoginResponse(
                token,
                principal.getUsername(),
                principal.getRole(),
                principal.getOwnerId(),
                principal.getPlan(),
                principal.getLocale()
        );
    }

    @Transactional
    public void updateLocale(Long userId, String locale) {
        adminUserRepository.findByIdAndActiveTrue(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found: " + userId))
                .setLocale(locale);
        log.info("[Auth] Locale updated to '{}' for userId={}", locale, userId);
    }
}