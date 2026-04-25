package uz.zyrak.admin.groups;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.bots.OnboardingVerifierService.OnboardingResult;
import uz.zyrak.admin.dto.AdminDtos;
import uz.zyrak.admin.dto.GroupSummaryDto;
import uz.zyrak.admin.subscription.PlanEnforcer;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;
import uz.zyrak.bot.BotMood;
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.repository.BotMoodRepository;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.bot.repository.OwnerDirectiveRepository;
import uz.zyrak.gemini.TokenUsageTracker;
import uz.zyrak.group.Group;
import uz.zyrak.group.GroupConfig;
import uz.zyrak.group.GroupService;
import uz.zyrak.group.repository.GroupConfigRepository;
import uz.zyrak.group.repository.GroupRepository;
import uz.zyrak.group.repository.GroupTelegramAdminRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminGroupService {

    private final GroupRepository groupRepository;
    private final GroupConfigRepository groupConfigRepository;
    private final BotMoodRepository botMoodRepository;
    private final OwnerDirectiveRepository ownerDirectiveRepository;
    private final MemberProfileRepository memberProfileRepository;
    private final GroupService groupService;
    private final PlanEnforcer planEnforcer;
    private final GroupTelegramAdminRepository groupTelegramAdminRepo;
    private final SubscriptionService subscriptionService;
    private final TokenUsageTracker tokenUsageTracker;

    @Transactional(readOnly = true)
    public Page<GroupSummaryDto> listGroups(AdminUserDetails principal, Integer page, Integer size) {
        PageRequest pageable = PageRequest.of(page, size);
        OffsetDateTime now = OffsetDateTime.now();

        Page<GroupSummaryDto> dtoPage;
        if (principal.isSuperAdmin()) {
            dtoPage = groupRepository.findAllGroupSummaries(now, pageable);
        } else if (principal.getTelegramId() != null) {
            // Show both groups they own and groups they are Telegram admin of.
            // findGroupSummariesByTelegramUserId joins group_telegram_admins which includes
            // the creator row, so owner's own groups are naturally included.
            dtoPage = groupRepository.findGroupSummariesByTelegramUserId(
                    principal.getTelegramId(), now, pageable);
        } else {
            // Classic (non-Telegram) account — scope by ownerId only
            dtoPage = groupRepository.findGroupSummariesByOwnerId(
                    principal.getOwnerId(), now, pageable);
        }

        return dtoPage.map(dto -> {
            GroupSummaryDto enriched = dto;
            if (dto.currentMood() == null) {
                BotMood defaultMood = defaultMood(dto.groupId());
                enriched = new GroupSummaryDto(
                        dto.groupId(), dto.title(), dto.active(), dto.memberCount(),
                        defaultMood.getMood(), defaultMood.getEnergy(),
                        dto.activeDirectives(), dto.lastActiveAt(),
                        dto.onboardingStatus(), dto.onboardingNotes(), dto.lastVerifiedAt()
                );
            }
            return enriched.withTokenUsage(buildGroupTokenUsage(enriched.groupId(), principal));
        });
    }

    @Transactional(readOnly = true)
    public AdminDtos.GroupDetailDto getDetail(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> defaultConfig(group));

        BotMood mood = botMoodRepository
                .findByGroupId(groupId)
                .orElseGet(() -> defaultMood(groupId));

        return new AdminDtos.GroupDetailDto(
                group.getGroupId(),
                group.getTitle(),
                group.getOwnerId(),
                group.getLanguage(),
                group.getActive(),
                group.getAddedAt(),
                group.getLastActiveAt(),
                group.getOnboardingStatus(),
                group.getOnboardingNotes(),
                group.getLastVerifiedAt(),
                toConfigDto(config),
                toMoodDto(mood)
        );
    }

    @Transactional
    public GroupSummaryDto setStatus(Long groupId, boolean active, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        if (!active) {
            group.setActive(false);
            groupRepository.save(group);
            log.info("[AdminGroup] group={} deactivated by={}", groupId, principal.getUsername());
            return toSummary(group);
        }

        // Check plan group limit before activating
        planEnforcer.requireGroupSlot(principal);

        // Verify the bot is actually in the group before enabling
        OnboardingResult result = groupService.verifyGroupHealth(groupId);
        group = requireGroup(groupId); // reload after verification updated it

        if ("blocked".equals(result.status())) {
            throw new IllegalStateException(
                    "Cannot reactivate: bot is not in this group. " +
                            "Add @zyrakuzbot to the group first, then reactivate. " +
                            "Details: " + result.buildNotes());
        }

        log.info("[AdminGroup] group={} activated status={} by={}",
                groupId, result.status(), principal.getUsername());
        return toSummary(group);
    }

    @Transactional
    public AdminDtos.GroupVerifyResponse verifyGroup(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        OnboardingResult result = groupService.verifyGroupHealth(groupId);
        group = requireGroup(groupId); // reload

        List<String> fixSteps = "blocked".equals(result.status()) || "warning".equals(result.status())
                ? List.of(
                "Open your Telegram group",
                "Tap the group name → Edit → Administrators",
                "Tap 'Add Administrator' and search for @zyrakuzbot",
                "Enable at least 'Read Messages' permission",
                "Tap Save, then click Re-check")
                : List.of();

        return new AdminDtos.GroupVerifyResponse(
                groupId,
                group.getTitle(),
                result.status(),
                result.buildNotes(),
                fixSteps,
                group.getLastVerifiedAt()
        );
    }

    @Transactional(readOnly = true)
    public AdminDtos.GroupConfigDto getConfig(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> defaultConfig(requireGroup(groupId)));
        return toConfigDto(config);
    }

    @Transactional
    public AdminDtos.GroupConfigDto updateConfig(Long groupId,
                                                 AdminDtos.UpdateGroupConfigRequest req,
                                                 AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);
        SubscriptionPlan effectivePlan = resolveEffectivePlan(principal, group);

        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> GroupConfig.builder().group(group).build());

        if (req.baseMood() != null && !req.baseMood().isBlank())
            config.setBaseMood(req.baseMood());
        if (req.responseRate() != null) {
            int rate = req.responseRate();
            int cap = effectivePlan.responseRateCap();
            if (cap >= 0) rate = Math.min(rate, cap);
            config.setResponseRate((short) rate);
        }
        if (req.customPrompt() != null) {
            if (!req.customPrompt().isBlank()) {
                planEnforcer.requireCustomPrompt(effectivePlan);
            }
            config.setCustomPrompt(req.customPrompt().isBlank() ? null : req.customPrompt());
        }

        groupConfigRepository.save(config);
        log.info("[AdminGroup] Config updated for group={} by={}", groupId, principal.getUsername());
        return toConfigDto(config);
    }

    @Transactional(readOnly = true)
    public AdminDtos.BotMoodDto getMood(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        BotMood mood = botMoodRepository
                .findByGroupId(groupId)
                .orElseGet(() -> defaultMood(groupId));
        return toMoodDto(mood);
    }

    @Transactional(readOnly = true)
    public List<AdminDtos.DirectiveSummaryDto> getDirectives(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);
        planEnforcer.requireDirectives(resolveEffectivePlan(principal, group));
        return ownerDirectiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now())
                .stream()
                .map(d -> new AdminDtos.DirectiveSummaryDto(
                        d.getId(),
                        d.getDirective(),
                        d.getRawText(),
                        d.getActive(),
                        d.getIssuedAt(),
                        d.getExpiresAt(),
                        d.getRevokedAt()
                ))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Page<AdminDtos.MemberProfileDto> getMembers(Long groupId, AdminUserDetails principal, Integer page, Integer size) {
        assertAccess(principal, requireGroup(groupId));
        Page<MemberProfile> profiles = memberProfileRepository.findByIdGroupId(groupId, PageRequest.of(page, size));
        return profiles.map(p -> new AdminDtos.MemberProfileDto(
                p.getId().getUserId(),
                p.getName(),
                p.getTraits(),
                p.getBotAttitude(),
                p.getSpeechStyle(),
                p.getCatchphrases(),
                p.getJokePatterns(),
                p.getLastUpdated() != null ? p.getLastUpdated() : null
        ));
    }

    @Transactional(readOnly = true)
    public List<AdminDtos.GroupTelegramAdminDto> listGroupAdmins(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        return groupTelegramAdminRepo.findByIdGroupId(groupId).stream()
                .map(a -> new AdminDtos.GroupTelegramAdminDto(
                        a.getTelegramUserId(),
                        a.getRole(),
                        a.getSyncedAt()
                ))
                .collect(Collectors.toList());
    }

    private AdminDtos.TokenUsageDto buildGroupTokenUsage(Long groupId, AdminUserDetails principal) {
        try {
            SubscriptionPlan plan = resolveEffectivePlan(principal,
                    groupRepository.findByGroupId(groupId).orElse(null));
            long budget = plan.dailyTokenBudget();
            long used = tokenUsageTracker.getGroupTokensUsed(groupId);
            boolean inCooldown = tokenUsageTracker.isGroupInCooldown(groupId);
            long cooldownMs = tokenUsageTracker.getGroupCooldownRemainingMs(groupId);
            double pct = budget > 0 ? Math.round((used * 100.0 / budget) * 10.0) / 10.0 : 0.0;
            return new AdminDtos.TokenUsageDto(used, budget, pct, inCooldown, cooldownMs);
        } catch (Exception e) {
            return AdminDtos.TokenUsageDto.empty(SubscriptionPlan.FREE.dailyTokenBudget());
        }
    }

    private void assertAccess(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return;
        // Owner access — ownerId matches the group creator's Telegram ID
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(group.getOwnerId())) return;
        // Telegram admin access — their telegramId must be in the sync table for this group
        if (principal.getTelegramId() != null
                && groupTelegramAdminRepo.existsByIdGroupIdAndIdTelegramUserId(
                group.getGroupId(), principal.getTelegramId())) return;
        throw new AccessDeniedException("You do not have access to group: " + group.getGroupId());
    }

    /**
     * Resolves the plan to use for feature gate checks on a given group.
     * For group admins who are not the owner, features are gated by the group owner's plan,
     * not the admin's own plan (the admin may be on FREE while the owner is on PRO).
     */
    private SubscriptionPlan resolveEffectivePlan(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return SubscriptionPlan.ENTERPRISE;
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(group.getOwnerId())) {
            return principal.getPlan();
        }
        // Group admin — use the owner's plan
        return subscriptionService.getActivePlan(group.getOwnerId());
    }

    private GroupSummaryDto toSummary(Group group) {
        BotMood mood = botMoodRepository
                .findByGroupId(group.getGroupId())
                .orElseGet(() -> defaultMood(group.getGroupId()));

        int activeDirectives = ownerDirectiveRepository
                .findActiveByGroupId(group.getGroupId(), OffsetDateTime.now())
                .size();

        int memberCount = memberProfileRepository
                .findByIdGroupId(group.getGroupId())
                .size();

        return new GroupSummaryDto(
                group.getGroupId(),
                group.getTitle(),
                group.getActive(),
                memberCount,
                mood.getMood(),
                mood.getEnergy(),
                activeDirectives,
                group.getLastActiveAt(),
                group.getOnboardingStatus(),
                group.getOnboardingNotes(),
                group.getLastVerifiedAt()
        );
    }

    private AdminDtos.GroupConfigDto toConfigDto(GroupConfig c) {
        return new AdminDtos.GroupConfigDto(
                c.getBotName(),
                c.getBaseMood(),
                c.getResponseRate(),
                c.getCustomPrompt()
        );
    }

    private AdminDtos.BotMoodDto toMoodDto(BotMood m) {
        return new AdminDtos.BotMoodDto(m.getMood(), m.getEnergy(), m.getReason(), m.getUpdatedAt());
    }

    private Group requireGroup(Long groupId) {
        return groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Group not found for ID: " + groupId));
    }

    private GroupConfig defaultConfig(Group group) {
        return GroupConfig.builder()
                .group(group)
                .botName("Zyrak")
                .baseMood("neutral")
                .responseRate((short) 50)
                .build();
    }

    private BotMood defaultMood(Long groupId) {
        BotMood m = new BotMood();
        m.setGroupId(groupId);
        m.setMood("neutral");
        m.setEnergy((short) 60);
        m.setUpdatedAt(OffsetDateTime.now());
        return m;
    }
}