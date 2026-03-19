package uz.shantajchi.admin.bots;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;

import java.util.List;

/**
 * White-label bot management API.
 * <p>
 * All endpoints require authentication.
 * OWNER accounts can only access their own bots.
 * SUPER_ADMIN can access all bots.
 * <p>
 * Token security:
 * - plainToken is accepted only in POST /bots (registration)
 * - It is immediately encrypted and never returned in any response
 * - No endpoint ever exposes the decrypted token
 */
@RestController
@RequestMapping("/api/admin/bots")
@RequiredArgsConstructor
public class AdminBotController {

    private final AdminBotService botService;

    @GetMapping
    public ResponseEntity<Page<AdminDtos.RegisteredBotDto>> listBots(
            @AuthenticationPrincipal AdminUserDetails principal,
            @RequestParam(value = "page") Integer page,
            @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return ResponseEntity.ok(botService.listBots(principal, page, size));
    }

    @GetMapping("/{botId}")
    public ResponseEntity<AdminDtos.RegisteredBotDetailDto> getBot(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.getDetail(botId, principal));
    }

    @PostMapping
    public ResponseEntity<AdminDtos.RegisteredBotDto> register(
            @Valid @RequestBody AdminDtos.RegisterBotRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(botService.register(request, principal));
    }

    @PutMapping("/{botId}")
    public ResponseEntity<AdminDtos.RegisteredBotDto> update(
            @PathVariable Long botId,
            @RequestBody AdminDtos.UpdateBotRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.update(botId, request, principal));
    }

    @PutMapping("/{botId}/status")
    public ResponseEntity<Void> updateStatus(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.updateStatus(botId, principal);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{botId}")
    public ResponseEntity<Void> delete(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.delete(botId, principal);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{botId}/groups")
    public ResponseEntity<AdminDtos.BotGroupAssignmentDto> addGroup(
            @PathVariable Long botId,
            @Valid @RequestBody AdminDtos.AddGroupRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(botService.addGroup(botId, request, principal));
    }

    @DeleteMapping("/{botId}/groups/{groupId}")
    public ResponseEntity<Void> removeGroup(
            @PathVariable Long botId,
            @PathVariable Long groupId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.removeGroup(botId, groupId, principal);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{botId}/groups/{groupId}/verify")
    public ResponseEntity<AdminDtos.VerifyGroupResponse> verifyGroup(
            @PathVariable Long botId,
            @PathVariable Long groupId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.verifyGroup(botId, groupId, principal));
    }

    @GetMapping("/{botId}/groups/unhealthy")
    public ResponseEntity<List<AdminDtos.BotGroupAssignmentDto>> listUnhealthyGroups(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.listUnhealthyGroups(botId, principal));
    }
}