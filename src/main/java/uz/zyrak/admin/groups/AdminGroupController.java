package uz.zyrak.admin.groups;


import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos;
import uz.zyrak.admin.dto.GroupSummaryDto;
import uz.zyrak.bot.tools.GroupToolSettings;

import java.util.List;

/**
 * Group management endpoints.
 * <p>
 * SUPER_ADMIN: sees all groups.
 * OWNER: sees only groups where groups.owner_id == their ownerId.
 * <p>
 * Access control is enforced inside AdminGroupService — not via @PreAuthorize —
 * so the OWNER filter is applied consistently for every operation.
 */
@RestController
@RequestMapping("/api/admin/groups")
@RequiredArgsConstructor
public class AdminGroupController {

    private final AdminGroupService groupService;

    @GetMapping
    public ResponseEntity<Page<GroupSummaryDto>> listGroups(@AuthenticationPrincipal AdminUserDetails principal,
                                                            @RequestParam(value = "page") Integer page,
                                                            @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return ResponseEntity.ok(groupService.listGroups(principal, page, size));
    }

    @GetMapping("/{groupId}")
    public ResponseEntity<AdminDtos.GroupDetailDto> getGroup(@PathVariable Long groupId,
                                                             @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.getDetail(groupId, principal));
    }

    @PatchMapping("/{groupId}/status")
    public ResponseEntity<GroupSummaryDto> setStatus(@PathVariable Long groupId,
                                                     @Valid @RequestBody AdminDtos.UpdateGroupStatusRequest request,
                                                     @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.setStatus(groupId, request.active(), principal));
    }

    @PostMapping("/{groupId}/verify")
    public ResponseEntity<AdminDtos.GroupVerifyResponse> verifyGroup(
            @PathVariable Long groupId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.verifyGroup(groupId, principal));
    }


    @GetMapping("/{groupId}/config")
    public ResponseEntity<AdminDtos.GroupConfigDto> getConfig(@PathVariable Long groupId,
                                                              @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.getConfig(groupId, principal));
    }

    @PutMapping("/{groupId}/config")
    public ResponseEntity<AdminDtos.GroupConfigDto> updateConfig(@PathVariable Long groupId,
                                                                 @Valid @RequestBody AdminDtos.UpdateGroupConfigRequest request,
                                                                 @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.updateConfig(groupId, request, principal));
    }

    @GetMapping("/{groupId}/mood")
    public ResponseEntity<AdminDtos.BotMoodDto> getMood(@PathVariable Long groupId,
                                                        @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.getMood(groupId, principal));
    }

    @GetMapping("/{groupId}/directives")
    public ResponseEntity<List<AdminDtos.DirectiveSummaryDto>> getDirectives(@PathVariable Long groupId,
                                                                             @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.getDirectives(groupId, principal));
    }

    @GetMapping("/{groupId}/members")
    public ResponseEntity<Page<AdminDtos.MemberProfileDto>> getMembers(@PathVariable Long groupId,
                                                                       @AuthenticationPrincipal AdminUserDetails principal,
                                                                       @RequestParam(value = "page") Integer page,
                                                                       @RequestParam(value = "size") Integer size) {
        return ResponseEntity.ok(groupService.getMembers(groupId, principal, page, size));
    }

    @GetMapping("/{groupId}/admins")
    public ResponseEntity<List<AdminDtos.GroupTelegramAdminDto>> getGroupAdmins(
            @PathVariable Long groupId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.listGroupAdmins(groupId, principal));
    }

    @GetMapping("/{groupId}/tool-settings")
    public ResponseEntity<GroupToolSettings> getToolSettings(
            @PathVariable Long groupId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.getToolSettings(groupId, principal));
    }

    @PutMapping("/{groupId}/tool-settings")
    public ResponseEntity<GroupToolSettings> updateToolSettings(
            @PathVariable Long groupId,
            @RequestBody GroupToolSettings settings,
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(groupService.updateToolSettings(groupId, settings, principal));
    }
}