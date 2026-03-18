package uz.shantajchi.admin.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;
import uz.shantajchi.admin.bots.BotGroupAssignmentRepository;
import uz.shantajchi.admin.bots.RegisteredBot;
import uz.shantajchi.admin.bots.RegisteredBotRepository;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.bot.repository.MemberProfileRepository;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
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
    private final BotGroupAssignmentRepository botGroupAssignmentRepository;

    @Transactional(readOnly = true)
    public AdminDtos.AnalyticsSummaryDto getSummary(AdminUserDetails principal) {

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

        int registeredBots;
        int totalBotGroups;

        if (principal.isSuperAdmin()) {
            registeredBots = registeredBotRepository.findAllByActiveTrue().size();
            totalBotGroups = (int) botGroupAssignmentRepository.count();
        } else {
            List<RegisteredBot> ownerBots =
                    registeredBotRepository.findByOwnerIdAndActiveTrue(principal.getOwnerId());
            registeredBots = ownerBots.size();
            totalBotGroups = ownerBots.stream()
                    .mapToInt(b -> botGroupAssignmentRepository
                            .findByRegisteredBotIdAndActiveTrue(b.getId()).size())
                    .sum();
        }

        return new AdminDtos.AnalyticsSummaryDto(
                totalGroups,
                activeGroups,
                totalMembers,
                activeDirectives,
                registeredBots,
                totalBotGroups,
                moodDistribution
        );
    }

    private List<Long> resolveVisibleGroupIds(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return groupRepository.findAll().stream()
                    .map(g -> g.getGroupId())
                    .collect(Collectors.toList());
        }
        return groupRepository.findAll().stream()
                .filter(g -> principal.getOwnerId().equals(g.getOwnerId()))
                .map(g -> g.getGroupId())
                .collect(Collectors.toList());
    }
}