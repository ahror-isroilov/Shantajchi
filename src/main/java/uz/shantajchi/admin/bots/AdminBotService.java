package uz.shantajchi.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos;
import uz.shantajchi.admin.dto.AdminDtos.*;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBotService {

    private final BotRegistryService      registry;
    private final RegisteredBotRepository botRepo;

    // ── List

    @Transactional(readOnly = true)
    public List<RegisteredBotDto> listBots(AdminUserDetails principal) {
        List<RegisteredBot> bots = principal.isSuperAdmin()
                ? registry.listAllBots()
                : registry.listBotsForOwner(principal.getOwnerId());
        return bots.stream().map(this::toSummaryDto).collect(Collectors.toList());
    }

    // ── Detail

    @Transactional(readOnly = true)
    public RegisteredBotDetailDto getDetail(Long botId, AdminUserDetails principal) {
        return toDetailDto(requireAccessibleBot(botId, principal));
    }

    // ── Register

    @Transactional
    public RegisteredBotDto register(RegisterBotRequest req, AdminUserDetails principal) {
        Long ownerId = principal.isSuperAdmin() ? null : principal.getOwnerId();
        RegisteredBot bot = registry.register(
                ownerId, req.plainToken(), req.personaTemplate(), req.personality());
        return toSummaryDto(bot);
    }

    // ── Update

    @Transactional
    public RegisteredBotDto update(Long botId, UpdateBotRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        if (req.personaTemplate() != null) {
            bot.setPersonaTemplate(req.personaTemplate());
        }
        if (req.personality() != null) {
            bot.setPersonality(req.personality().isBlank() ? null : req.personality());
        }
        botRepo.save(bot);
        return toSummaryDto(bot);
    }

    // ── Deactivate

    @Transactional
    public void deactivate(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        registry.deactivate(botId, resolveOwnerId(botId, principal));
    }

    // ── Group assignment

    @Transactional
    public RegisteredBotDetailDto assignGroup(Long botId, AssignGroupRequest req,
                                              AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        RegisteredBot bot = registry.assignGroup(botId, ownerId, req.groupId(), null);
        return toDetailDto(bot);
    }

    @Transactional
    public RegisteredBotDetailDto unassignGroup(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        RegisteredBot bot = registry.unassignGroup(botId, ownerId);
        return toDetailDto(bot);
    }

    // ── Verification

    @Transactional
    public VerifyBotResponse verify(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        RegisteredBot bot = registry.reverify(botId, ownerId);
        return new VerifyBotResponse(
                bot.getId(),
                bot.getGroupId(),
                bot.getGroupTitle(),
                bot.getOnboardingStatus(),
                bot.getOnboardingNotes(),
                buildFixStepsA(bot),
                buildFixStepsB(bot),
                bot.getLastVerifiedAt()
        );
    }

    // ── Fix instructions

    private List<String> buildFixStepsA(RegisteredBot bot) {
        if (bot.isHealthy() || bot.isPending()) return List.of();
        return List.of(
                "Open your Telegram group",
                "Tap the group name at the top → Edit → Administrators",
                "Tap 'Add Administrator' and search for @" + bot.getBotUsername(),
                "Enable at least 'Read Messages' permission",
                "Tap Save",
                "Click 'Re-check' below to confirm"
        );
    }

    private List<String> buildFixStepsB(RegisteredBot bot) {
        if (bot.isHealthy() || bot.isPending()) return List.of();
        return List.of(
                "Open Telegram and message @BotFather",
                "Send: /mybots",
                "Select @" + bot.getBotUsername(),
                "Tap 'Bot Settings'",
                "Tap 'Group Privacy'",
                "Tap 'Turn off'",
                "Remove @" + bot.getBotUsername() + " from your group",
                "Re-add the bot to the group",
                "Click 'Re-check' below to confirm"
        );
    }

    // ── Mappers

    private RegisteredBotDto toSummaryDto(RegisteredBot bot) {
        return new RegisteredBotDto(
                bot.getId(),
                bot.getBotUsername(),
                bot.getBotName(),
                bot.getPersonaTemplate(),
                bot.isActive(),
                bot.getGroupId(),
                bot.getGroupTitle(),
                bot.getOnboardingStatus(),
                bot.getRegisteredAt()
        );
    }

    private RegisteredBotDetailDto toDetailDto(RegisteredBot bot) {
        return new RegisteredBotDetailDto(
                bot.getId(),
                bot.getBotUsername(),
                bot.getBotName(),
                bot.getPersonaTemplate(),
                bot.getPersonality(),
                bot.isActive(),
                bot.getGroupId(),
                bot.getGroupTitle(),
                bot.isGroupActive(),
                bot.getOnboardingStatus(),
                bot.getOnboardingNotes(),
                buildFixStepsA(bot),
                buildFixStepsB(bot),
                bot.getLastVerifiedAt(),
                bot.getRegisteredAt()
        );
    }

    // ── Access guards

    private RegisteredBot requireAccessibleBot(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (!bot.isActive()) throw new NoSuchElementException("Bot not found: " + botId);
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