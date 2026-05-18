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
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.bot.repository.OwnerDirectiveRepository;
import uz.zyrak.bot.tools.GroupToolSettings;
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
            dtoPage = groupRepository.findGroupSummariesByTelegramUserId(
                    principal.getTelegramId(), now, pageable);
        } else {
            dtoPage = groupRepository.findGroupSummariesByOwnerId(
                    principal.getOwnerId(), now, pageable);
        }

        return dtoPage.map(dto ->
                dto.withTokenUsage(buildGroupTokenUsage(dto.groupId(), principal)));
    }

    @Transactional(readOnly = true)
    public AdminDtos.GroupDetailDto getDetail(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> defaultConfig(group));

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
                null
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

        planEnforcer.requireGroupSlot(principal);

        OnboardingResult result = groupService.verifyGroupHealth(groupId);
        group = requireGroup(groupId);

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
        group = requireGroup(groupId);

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
        return null;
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
                p.getLastUpdated()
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

    @Transactional(readOnly = true)
    public GroupToolSettings getToolSettings(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);
        return groupConfigRepository.findByGroupGroupId(groupId)
                .map(GroupToolSettings::fromConfig)
                .orElse(GroupToolSettings.defaults());
    }

    @Transactional
    public GroupToolSettings updateToolSettings(Long groupId, GroupToolSettings settings,
                                                AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        GroupConfig config = groupConfigRepository.findByGroupGroupId(groupId)
                .orElseGet(() -> GroupConfig.builder().group(group).build());

        config.setModerationEnabled(settings.moderationEnabled());
        config.setDeleteSpamEnabled(settings.deleteSpamEnabled());
        config.setDeleteSensitiveEnabled(settings.deleteSensitiveEnabled());
        config.setRemindersEnabled(settings.remindersEnabled());
        config.setSummarizeEnabled(settings.summarizeEnabled());

        groupConfigRepository.save(config);
        log.info("[AdminGroup] Tool settings updated for group={} by={}", groupId, principal.getUsername());
        return GroupToolSettings.fromConfig(config);
    }

    private void assertAccess(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return;
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(group.getOwnerId())) return;
        if (principal.getTelegramId() != null
                && groupTelegramAdminRepo.existsByIdGroupIdAndIdTelegramUserId(
                group.getGroupId(), principal.getTelegramId())) return;
        throw new AccessDeniedException("You do not have access to group: " + group.getGroupId());
    }

    private SubscriptionPlan resolveEffectivePlan(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return SubscriptionPlan.ENTERPRISE;
        if (principal.getOwnerId() != null && principal.getOwnerId().equals(group.getOwnerId())) {
            return principal.getPlan();
        }
        return subscriptionService.getActivePlan(group.getOwnerId());
    }

    private GroupSummaryDto toSummary(Group group) {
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
}
