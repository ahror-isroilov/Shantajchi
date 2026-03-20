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
            @Valid @RequestBody UpdateBotRequest request,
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

    @GetMapping("/{botId}/setup-instructions")
    public ResponseEntity<SetupInstructionsResponse> getSetupInstructions(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.getSetupInstructions(botId, principal));
    }

    @PostMapping("/{botId}/verify")
    public ResponseEntity<VerifyBotResponse> verify(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.verify(botId, principal));
    }
}