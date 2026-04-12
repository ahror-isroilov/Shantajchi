package uz.zyrak.admin.account;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletRequest;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.auth.JwtService;
import uz.zyrak.admin.dto.AdminDtos.*;

@RestController
@RequestMapping("/api/admin/account")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final JwtService jwtService;

    @GetMapping("/me")
    public ResponseEntity<AccountProfileDto> getProfile(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(accountService.getProfile(principal));
    }

    @PatchMapping("/profile")
    public ResponseEntity<AccountProfileDto> updateProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(accountService.updateProfile(principal, request));
    }

    @PatchMapping("/password")
    public ResponseEntity<Void> changePassword(
            @Valid @RequestBody ChangeOwnPasswordRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        accountService.changePassword(principal, request);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<ScheduleDeletionResponse> scheduleDeletion(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(accountService.scheduleDeletion(principal));
    }

    @PostMapping("/cancel-deletion")
    public ResponseEntity<AccountProfileDto> cancelDeletion(
            @AuthenticationPrincipal AdminUserDetails principal,
            HttpServletRequest request) {
        // Endpoint is public so deactivated accounts can reach it.
        // If Spring Security authenticated the request normally, use principal.
        // Otherwise extract userId directly from the JWT in the Authorization header.
        if (principal != null) {
            return ResponseEntity.ok(accountService.cancelDeletion(principal.getId()));
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return ResponseEntity.status(401).build();
        }
        String token = header.substring(7);
        Long userId = jwtService.extractUserId(token);
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(accountService.cancelDeletion(userId));
    }
}