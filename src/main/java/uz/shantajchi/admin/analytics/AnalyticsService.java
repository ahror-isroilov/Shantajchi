package uz.shantajchi.admin.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.bots.RegisteredBot;
import uz.shantajchi.admin.bots.RegisteredBotRepository;
import uz.shantajchi.admin.dto.AdminDtos.AnalyticsSummaryDto;
import uz.shantajchi.admin.dto.AdminDtos.PlanLimitsDto;
import uz.shantajchi.admin.subscription.SubscriptionPlan;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.bot.repository.MemberProfileRepository;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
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

        int totalGroups = visibleGroupIds.size();

        int activeGroups = (int) groupRepository.findAllByActiveTrue()
                .stream()
                .filter(g -> visibleGroupIds.contains(g.getGroupId()))
                .count();

        int totalMembers = visibleGroupIds.stream()
                .mapToInt(gid -> memberProfileRepository.findByIdGroupId(gid).size())
                .sum();

        OffsetDateTime now = OffsetDateTime.now();
        int activeDirectives = visibleGroupIds.stream()
                .mapToInt(gid -> ownerDirectiveRepository.findActiveByGroupId(gid, now).size())
                .sum();

        Map<String, Long> moodDistribution = visibleGroupIds.stream()
                .flatMap(gid -> botMoodRepository.findByGroupId(gid).stream())
                .collect(Collectors.groupingBy(BotMood::getMood, Collectors.counting()));

        List<RegisteredBot> bots = principal.isSuperAdmin()
                ? registeredBotRepository.findAllByActiveTrue()
                : registeredBotRepository.findByOwnerIdAndActiveTrue(principal.getOwnerId());

        int registeredBots = bots.size();
        int assignedBots = (int) bots.stream().filter(RegisteredBot::isAssigned).count();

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
                activeGroups,
                totalMembers,
                activeDirectives,
                registeredBots,
                assignedBots,
                moodDistribution,
                plan.name(),
                planLimits
        );
    }

    private List<Long> resolveVisibleGroupIds(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return groupRepository.findAll().stream()
                    .map(Group::getGroupId)
                    .collect(Collectors.toList());
        }
        return groupRepository.findAll().stream()
                .filter(g -> principal.getOwnerId().equals(g.getOwnerId()))
                .map(Group::getGroupId)
                .collect(Collectors.toList());
    }
}