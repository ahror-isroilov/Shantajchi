package uz.shantajchi.admin.bots;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/bots")
@RequiredArgsConstructor
public class AdminBotController {

    private final AdminBotService botService;

    @GetMapping
    public ResponseEntity<List<RegisteredBotDto>> listBots(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.listBots(principal));
    }

    @GetMapping("/{botId}")
    public ResponseEntity<RegisteredBotDetailDto> getBot(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.getDetail(botId, principal));
    }

    @PostMapping
    public ResponseEntity<RegisteredBotDto> register(
            @Valid @RequestBody RegisterBotRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(botService.register(request, principal));
    }

    @PutMapping("/{botId}")
    public ResponseEntity<RegisteredBotDto> update(
            @PathVariable Long botId,
            @RequestBody UpdateBotRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.update(botId, request, principal));
    }

    @DeleteMapping("/{botId}")
    public ResponseEntity<Void> deactivate(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.deactivate(botId, principal);
        return ResponseEntity.noContent().build();
    }

    // ── Group assignment ──────────────────────────────────────────────────────

    /**
     * POST /api/admin/bots/{botId}/assign
     * Manually assign a group to this bot from the dashboard.
     * Alternative to the automatic assignment that happens when the bot
     * is added to a Telegram group via my_chat_member event.
     * <p>
     * Body: { "groupId": -1001234567890 }
     * Immediately runs health check. Returns full bot detail with health status.
     */
    @PostMapping("/{botId}/assign")
    public ResponseEntity<RegisteredBotDetailDto> assignGroup(
            @PathVariable Long botId,
            @Valid @RequestBody AssignGroupRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.assignGroup(botId, request, principal));
    }

    /**
     * DELETE /api/admin/bots/{botId}/assign
     * Remove the group assignment from this bot.
     * Bot stops receiving messages. Can be reassigned to a new group afterwards.
     */
    @DeleteMapping("/{botId}/assign")
    public ResponseEntity<RegisteredBotDetailDto> unassignGroup(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.unassignGroup(botId, principal));
    }

    /**
     * POST /api/admin/bots/{botId}/verify
     * Re-run the onboarding health check for the bot's currently assigned group.
     * Returns current status + step-by-step fix instructions when not healthy.
     * This is the "Re-check" button in the dashboard.
     */
    @PostMapping("/{botId}/verify")
    public ResponseEntity<VerifyBotResponse> verify(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.verify(botId, principal));
    }
}