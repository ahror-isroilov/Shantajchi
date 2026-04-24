package uz.zyrak.admin.bots;

import jakarta.validation.Valid;
import org.springframework.web.multipart.MultipartFile;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos.*;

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

    @PutMapping("/{botId}/persona")
    public ResponseEntity<RegisteredBotDetailDto> updatePersona(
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
            @RequestParam uz.zyrak.admin.bots.BotKnowledgeItem.KnowledgeCategory category,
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

    @PostMapping("/{botId}/knowledge/import")
    public ResponseEntity<StartImportResponse> startImport(
            @PathVariable Long botId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "defaultCategory", required = false)
            uz.zyrak.admin.bots.BotKnowledgeItem.KnowledgeCategory defaultCategory,
            @AuthenticationPrincipal AdminUserDetails principal) throws Exception {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        String jobId = botService.startKnowledgeImport(
                botId, file.getBytes(),
                file.getOriginalFilename(), defaultCategory, principal);
        return ResponseEntity.accepted().body(new StartImportResponse(jobId));
    }

    @GetMapping("/{botId}/knowledge/import/{jobId}")
    public ResponseEntity<ImportJobStatusDto> getImportStatus(
            @PathVariable Long botId,
            @PathVariable String jobId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.getImportStatus(jobId, principal));
    }

    /**
     * POST /api/admin/bots/{botId}/persona/optimize-description
     *
     * Step 1 (optional): takes the owner's raw description and returns a
     * Gemini-polished version. Stateless — nothing is saved. The frontend
     * shows the result to the owner for review before they commit.
     *
     * Gate: CUSTOM persona + ENTERPRISE plan.
     */
    @PostMapping("/{botId}/persona/optimize-description")
    public ResponseEntity<OptimizePersonaDescriptionResponse> optimizePersonaDescription(
            @PathVariable Long botId,
            @Valid @RequestBody OptimizePersonaDescriptionRequest req,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.optimizePersonaDescription(botId, req, principal));
    }

    /**
     * POST /api/admin/bots/{botId}/persona/generate
     *
     * Step 2: takes the final description (raw or optimized), generates full
     * system instructions, chooses an icon and a color, and saves everything.
     * Returns the updated bot detail including personaIcon and personaColor.
     *
     * Gate: CUSTOM persona + ENTERPRISE plan.
     */
    @PostMapping("/{botId}/persona/generate")
    public ResponseEntity<RegisteredBotDetailDto> generatePersona(
            @PathVariable Long botId,
            @Valid @RequestBody GeneratePersonaRequest req,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(botService.generatePersona(botId, req, principal));
    }
}