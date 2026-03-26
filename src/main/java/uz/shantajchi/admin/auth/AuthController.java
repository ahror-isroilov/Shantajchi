package uz.shantajchi.admin.auth;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos.UpdateLocaleRequest;
import uz.shantajchi.admin.dto.LoginRequest;
import uz.shantajchi.admin.dto.LoginResponse;

@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PutMapping("/locale")
    public ResponseEntity<Void> updateLocale(
            @Valid @RequestBody UpdateLocaleRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        authService.updateLocale(principal.getId(), request.locale());
        return ResponseEntity.noContent().build();
    }
}