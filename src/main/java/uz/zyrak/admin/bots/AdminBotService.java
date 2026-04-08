package uz.zyrak.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos.*;
import uz.zyrak.admin.subscription.PlanEnforcer;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBotService {

    private final BotRegistryService registry;
    private final RegisteredBotRepository botRepo;
    private final BotKnowledgeService knowledgeService;
    private final PlanEnforcer planEnforcer;

    // ── List

    @Transactional(readOnly = true)
    public List<RegisteredBotDto> listBots(AdminUserDetails principal, boolean includeInactive) {
        List<RegisteredBot> bots;
        if (includeInactive) {
            bots = principal.isSuperAdmin()
                    ? registry.listAllBotsAll()
                    : registry.listBotsForOwnerAll(principal.getOwnerId());
        } else {
            bots = principal.isSuperAdmin()
                    ? registry.listAllBots()
                    : registry.listBotsForOwner(principal.getOwnerId());
        }
        return bots.stream().map(this::toSummaryDto).collect(Collectors.toList());
    }

    // ── Detail

    @Transactional(readOnly = true)
    public RegisteredBotDetailDto getDetail(Long botId, AdminUserDetails principal) {
        return toDetailDto(requireAccessibleBot(botId, principal));
    }

    @Transactional
    public RegisteredBotDto register(RegisterBotRequest req, AdminUserDetails principal) {
        planEnforcer.requireBotSlot(principal);
        if (req.personaTemplate() == PersonaTemplate.CUSTOM) {
            planEnforcer.requireCustomPersona(principal);
        } else if (req.personaTemplate() != null
                && req.personaTemplate() != PersonaTemplate.ZYRAK) {
            planEnforcer.requirePersonaTypes(principal);
        }
        Long ownerId = principal.isSuperAdmin() ? req.ownerId() : principal.getOwnerId();
        RegisteredBot bot = registry.register(ownerId, req.plainToken(), req.personaTemplate());
        return toSummaryDto(bot);
    }

    @Transactional
    public RegisteredBotDto update(Long botId, UpdateBotRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        PersonaTemplate newPersona = req.personaTemplate();
        if (newPersona == PersonaTemplate.CUSTOM) {
            planEnforcer.requireCustomPersona(principal);
        } else if (newPersona != null && newPersona != PersonaTemplate.ZYRAK) {
            planEnforcer.requirePersonaTypes(principal);
        }
        // ZYRAK persona: always allowed regardless of plan
        bot.setPersonaTemplate(newPersona);
        botRepo.save(bot);
        return toSummaryDto(bot);
    }

    @Transactional
    public RegisteredBotDetailDto updatePersonaConfig(Long botId,
                                                      UpdatePersonaConfigRequest req,
                                                      AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        // Only enforce persona-types plan gate when the bot is a non-ZYRAK persona.
        // ZYRAK (free tier default) can always save config (customInstructions, etc.).
        if (bot.getPersonaTemplate() != PersonaTemplate.ZYRAK) {
            planEnforcer.requirePersonaTypes(principal);
        }
        Long ownerId = resolveOwnerId(botId, principal);
        RegisteredBot updated = knowledgeService.updatePersonaConfig(
                botId, ownerId,
                req.communicationStyle(),
                req.businessName(), req.businessDescription(),
                req.escalationContact(), req.customInstructions());
        return toDetailDto(updated);
    }

    public List<StyleOptionDto> getStyleOptions(PersonaTemplate personaTemplate) {
        return CommunicationStyle.forPersona(personaTemplate).stream()
                .map(s -> new StyleOptionDto(s.name(), s.getDisplayName()))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public KnowledgeSummaryDto getKnowledgeSummary(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        Map<BotKnowledgeItem.KnowledgeCategory, Long> counts =
                knowledgeService.getCategoryCounts(botId, ownerId);
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        List<KnowledgeCategoryCountDto> categories = counts.entrySet().stream()
                .map(e -> new KnowledgeCategoryCountDto(e.getKey().name(), e.getValue()))
                .collect(Collectors.toList());
        return new KnowledgeSummaryDto(categories, total);
    }

    @Transactional(readOnly = true)
    public PageDto<KnowledgeItemDto> listKnowledgeByCategory(Long botId,
                                                             BotKnowledgeItem.KnowledgeCategory category,
                                                             int page, int size,
                                                             AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        var result = knowledgeService.listItemsByCategory(botId, ownerId, category, page, size);
        List<KnowledgeItemDto> content = result.getContent().stream()
                .map(i -> new KnowledgeItemDto(i.getId(), i.getCategory().name(),
                        i.getItemKey(), i.getItemValue()))
                .collect(Collectors.toList());
        return new PageDto<>(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public KnowledgeItemDto upsertKnowledgeItem(Long botId,
                                                UpsertKnowledgeItemRequest req,
                                                AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        BotKnowledgeItem item = knowledgeService.upsertItem(
                botId, ownerId, req.category(), req.itemKey(), req.itemValue());
        return new KnowledgeItemDto(item.getId(), item.getCategory().name(),
                item.getItemKey(), item.getItemValue());
    }

    @Transactional
    public void deleteKnowledgeItem(Long botId, Long itemId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        Long ownerId = resolveOwnerId(botId, principal);
        knowledgeService.deleteItem(botId, ownerId, itemId);
    }

    @Transactional
    public void deactivate(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        registry.deactivate(botId, resolveOwnerId(botId, principal));
    }

    @Transactional
    public RegisteredBotDto reactivate(Long botId, AdminUserDetails principal) {
        requireAnyBot(botId, principal);
        RegisteredBot bot = registry.reactivate(botId, resolveOwnerIdAny(botId, principal));
        return toSummaryDto(bot);
    }

    @Transactional
    public void deletePermanently(Long botId, AdminUserDetails principal) {
        requireAnyBot(botId, principal);
        registry.deletePermanently(botId, resolveOwnerIdAny(botId, principal));
    }

    public SetupInstructionsResponse getSetupInstructions(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        return new SetupInstructionsResponse(
                bot.getBotUsername(),
                bot.getBotName(),
                List.of(
                        "Open Telegram and go to your linked discussion group",
                        "Tap the group name → Edit → Administrators",
                        "Tap 'Add Administrator' and search for @" + bot.getBotUsername(),
                        "Enable at minimum: 'Read Messages' and 'Send Messages'",
                        "Tap Save — the bot will activate automatically"
                )
        );
    }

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
                buildFixSteps(bot),
                bot.getLastVerifiedAt()
        );
    }

    // ── Fix instructions

    private List<String> buildFixSteps(RegisteredBot bot) {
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
                bot.getCommunicationStyle(),
                bot.getBusinessName(),
                bot.getBusinessDescription(),
                bot.getEscalationContact(),
                bot.getCustomInstructions(),
                bot.isActive(),
                bot.getGroupId(),
                bot.getGroupTitle(),
                bot.isGroupActive(),
                bot.getOnboardingStatus(),
                bot.getOnboardingNotes(),
                buildFixSteps(bot),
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

    private RegisteredBot requireAnyBot(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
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

    private Long resolveOwnerIdAny(Long botId, AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return botRepo.findById(botId).map(RegisteredBot::getOwnerId).orElse(null);
        }
        return principal.getOwnerId();
    }
}