package uz.zyrak.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos;
import uz.zyrak.admin.dto.AdminDtos.*;
import uz.zyrak.admin.subscription.PlanEnforcer;
import uz.zyrak.admin.subscription.PlanLimitException;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;
import uz.zyrak.gemini.TokenUsageTracker;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBotService {

    private final BotRegistryService registry;
    private final RegisteredBotRepository botRepo;
    private final BotKnowledgeService knowledgeService;
    private final KnowledgeImportService importService;
    private final PlanEnforcer planEnforcer;
    private final SubscriptionService subscriptionService;
    private final PersonaGenerationService personaGenerationService;
    private final TokenUsageTracker tokenUsageTracker;

    @org.springframework.beans.factory.annotation.Value("${bot.telegram.username}")
    private String managerBotUsername;

    public String getManagerBotUsername() { return managerBotUsername; }

    // List

    @Transactional(readOnly = true)
    public List<RegisteredBotDto> listBots(AdminUserDetails principal, boolean includeInactive) {
        if (principal.isSuperAdmin()) {
            List<RegisteredBot> bots = includeInactive
                    ? registry.listAllBotsAll()
                    : registry.listAllBots();
            return bots.stream().map(this::toSummaryDto).collect(Collectors.toList());
        }

        // Bots the principal owns directly
        List<RegisteredBot> bots = new java.util.ArrayList<>(includeInactive
                ? registry.listBotsForOwnerAll(principal.getOwnerId())
                : registry.listBotsForOwner(principal.getOwnerId()));

        // Bots accessible because the principal is a Telegram admin of the assigned group
        if (principal.getTelegramId() != null) {
            List<RegisteredBot> adminBots =
                    botRepo.findByGroupAdminTelegramUserId(principal.getTelegramId());
            Set<Long> seen = bots.stream()
                    .map(RegisteredBot::getId)
                    .collect(java.util.stream.Collectors.toSet());
            adminBots.stream()
                    .filter(b -> !seen.contains(b.getId()))
                    .filter(b -> includeInactive || b.isActive())
                    .forEach(bots::add);
        }

        return bots.stream().map(this::toSummaryDto).collect(Collectors.toList());
    }

    // Detail

    @Transactional(readOnly = true)
    public RegisteredBotDetailDto getDetail(Long botId, AdminUserDetails principal) {
        return toDetailDto(requireAccessibleBot(botId, principal));
    }

    // Register

    @Transactional
    public RegisteredBotDto register(RegisterBotRequest req, AdminUserDetails principal) {
        Long ownerId = principal.isSuperAdmin() ? req.ownerId() : principal.getOwnerId();

        if (!principal.isSuperAdmin()) {
            planEnforcer.requireBotSlot(principal);
            if (req.personaTemplate() == PersonaTemplate.CUSTOM) {
                planEnforcer.requireCustomPersona(principal);
            } else if (req.personaTemplate() != null
                    && req.personaTemplate() != PersonaTemplate.ZYRAK) {
                planEnforcer.requirePersonaTypes(principal);
            }
        }

        RegisteredBot bot = registry.register(ownerId, req.plainToken(), req.personaTemplate());

        if (principal.isSuperAdmin() && ownerId != null) {
            long botCount = botRepo.countByOwnerIdAndActiveTrue(ownerId);
            SubscriptionPlan needed = botCount <= 1 ? SubscriptionPlan.BUSINESS : SubscriptionPlan.ENTERPRISE;
            subscriptionService.autoUpgradeIfNeeded(ownerId, needed,
                    "Auto-upgraded by super admin: bot registered (" + botCount + " active total)");
        }

        return toSummaryDto(bot);
    }

    // Update persona template

    @Transactional
    public RegisteredBotDto update(Long botId, UpdateBotRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        PersonaTemplate newPersona = req.personaTemplate();

        if (!principal.isSuperAdmin()) {
            if (newPersona == PersonaTemplate.CUSTOM) {
                planEnforcer.requireCustomPersona(principal);
            } else if (newPersona != null && newPersona != PersonaTemplate.ZYRAK) {
                planEnforcer.requirePersonaTypes(principal);
            }
        }

        bot.setPersonaTemplate(newPersona);

        // When switching away from CUSTOM, clear the generated persona fields so
        // the old custom system instructions don't bleed into the new persona's context.
        if (newPersona != PersonaTemplate.CUSTOM) {
            bot.setPersonality(null);
            bot.setPersonaDescription(null);
            bot.setPersonaIcon(null);
            bot.setPersonaColor(null);
            bot.setChitChatMode(false);
        }

        botRepo.save(bot);

        if (principal.isSuperAdmin() && bot.getOwnerId() != null) {
            SubscriptionPlan needed = requiredPlanForPersona(newPersona);
            if (needed != null) {
                subscriptionService.autoUpgradeIfNeeded(bot.getOwnerId(), needed,
                        "Auto-upgraded by super admin: persona set to " + newPersona);
            }
        }

        return toSummaryDto(bot);
    }

    // Update persona config

    @Transactional
    public RegisteredBotDetailDto updatePersonaConfig(Long botId,
                                                      UpdatePersonaConfigRequest req,
                                                      AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        if (!principal.isSuperAdmin()) {
            // Resolve the effective plan from the bot's actual owner — a group admin
            // should be gated by the bot owner's plan, not their own.
            Long effectiveOwnerId = bot.getOwnerId();
            SubscriptionPlan effectivePlan = subscriptionService.getActivePlan(effectiveOwnerId);
            if (bot.getPersonaTemplate() == PersonaTemplate.CUSTOM) {
                if (!effectivePlan.canUseCustomPersona()) {
                    throw new PlanLimitException(
                            "CUSTOM_PERSONA", effectivePlan, SubscriptionPlan.ENTERPRISE);
                }
            } else if (bot.getPersonaTemplate() != PersonaTemplate.ZYRAK) {
                if (!effectivePlan.canUsePersonaTypes()) {
                    throw new PlanLimitException(
                            "PERSONA_TYPES", effectivePlan, SubscriptionPlan.BUSINESS);
                }
            }
        }
        Long ownerId = resolveOwnerId(botId, principal);
        RegisteredBot updated = knowledgeService.updatePersonaConfig(
                botId, ownerId,
                req.communicationStyle(),
                req.businessName(), req.businessDescription(),
                req.escalationContact(), req.customInstructions());

        // chitChatMode and responseRate are only relevant for CUSTOM persona
        if (updated.getPersonaTemplate() == PersonaTemplate.CUSTOM) {
            if (req.chitChatMode() != null) {
                updated.setChitChatMode(req.chitChatMode());
            }
            if (req.responseRate() != null) {
                int rate = Math.clamp(req.responseRate(), 0, 100);
                updated.setResponseRate((short) rate);
            }
            botRepo.save(updated);
        }

        return toDetailDto(updated);
    }

    // Style options

    public List<StyleOptionDto> getStyleOptions(PersonaTemplate personaTemplate) {
        return CommunicationStyle.forPersona(personaTemplate).stream()
                .map(s -> new StyleOptionDto(s.name(), s.getDisplayName()))
                .collect(Collectors.toList());
    }

    // Knowledge base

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
                        i.getItemKey(), i.getItemValue(), i.getExpiresAt(), i.getSource().name()))
                .collect(Collectors.toList());
        return new PageDto<>(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public KnowledgeItemDto upsertKnowledgeItem(Long botId,
                                                UpsertKnowledgeItemRequest req,
                                                AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        planEnforcer.requireKnowledgeBase(principal);
        Long ownerId = resolveOwnerId(botId, principal);
        BotKnowledgeItem item = knowledgeService.upsertItemWithExpiry(
                botId, ownerId, req.category(), req.itemKey(), req.itemValue(),
                req.expiresAt(), BotKnowledgeItem.KnowledgeSource.MANUAL);
        return new KnowledgeItemDto(item.getId(), item.getCategory().name(),
                item.getItemKey(), item.getItemValue(),
                item.getExpiresAt(), item.getSource().name());
    }

    @Transactional
    public void deleteKnowledgeItem(Long botId, Long itemId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        planEnforcer.requireKnowledgeBase(principal);
        Long ownerId = resolveOwnerId(botId, principal);
        knowledgeService.deleteItem(botId, ownerId, itemId);
    }

    // Lifecycle

    @Transactional
    public void deactivate(Long botId, AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        registry.deactivate(botId, resolveOwnerId(botId, principal));
    }

    @Transactional
    public RegisteredBotDto reactivate(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = requireAnyBot(botId, principal);

        if (!principal.isSuperAdmin()) {
            planEnforcer.requireBotSlot(principal);
        }

        RegisteredBot reactivated = registry.reactivate(botId, resolveOwnerIdAny(botId, principal));

        if (principal.isSuperAdmin() && bot.getOwnerId() != null) {
            long botCount = botRepo.countByOwnerIdAndActiveTrue(bot.getOwnerId());
            SubscriptionPlan needed = botCount <= 1 ? SubscriptionPlan.BUSINESS : SubscriptionPlan.ENTERPRISE;
            subscriptionService.autoUpgradeIfNeeded(bot.getOwnerId(), needed,
                    "Auto-upgraded by super admin: bot reactivated (" + botCount + " active total)");
        }

        return toSummaryDto(reactivated);
    }

    @Transactional
    public void deletePermanently(Long botId, AdminUserDetails principal) {
        requireAnyBot(botId, principal);
        registry.deletePermanently(botId, resolveOwnerIdAny(botId, principal));
    }

    // Setup & verify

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

    // Helpers

    private SubscriptionPlan requiredPlanForPersona(PersonaTemplate persona) {
        if (persona == null) return null;
        return switch (persona) {
            case CUSTOM -> SubscriptionPlan.ENTERPRISE;
            case BUSINESS_ASSISTANT, COMMUNITY_MANAGER -> SubscriptionPlan.BUSINESS;
            case ZYRAK -> null;
        };
    }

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

    private RegisteredBotDto toSummaryDto(RegisteredBot bot) {
        AdminDtos.TokenUsageDto tokenUsage = buildBotTokenUsage(bot);
        if (tokenUsage == null) tokenUsage = AdminDtos.TokenUsageDto.empty(SubscriptionPlan.FREE.dailyTokenBudget());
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
        ).withTokenUsage(tokenUsage);
    }

    private AdminDtos.TokenUsageDto buildBotTokenUsage(RegisteredBot bot) {
        try {
            if (bot.getOwnerId() == null) {
                log.debug("[AdminBot] Bot {} has null ownerId, returning empty token usage", bot.getId());
                return AdminDtos.TokenUsageDto.empty(SubscriptionPlan.FREE.dailyTokenBudget());
            }
            SubscriptionPlan plan = subscriptionService.getActivePlan(bot.getOwnerId());
            long budget = plan.dailyTokenBudget();
            long used = tokenUsageTracker.getBotTokensUsed(bot.getId());
            boolean inCooldown = tokenUsageTracker.isBotInCooldown(bot.getId());
            long cooldownMs = tokenUsageTracker.getBotCooldownRemainingMs(bot.getId());
            double pct = budget > 0 ? Math.round((used * 100.0 / budget) * 10.0) / 10.0 : 0.0;
            return new AdminDtos.TokenUsageDto(used, budget, pct, inCooldown, cooldownMs);
        } catch (Exception e) {
            log.warn("[AdminBot] buildBotTokenUsage failed for bot={}: {}", bot.getId(), e.getMessage());
            return AdminDtos.TokenUsageDto.empty(SubscriptionPlan.FREE.dailyTokenBudget());
        }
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
                bot.getPersonaDescription(),
                bot.getPersonaIcon(),
                bot.getPersonaColor(),
                bot.isChitChatMode(),
                bot.getResponseRate(),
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

    @Transactional(readOnly = true)
    public OptimizePersonaDescriptionResponse optimizePersonaDescription(
            Long botId, OptimizePersonaDescriptionRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        if (!principal.isSuperAdmin()) planEnforcer.requireCustomPersona(principal);
        if (bot.getPersonaTemplate() != PersonaTemplate.CUSTOM) {
            throw new IllegalStateException("Bot is not using CUSTOM persona");
        }
        String optimized = personaGenerationService.optimizeDescription(req.description());
        return new OptimizePersonaDescriptionResponse(optimized);
    }

    @Transactional
    public RegisteredBotDetailDto generatePersona(
            Long botId, GeneratePersonaRequest req, AdminUserDetails principal) {
        RegisteredBot bot = requireAccessibleBot(botId, principal);
        if (!principal.isSuperAdmin()) planEnforcer.requireCustomPersona(principal);
        if (bot.getPersonaTemplate() != PersonaTemplate.CUSTOM) {
            throw new IllegalStateException("Bot is not using CUSTOM persona");
        }

        PersonaGenerationService.GenerationResult result =
                personaGenerationService.generatePersona(req.description(), bot.getBotName());

        bot.setPersonaDescription(req.description());
        bot.setPersonality(result.systemInstructions());
        bot.setPersonaIcon(result.icon());
        bot.setPersonaColor(result.color());
        bot.setChitChatMode(result.chitChatMode());
        botRepo.save(bot);

        log.info("[AdminBot] Custom persona generated for bot={} icon={} color={} chitChatMode={}",
                botId, result.icon(), result.color(), result.chitChatMode());
        return toDetailDto(bot);
    }

    // Knowledge import

    public String startKnowledgeImport(Long botId, byte[] fileBytes, String filename,
                                       BotKnowledgeItem.KnowledgeCategory defaultCategory,
                                       AdminUserDetails principal) {
        requireAccessibleBot(botId, principal);
        planEnforcer.requireKnowledgeBase(principal);
        Long ownerId = resolveOwnerId(botId, principal);
        return importService.startImport(botId, ownerId, fileBytes, filename, defaultCategory);
    }

    public ImportJobStatusDto getImportStatus(
            String jobId, AdminUserDetails principal) {
        ImportJobStatusDto status = importService.getStatus(jobId);
        if (status == null) throw new java.util.NoSuchElementException("Import job not found: " + jobId);
        return status;
    }

    // Access guards

    private RegisteredBot requireAccessibleBot(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (!bot.isActive()) throw new NoSuchElementException("Bot not found: " + botId);
        if (principal.isSuperAdmin()) return bot;
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(bot.getOwnerId())) return bot;
        if (principal.getTelegramId() != null && bot.getGroupId() != null
                && botRepo.existsByIdAndGroupAdminTelegramUserId(botId, principal.getTelegramId())) {
            return bot;
        }
        throw new AccessDeniedException("You do not have access to this bot.");
    }

    private RegisteredBot requireAnyBot(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (principal.isSuperAdmin()) return bot;
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(bot.getOwnerId())) return bot;
        if (principal.getTelegramId() != null && bot.getGroupId() != null
                && botRepo.existsByIdAndGroupAdminTelegramUserId(botId, principal.getTelegramId())) {
            return bot;
        }
        throw new AccessDeniedException("You do not have access to this bot.");
    }

    private Long resolveOwnerId(Long botId, AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return botRepo.findById(botId).map(RegisteredBot::getOwnerId).orElse(null);
        }
        // Group admins operate under the bot owner's plan — return the bot's actual ownerId
        RegisteredBot bot = botRepo.findById(botId).orElse(null);
        if (bot != null && !bot.getOwnerId().equals(principal.getOwnerId())) {
            return bot.getOwnerId();
        }
        return principal.getOwnerId();
    }

    private Long resolveOwnerIdAny(Long botId, AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return botRepo.findById(botId).map(RegisteredBot::getOwnerId).orElse(null);
        }
        RegisteredBot bot = botRepo.findById(botId).orElse(null);
        if (bot != null && !bot.getOwnerId().equals(principal.getOwnerId())) {
            return bot.getOwnerId();
        }
        return principal.getOwnerId();
    }
}