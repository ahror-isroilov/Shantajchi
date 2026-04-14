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

    /**
     * Public endpoint — reachable without authentication.
     *
     * Three resolution paths (in priority order):
     *   1. Authenticated principal (active account calling cancel on itself)
     *   2. Username in request body (pending-deletion account, no JWT available)
     *   3. JWT in Authorization header (deactivated account still holding a valid token)
     */
    @PostMapping("/cancel-deletion")
    public ResponseEntity<AccountProfileDto> cancelDeletion(
            @AuthenticationPrincipal AdminUserDetails principal,
            @RequestBody(required = false) CancelDeletionRequest body,
            HttpServletRequest request) {

        if (principal != null) {
            return ResponseEntity.ok(accountService.cancelDeletion(principal.getId()));
        }

        if (body != null && body.username() != null && !body.username().isBlank()) {
            return ResponseEntity.ok(accountService.cancelDeletionByUsername(body.username()));
        }

        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            Long userId = jwtService.extractUserId(header.substring(7));
            if (userId != null) {
                return ResponseEntity.ok(accountService.cancelDeletion(userId));
            }
        }

        return ResponseEntity.status(401).build();
    }
}