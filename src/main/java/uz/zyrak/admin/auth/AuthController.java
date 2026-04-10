package uz.zyrak.admin.auth;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos.UpdateLocaleRequest;
import uz.zyrak.admin.dto.LoginRequest;
import uz.zyrak.admin.dto.LoginResponse;
import uz.zyrak.admin.dto.TelegramAuthRequest;
import uz.zyrak.admin.dto.TelegramMiniAppRequest;

@Slf4j
@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/telegram")
    public ResponseEntity<LoginResponse> telegramLogin(
            @Valid @RequestBody TelegramAuthRequest request) {
        return ResponseEntity.ok(authService.telegramLogin(request));
    }

    @PostMapping("/telegram/miniapp")
    public ResponseEntity<LoginResponse> miniAppLogin(
            @Valid @RequestBody TelegramMiniAppRequest request) {
        String initData = request.initData();
        log.warn("[MiniApp] Controller received initData length={} value={}", initData.length(), initData);
        return ResponseEntity.ok(authService.loginWithMiniApp(initData));
    }

    @PutMapping("/locale")
    public ResponseEntity<Void> updateLocale(
            @Valid @RequestBody UpdateLocaleRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        authService.updateLocale(principal.getId(), request.locale());
        return ResponseEntity.noContent().build();
    }
}