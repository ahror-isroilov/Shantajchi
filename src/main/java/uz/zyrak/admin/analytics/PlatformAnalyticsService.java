package uz.zyrak.admin.analytics;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.bots.BotInteractionRepository;
import uz.zyrak.admin.bots.RegisteredBotRepository;
import uz.zyrak.admin.dto.AdminDtos.KeyStatDto;
import uz.zyrak.admin.dto.AdminDtos.PlatformSummaryDto;
import uz.zyrak.admin.dto.AdminDtos.TopOwnerDto;
import uz.zyrak.admin.subscription.SubscriptionRepository;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.gemini.GeminiKeyPool;
import uz.zyrak.gemini.TokenUsageTracker;
import uz.zyrak.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformAnalyticsService {

    private final AdminUserRepository adminUserRepo;
    private final GroupRepository groupRepo;
    private final SubscriptionRepository subscriptionRepo;
    private final RegisteredBotRepository botRepo;
    private final BotInteractionRepository interactionRepo;
    private final MemberProfileRepository memberProfileRepo;
    private final GeminiKeyPool geminiKeyPool;
    private final TokenUsageTracker tokenUsageTracker;

    @Transactional(readOnly = true)
    @Cacheable("platform-summary")
    public PlatformSummaryDto getSummary() {
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime minus7d = now.minusDays(7);
        OffsetDateTime minus24h = now.minusHours(24);
        OffsetDateTime minus30d = now.minusDays(30);
        OffsetDateTime plus7d = now.plusDays(7);

        // User growth
        long totalOwners = adminUserRepo.countActiveOwners();
        long newOwnersLast7d = adminUserRepo.countActiveOwnersCreatedAfter(minus7d);
        long newOwnersLast30d = adminUserRepo.countActiveOwnersCreatedAfter(minus30d);
        long telegramLoginCount = adminUserRepo.countTelegramOwners();
        long classicLoginCount = adminUserRepo.countClassicOwners();

        // Platform reach
        long totalGroups = groupRepo.count();
        long activeGroups = groupRepo.countByActiveTrue();
        long groupsAddedLast7d = groupRepo.countGroupsAddedAfter(minus7d);
        long groupsAddedLast30d = groupRepo.countGroupsAddedAfter(minus30d);
        long groupsLastActiveLast24h = groupRepo.countGroupsLastActiveAfter(minus24h);
        long groupsLastActiveLast7d = groupRepo.countGroupsLastActiveAfter(minus7d);
        long blockedGroups = groupRepo.countBlockedGroups();
        long totalMembers = memberProfileRepo.count();

        // Subscriptions
        Map<String, Long> planDistribution = buildPlanDistribution();
        long expiringNext7d = subscriptionRepo.countExpiringPaidSubscriptions(now, plus7d);

        // Bot health
        long totalRegisteredBots = botRepo.countAllActive();
        long assignedBots = botRepo.countAssigned();
        long healthyBots = botRepo.countByOnboardingStatus("healthy");
        long warningBots = botRepo.countByOnboardingStatus("warning");
        long blockedBots = botRepo.countByOnboardingStatus("blocked");
        long botsAddedLast7d = botRepo.countRegisteredAfter(minus7d);

        // Interaction stats (7d, platform-wide)
        long totalInteractions7d = interactionRepo.countAllSince(minus7d);
        long answeredCount7d = interactionRepo.countAnsweredSince(minus7d);
        long handoffCount7d = interactionRepo.countHandoffSince(minus7d);
        double answeredRatePct7d = totalInteractions7d > 0
                ? Math.round((answeredCount7d * 100.0 / totalInteractions7d) * 10.0) / 10.0
                : 0.0;
        double handoffRatePct7d = totalInteractions7d > 0
                ? Math.round((handoffCount7d * 100.0 / totalInteractions7d) * 10.0) / 10.0
                : 0.0;
        Map<String, Long> intentDistribution7d = buildIntentDistribution(minus7d);

        // Top owners
        List<TopOwnerDto> topOwners = buildTopOwners();

        // Gemini key pool live status
        List<KeyStatDto> geminiKeys = geminiKeyPool.getKeyStatuses(tokenUsageTracker).stream()
                .map(s -> new KeyStatDto(
                        s.keyHash(), s.rpm(), s.rpmLimit(), s.inFlight(),
                        s.backingOff(), s.backOffRemainingMs(),
                        s.promptTokens24h(), s.outputTokens24h(), s.circuitState()))
                .toList();

        return new PlatformSummaryDto(
                totalOwners, newOwnersLast7d, newOwnersLast30d,
                telegramLoginCount, classicLoginCount,
                totalGroups, activeGroups, groupsAddedLast7d, groupsAddedLast30d,
                groupsLastActiveLast24h, groupsLastActiveLast7d, blockedGroups, totalMembers,
                planDistribution, expiringNext7d,
                totalRegisteredBots, assignedBots, healthyBots, warningBots, blockedBots, botsAddedLast7d,
                totalInteractions7d, answeredRatePct7d, handoffRatePct7d, intentDistribution7d,
                topOwners, geminiKeys
        );
    }

    private Map<String, Long> buildPlanDistribution() {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("FREE", 0L);
        result.put("PRO", 0L);
        result.put("BUSINESS", 0L);
        result.put("ENTERPRISE", 0L);
        subscriptionRepo.countActivePlanDistribution().forEach(row -> {
            String plan = (String) row[0];
            long cnt = ((Number) row[1]).longValue();
            result.put(plan, cnt);
        });
        return result;
    }

    private Map<String, Long> buildIntentDistribution(OffsetDateTime since) {
        Map<String, Long> result = new LinkedHashMap<>();
        interactionRepo.countByIntentSince(since).forEach(row -> {
            String intent = (String) row[0];
            long cnt = ((Number) row[1]).longValue();
            result.put(intent, cnt);
        });
        return result;
    }

    private List<TopOwnerDto> buildTopOwners() {
        return groupRepo.findTopOwners().stream().map(row -> {
            Long ownerId = ((Number) row[0]).longValue();
            int groupCount = ((Number) row[1]).intValue();
            int memberCount = ((Number) row[2]).intValue();
            OffsetDateTime lastActivity = row[3] != null
                    ? toOffsetDateTime(row[3])
                    : null;

            String displayName = adminUserRepo.findByTelegramId(ownerId)
                    .map(u -> {
                        if (u.getDisplayName() != null && !u.getDisplayName().isBlank())
                            return u.getDisplayName();
                        if (u.getTelegramName() != null && !u.getTelegramName().isBlank())
                            return u.getTelegramName();
                        return u.getUsername();
                    })
                    .orElse("owner_" + ownerId);

            return new TopOwnerDto(ownerId, displayName, groupCount, memberCount, lastActivity);
        }).toList();
    }

    private OffsetDateTime toOffsetDateTime(Object value) {
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        if (value instanceof OffsetDateTime odt) {
            return odt;
        }
        return null;
    }
}