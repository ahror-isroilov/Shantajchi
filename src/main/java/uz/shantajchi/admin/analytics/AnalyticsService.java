package uz.shantajchi.admin.analytics;


import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;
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

    @Transactional(readOnly = true)
    public AdminDtos.AnalyticsSummaryDto getSummary(AdminUserDetails principal) {

        List<Long> visibleGroupIds = resolveVisibleGroupIds(principal);

        int totalGroups = visibleGroupIds.size();

        int activeGroups = (int) groupRepository.findAllByActiveTrue()
                .stream()
                .filter(g -> visibleGroupIds.contains(g.getGroupId()))
                .count();

        // Count members across all visible groups
        int totalMembers = visibleGroupIds.stream()
                .mapToInt(gid -> memberProfileRepository.findByIdGroupId(gid).size())
                .sum();

        // Count active (non-expired) directives across visible groups
        OffsetDateTime now = OffsetDateTime.now();
        int activeDirectives = visibleGroupIds.stream()
                .mapToInt(gid -> ownerDirectiveRepository
                        .findActiveByGroupId(gid, now).size())
                .sum();

        // Mood distribution: "neutral" → 3, "amused" → 1, …
        Map<String, Long> moodDistribution = visibleGroupIds.stream()
                .flatMap(gid -> botMoodRepository.findByGroupId(gid).stream())
                .collect(Collectors.groupingBy(
                        m -> m.getMood(),
                        Collectors.counting()
                ));

        return new AdminDtos.AnalyticsSummaryDto(
                totalGroups,
                activeGroups,
                totalMembers,
                activeDirectives,
                moodDistribution
        );
    }

    private List<Long> resolveVisibleGroupIds(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) {
            return groupRepository.findAll()
                    .stream()
                    .map(g -> g.getGroupId())
                    .collect(Collectors.toList());
        }
        return groupRepository.findAll()
                .stream()
                .filter(g -> principal.getOwnerId().equals(g.getOwnerId()))
                .map(g -> g.getGroupId())
                .collect(Collectors.toList());
    }
}

