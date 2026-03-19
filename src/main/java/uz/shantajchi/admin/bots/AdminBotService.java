package uz.shantajchi.admin.bots;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Dashboard-facing service for white-label bot management.
 * Delegates lifecycle work to BotRegistryService and handles
 * DTO mapping + access control.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBotService {

    private final BotRegistryService registry;
    private final RegisteredBotRepository botRepo;
    private final BotGroupAssignmentRepository assignmentRepo;

    @Transactional(readOnly = true)
    public Page<AdminDtos.RegisteredBotDto> listBots(AdminUserDetails principal, Integer page, Integer size) {
        Page<RegisteredBot> bots = principal.isSuperAdmin()
                ? registry.listAllBots(page, size)
                : registry.listBotsForOwner(principal.getOwnerId(), page, size);

        return bots.map(this::toSummaryDto);
    }

    @Transactional(readOnly = true)
    public AdminDtos.RegisteredBotDetailDto getDetail(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        List<BotGroupAssignment> groups = assignmentRepo.findByRegisteredBotId(botId);
        return toDetailDto(bot, groups);
    }

    @Transactional
    public AdminDtos.RegisteredBotDto register(AdminDtos.RegisterBotRequest req, AdminUserDetails principal) {
        Long ownerId = principal.isSuperAdmin()
                ? req.owerId()
                : principal.getOwnerId();

        RegisteredBot bot = registry.register(ownerId, req.plainToken(), req.personality());
        return toSummaryDto(bot);
    }

    @Transactional
    public AdminDtos.RegisteredBotDto update(Long botId, AdminDtos.UpdateBotRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        if (req.personality() != null) {
            bot.setPersonality(req.personality().isBlank() ? null : req.personality());
        }
        if (req.active() != null)
            botRepo.save(bot);
        {
            bot.setActive(Boolean.TRUE.equals(req.active()));
        }
        return toSummaryDto(bot);
    }

    @Transactional
    public void deactivate(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        registry.deactivate(botId, ownerId);
    }
    @Transactional
    public void delete(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        registry.delete(botId, ownerId);
    }

    @Transactional
    public AdminDtos.BotGroupAssignmentDto addGroup(Long botId, AdminDtos.AddGroupRequest req,
                                                    AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        BotGroupAssignment assignment = registry.addGroup(botId, ownerId, req.groupId());
        return toAssignmentDto(assignment);
    }

    @Transactional
    public void removeGroup(Long botId, Long groupId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        registry.removeGroup(botId, ownerId, groupId);
    }

    @Transactional
    public AdminDtos.VerifyGroupResponse verifyGroup(Long botId, Long groupId,
                                                     AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);

        BotGroupAssignment assignment = registry.reverifyGroup(botId, ownerId, groupId);

        return new AdminDtos.VerifyGroupResponse(
                assignment.getId(),
                assignment.getGroupId(),
                assignment.getGroupTitle(),
                assignment.getOnboardingStatus(),
                assignment.getOnboardingNotes(),
                buildFixStepsA(assignment),
                buildFixStepsB(assignment),
                assignment.getLastCheckedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<AdminDtos.BotGroupAssignmentDto> listUnhealthyGroups(Long botId,
                                                                     AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        return assignmentRepo.findUnhealthyByBotId(botId)
                .stream()
                .map(this::toAssignmentDto)
                .collect(Collectors.toList());
    }


    private List<String> buildFixStepsA(BotGroupAssignment a) {
        if (a.isHealthy() || a.isPending()) return List.of();
        return List.of(
                "Open your Telegram group",
                "Tap the group name at the top → Edit → Administrators",
                "Tap 'Add Administrator' and search for @" + a.getRegisteredBot().getBotUsername(),
                "Enable the 'Read Messages' permission",
                "Tap Save",
                "Click 'Re-check' below to confirm"
        );
    }

    private List<String> buildFixStepsB(BotGroupAssignment a) {
        if (a.isHealthy() || a.isPending()) return List.of();
        return List.of(
                "Open Telegram and message @BotFather",
                "Send: /mybots",
                "Select @" + a.getRegisteredBot().getBotUsername(),
                "Tap 'Bot Settings'",
                "Tap 'Group Privacy'",
                "Tap 'Turn off'",
                "Remove @" + a.getRegisteredBot().getBotUsername() + " from your group",
                "Re-add the bot to the group",
                "Click 'Re-check' below to confirm"
        );
    }


    private AdminDtos.RegisteredBotDto toSummaryDto(RegisteredBot bot) {
        List<BotGroupAssignment> groups = assignmentRepo.findByRegisteredBotIdAndActiveTrue(bot.getId());
        long unhealthy = groups.stream()
                .filter(g -> g.isWarning() || g.isBlocked())
                .count();
        return new AdminDtos.RegisteredBotDto(
                bot.getId(),
                bot.getBotUsername(),
                bot.getBotName(),
                bot.isActive(),
                groups.size(),
                (int) unhealthy,
                bot.getRegisteredAt()
        );
    }

    private AdminDtos.RegisteredBotDetailDto toDetailDto(RegisteredBot bot,
                                                         List<BotGroupAssignment> groups) {
        return new AdminDtos.RegisteredBotDetailDto(
                bot.getId(),
                bot.getBotUsername(),
                bot.getBotName(),
                bot.getPersonality(),
                bot.isActive(),
                groups.stream().map(this::toAssignmentDto).collect(Collectors.toList()),
                bot.getRegisteredAt()
        );
    }

    private AdminDtos.BotGroupAssignmentDto toAssignmentDto(BotGroupAssignment a) {
        return new AdminDtos.BotGroupAssignmentDto(
                a.getId(),
                a.getGroupId(),
                a.getGroupTitle(),
                a.getOnboardingStatus(),
                a.getOnboardingNotes(),
                a.getLastCheckedAt(),
                a.getAddedAt()
        );
    }

    private RegisteredBot requireAccessibleBot(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (!bot.isActive()) {
            throw new NoSuchElementException("Bot not found: " + botId);
        }
        if (!principal.isSuperAdmin() && !principal.getOwnerId().equals(bot.getOwnerId())) {
            throw new AccessDeniedException("You do not own this bot.");
        }
        return bot;
    }

    private Long resolveOwnerId(Long botId, AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return botRepo.findById(botId).map(RegisteredBot::getOwnerId).orElse(null);
        }
        return principal.getOwnerId();
    }
}
