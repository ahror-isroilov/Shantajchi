package uz.zyrak.admin.account;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos.AccountProfileDto;
import uz.zyrak.admin.dto.AdminDtos.ChangeOwnPasswordRequest;
import uz.zyrak.admin.dto.AdminDtos.ScheduleDeletionResponse;
import uz.zyrak.admin.dto.AdminDtos.UpdateProfileRequest;

@RestController
@RequestMapping("/api/admin/account")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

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
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(accountService.cancelDeletion(principal));
    }
}