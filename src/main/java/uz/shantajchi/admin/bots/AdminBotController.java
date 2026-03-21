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
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.listBots(principal, includeInactive));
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

    @PostMapping("/{botId}/reactivate")
    public ResponseEntity<RegisteredBotDto> reactivate(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.reactivate(botId, principal));
    }

    @DeleteMapping("/{botId}/permanent")
    public ResponseEntity<Void> deletePermanently(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.deletePermanently(botId, principal);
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

    @PutMapping("/{botId}/config")
    public ResponseEntity<RegisteredBotDetailDto> updatePersonaConfig(
            @PathVariable Long botId,
            @RequestBody UpdatePersonaConfigRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.updatePersonaConfig(botId, request, principal));
    }

    @GetMapping("/styles")
    public ResponseEntity<List<StyleOptionDto>> getStyleOptions(
            @RequestParam PersonaTemplate personaTemplate) {
        return ResponseEntity.ok(botService.getStyleOptions(personaTemplate));
    }

    @GetMapping("/{botId}/knowledge/summary")
    public ResponseEntity<KnowledgeSummaryDto> getKnowledgeSummary(
            @PathVariable Long botId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.getKnowledgeSummary(botId, principal));
    }

    @GetMapping("/{botId}/knowledge")
    public ResponseEntity<PageDto<KnowledgeItemDto>> listKnowledge(
            @PathVariable Long botId,
            @RequestParam uz.shantajchi.admin.bots.BotKnowledgeItem.KnowledgeCategory category,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(
                botService.listKnowledgeByCategory(botId, category, page, size, principal));
    }

    @PutMapping("/{botId}/knowledge")
    public ResponseEntity<KnowledgeItemDto> upsertKnowledge(
            @PathVariable Long botId,
            @Valid @RequestBody UpsertKnowledgeItemRequest request,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.upsertKnowledgeItem(botId, request, principal));
    }

    @DeleteMapping("/{botId}/knowledge/{itemId}")
    public ResponseEntity<Void> deleteKnowledge(
            @PathVariable Long botId,
            @PathVariable Long itemId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        botService.deleteKnowledgeItem(botId, itemId, principal);
        return ResponseEntity.noContent().build();
    }
}