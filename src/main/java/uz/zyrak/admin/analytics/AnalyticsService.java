package uz.zyrak.admin.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.bots.RegisteredBot;
import uz.zyrak.admin.bots.RegisteredBotRepository;
import uz.zyrak.admin.dto.AdminDtos.AnalyticsSummaryDto;
import uz.zyrak.admin.dto.AdminDtos.PlanLimitsDto;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.bot.BotMood;
import uz.zyrak.bot.repository.BotMoodRepository;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.bot.repository.OwnerDirectiveRepository;
import uz.zyrak.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private final GroupRepository groupRepository;
    private final MemberProfileRepository memberProfileRepository;
    private final OwnerDirectiveRepository ownerDirectiveRepository;
    private final BotMoodRepository botMoodRepository;
    private final RegisteredBotRepository registeredBotRepository;

    @Transactional(readOnly = true)
    public AnalyticsSummaryDto getSummary(AdminUserDetails principal) {

        List<Long> visibleGroupIds = resolveVisibleGroupIds(principal);

        if (visibleGroupIds.isEmpty()) {
            return emptysummary(principal);
        }

        int totalGroups  = visibleGroupIds.size();
        // Single COUNT query — no entity hydration
        long activeGroups = groupRepository.countByActiveTrue();
        if (!principal.isSuperAdmin()) {
            activeGroups = groupRepository.countByOwnerIdAndActiveTrue(principal.getOwnerId());
        }

        // Single aggregate COUNT query instead of N findByIdGroupId() calls
        long totalMembers = memberProfileRepository.countByGroupIdIn(visibleGroupIds);

        OffsetDateTime now = OffsetDateTime.now();
        // Single aggregate COUNT query instead of N findActiveByGroupId() calls
        long activeDirectives = ownerDirectiveRepository.countActiveByGroupIdIn(visibleGroupIds, now);

        // Single IN query for all moods at once instead of N findByGroupId() calls
        Map<String, Long> moodDistribution = botMoodRepository.findByGroupIdIn(visibleGroupIds)
                .stream()
                .collect(Collectors.groupingBy(BotMood::getMood, Collectors.counting()));

        List<RegisteredBot> bots = principal.isSuperAdmin()
                ? registeredBotRepository.findAllByActiveTrue()
                : registeredBotRepository.findByOwnerIdAndActiveTrue(principal.getOwnerId());

        int registeredBots = bots.size();
        int assignedBots   = (int) bots.stream().filter(RegisteredBot::isAssigned).count();

        SubscriptionPlan plan = principal.getPlan();

        PlanLimitsDto planLimits = new PlanLimitsDto(
                plan.maxGroups(),
                plan.maxBots(),
                plan.responseRateCap(),
                plan.canUseDirectives(),
                plan.canUsePersonaTypes(),
                plan.canUseCustomPersona(),
                plan.canUseBotAnalytics()
        );

        return new AnalyticsSummaryDto(
                totalGroups,
                (int) activeGroups,
                (int) totalMembers,
                (int) activeDirectives,
                registeredBots,
                assignedBots,
                moodDistribution,
                plan.name(),
                planLimits
        );
    }

    private List<Long> resolveVisibleGroupIds(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return groupRepository.findAllGroupIds();
        }
        return groupRepository.findGroupIdsByOwnerId(principal.getOwnerId());
    }

    private AnalyticsSummaryDto emptysummary(AdminUserDetails principal) {
        SubscriptionPlan plan = principal.getPlan();
        return new AnalyticsSummaryDto(
                0, 0, 0, 0, 0, 0,
                Collections.emptyMap(),
                plan.name(),
                new PlanLimitsDto(
                        plan.maxGroups(), plan.maxBots(), plan.responseRateCap(),
                        plan.canUseDirectives(), plan.canUsePersonaTypes(),
                        plan.canUseCustomPersona(), plan.canUseBotAnalytics()
                )
        );
    }
}