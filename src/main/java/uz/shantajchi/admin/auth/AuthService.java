package uz.shantajchi.admin.auth;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.LoginRequest;
import uz.shantajchi.admin.dto.LoginResponse;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService            jwtService;

    /**
     * Authenticates the user via Spring Security's DaoAuthenticationProvider
     * (which calls AdminUserDetailsService + BCrypt comparison internally).
     * Throws AuthenticationException on bad credentials — Spring Security
     * translates that to 401 automatically.
     */
    public LoginResponse login(LoginRequest request) {
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.username(), request.password()));

        AdminUserDetails principal = (AdminUserDetails) auth.getPrincipal();
        String token = jwtService.generateToken(principal);

        log.info("[Auth] Login success: username={} role={}", principal.getUsername(), principal.getRole());

        return new LoginResponse(
                token,
                principal.getUsername(),
                principal.getRole(),
                principal.getOwnerId(),
                principal.getPlan(),
                principal.getLocale()
        );
    }
}