package uz.zyrak.admin.dto;

import jakarta.validation.constraints.*;
import uz.zyrak.admin.AdminRole;
import uz.zyrak.admin.bots.PersonaTemplate;
import uz.zyrak.media.MediaGroup;
import uz.zyrak.media.MediaType;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class AdminDtos {

    private AdminDtos() {
    }
    public record AnalyticsSummaryDto(
            int totalGroups,
            int activeGroups,
            int totalMembers,
            int activeDirectives,
            int registeredBots,
            int assignedBots,
            Map<String, Long> moodDistribution,
            String plan,
            PlanLimitsDto planLimits
    ) {
    }

    public record TokenUsageDto(
            long tokensUsed24h,
            long tokenBudget24h,
            double usagePct,
            boolean inCooldown,
            long cooldownRemainingMs
    ) {
        public static TokenUsageDto empty(long budget) {
            return new TokenUsageDto(0, budget, 0.0, false, 0);
        }
    }

    public record KeyStatDto(
            String keyHash,
            long rpm,
            int rpmLimit,
            int inFlight,
            boolean backingOff,
            long backOffRemainingMs,
            long promptTokens24h,
            long outputTokens24h,
            String circuitState,
            List<ModelUsageDto> modelBreakdown,
            double totalCostUsd24h
    ) {
    }

    public record ModelUsageDto(
            String modelId,
            long promptTokens,
            long outputTokens,
            long searchTokens,
            int callCount,
            double estimatedCostUsd
    ) {
    }

    public record ApiKeyDetailDto(
            String keyHash,
            long rpm,
            int rpmLimit,
            int inFlight,
            boolean backingOff,
            long backOffRemainingMs,
            String circuitState,
            List<ModelUsageDto> modelBreakdown,
            double totalCostUsd24h,
            double projectedCostUsdMonth
    ) {
    }

    public record CreditDayDto(
            String date,
            long promptTokens,
            long outputTokens,
            long searchTokens,
            int callCount,
            double costUsd
    ) {
    }

    public record CreditUsageDto(
            List<CreditDayDto> days,
            double totalCostUsd,
            double avgDailyCostUsd,
            double projectedMonthlyUsd
    ) {
    }

    public record GroupDetailDto(
            Long groupId,
            String title,
            Long ownerId,
            String language,
            boolean active,
            OffsetDateTime addedAt,
            OffsetDateTime lastActiveAt,
            String onboardingStatus,
            String onboardingNotes,
            OffsetDateTime lastVerifiedAt,
            GroupConfigDto config,
            BotMoodDto mood
    ) {
    }

    public record GroupConfigDto(
            String botName,
            String baseMood,
            @Min(0) @Max(100) int responseRate,
            String customPrompt
    ) {
    }

    public record UpdateGroupConfigRequest(
            String baseMood,
            @Min(0) @Max(100) Integer responseRate,
            String customPrompt
    ) {
    }

    public record UpdateGroupStatusRequest(@NotNull Boolean active) {
    }

    public record GroupVerifyResponse(
            Long groupId,
            String groupTitle,
            String status,
            String notes,
            List<String> fixSteps,
            OffsetDateTime checkedAt
    ) {
    }

    public record BotMoodDto(
            String mood,
            int energy,
            String reason,
            OffsetDateTime updatedAt
    ) {
    }

    public record DirectiveSummaryDto(
            Long id,
            String directive,
            String rawText,
            boolean active,
            OffsetDateTime issuedAt,
            OffsetDateTime expiresAt,
            OffsetDateTime revokedAt
    ) {
    }

    public record MemberProfileDto(
            Long userId,
            String name,
            String traits,
            String botAttitude,
            String speechStyle,
            String catchphrases,
            String jokePatterns,
            OffsetDateTime lastUpdated
    ) {
    }

    public record MediaItemDto(
            Long id,
            MediaType type,
            MediaGroup group,
            String fileId,
            String description,
            boolean active
    ) {
    }

    public record CreateMediaRequest(
            @NotNull MediaType type,
            @NotNull MediaGroup group,
            @NotBlank String fileId,
            String description
    ) {
    }

    public record UpdateMediaRequest(MediaGroup group, String description) {
    }

    public record AdminUserDto(
            Long id,
            String username,
            String displayName,
            AdminRole role,
            Long ownerId,
            boolean active,
            Long telegramId,
            String telegramName,
            boolean hasPassword,
            OffsetDateTime scheduledDeleteAt,
            OffsetDateTime createdAt
    ) {
    }

    public record CreateAdminUserRequest(
            @NotBlank @Size(min = 3, max = 100) String username,
            @NotBlank @Size(min = 8) String password,
            @NotNull AdminRole role,
            Long ownerId
    ) {
    }

    public record UpdateAdminUserRequest(
            AdminRole role,
            Long ownerId,
            Boolean active,
            String displayName,
            String username
    ) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(min = 8) String password) {
    }

    public record RegisteredBotDto(
            Long id,
            String botUsername,
            String botName,
            PersonaTemplate personaTemplate,
            boolean active,
            Long groupId,
            String groupTitle,
            String onboardingStatus,
            OffsetDateTime registeredAt,
            TokenUsageDto tokenUsage
    ) {
        public RegisteredBotDto(Long id, String botUsername, String botName,
                                PersonaTemplate personaTemplate, boolean active,
                                Long groupId, String groupTitle, String onboardingStatus,
                                OffsetDateTime registeredAt) {
            this(id, botUsername, botName, personaTemplate, active,
                    groupId, groupTitle, onboardingStatus, registeredAt, null);
        }

        public RegisteredBotDto withTokenUsage(TokenUsageDto usage) {
            return new RegisteredBotDto(id, botUsername, botName, personaTemplate, active,
                    groupId, groupTitle, onboardingStatus, registeredAt, usage);
        }
    }

    public record RegisteredBotDetailDto(
            Long id,
            String botUsername,
            String botName,
            PersonaTemplate personaTemplate,
            uz.zyrak.admin.bots.CommunicationStyle communicationStyle,
            String businessName,
            String businessDescription,
            String escalationContact,
            String customInstructions,
            String personaDescription,
            String personaIcon,
            String personaColor,
            boolean chitChatMode,
            int responseRate,
            boolean active,
            Long groupId,
            String groupTitle,
            boolean groupActive,
            String onboardingStatus,
            String onboardingNotes,
            List<String> fixSteps,
            OffsetDateTime lastVerifiedAt,
            OffsetDateTime registeredAt
    ) {
    }

    public record OptimizePersonaDescriptionRequest(
            @jakarta.validation.constraints.NotBlank String description
    ) {
    }

    public record OptimizePersonaDescriptionResponse(
            String optimizedDescription
    ) {
    }

    public record GeneratePersonaRequest(
            @jakarta.validation.constraints.NotBlank String description
    ) {
    }

    public record RegisterBotRequest(
            Long ownerId,
            @NotBlank String plainToken,
            @NotNull PersonaTemplate personaTemplate
    ) {
    }

    public record UpdateBotRequest(
            @NotNull PersonaTemplate personaTemplate
    ) {
    }

    public record UpdatePersonaConfigRequest(
            uz.zyrak.admin.bots.CommunicationStyle communicationStyle,
            String businessName,
            String businessDescription,
            String escalationContact,
            String customInstructions,
            Boolean chitChatMode,
            Integer responseRate
    ) {
    }

    public record KnowledgeItemDto(
            Long id,
            String category,
            String itemKey,
            String itemValue,
            OffsetDateTime expiresAt,
            String source
    ) {
    }

    public record KnowledgeCategoryCountDto(
            String category,
            long count
    ) {
    }

    public record KnowledgeSummaryDto(
            List<KnowledgeCategoryCountDto> categories,
            long totalItems
    ) {
    }

    public record StyleOptionDto(
            String value,
            String displayName
    ) {
    }

    public record UpsertKnowledgeItemRequest(
            @NotNull uz.zyrak.admin.bots.BotKnowledgeItem.KnowledgeCategory category,
            @NotBlank String itemKey,
            @NotBlank String itemValue,
            OffsetDateTime expiresAt
    ) {
    }

    public record SetupInstructionsResponse(
            String botUsername,
            String botName,
            List<String> steps
    ) {
    }

    public record VerifyBotResponse(
            Long botId,
            Long groupId,
            String groupTitle,
            String status,
            String notes,
            List<String> fixSteps,
            OffsetDateTime checkedAt
    ) {
    }

    public record PageDto<T>(
            List<T> content,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    // ── Business Insights DTOs ─────────────────────────────────────────────────

    public record InsightsSummaryDto(
            long totalInteractions,
            long unansweredCount,
            long pendingHandoffCount,
            double positiveRatePct,   // 0–100
            OffsetDateTime since
    ) {
    }

    public record UnansweredItemDto(
            Long id,
            String messageText,
            String userName,
            String sentiment,
            String messageLink,
            OffsetDateTime occurredAt
    ) {
    }

    public record TopQuestionDto(
            String messageText,
            long count
    ) {
    }

    public record HandoffItemDto(
            Long id,
            String messageText,
            String userName,
            Long userId,
            String sentiment,
            String messageLink,
            OffsetDateTime occurredAt
    ) {
    }

    public record SentimentDayDto(
            String date,          // ISO date e.g. "2025-03-22"
            long positive,
            long neutral,
            long negative,
            long frustrated
    ) {
    }

    // ── Locale & Subscription DTOs ────────────────────────────────────────────

    public record UpdateLocaleRequest(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Pattern(regexp = "uz|ru",
                    message = "locale must be 'uz' or 'ru'")
            String locale
    ) {
    }

    public record SubscriptionDto(
            Long id,
            String plan,
            String status,
            OffsetDateTime startedAt,
            OffsetDateTime expiresAt,
            String notes,
            PlanLimitsDto limits
    ) {
    }

    public record PlanLimitsDto(
            int maxGroups,
            int maxBots,
            int responseRateCap,
            boolean canUseDirectives,
            boolean canUsePersonaTypes,
            boolean canUseCustomPersona,
            boolean canUseBotAnalytics
    ) {
    }

    public record ImportJobStatusDto(
            String jobId,
            String status,
            Integer imported,
            Integer skipped,
            Integer failed,
            Integer total,
            List<ImportRowErrorDto> errors,
            String errorMessage,
            java.time.OffsetDateTime startedAt,
            java.time.OffsetDateTime completedAt
    ) {
    }

    public record ImportRowErrorDto(
            int row,
            String key,
            String reason
    ) {
    }

    public record StartImportResponse(String jobId) {
    }

    public record AccountProfileDto(
            Long id,
            String username,
            String displayName,
            AdminRole role,
            Long ownerId,
            String plan,
            String locale,
            String authType,
            Long telegramId,
            String telegramName,
            boolean hasPassword,
            OffsetDateTime scheduledDeleteAt,
            OffsetDateTime createdAt,
            String token
    ) {
    }

    public record UpdateProfileRequest(
            @Size(max = 200) String displayName,
            @Size(min = 3, max = 100) String username
    ) {
    }

    public record ChangeOwnPasswordRequest(
            String currentPassword,
            @NotBlank @Size(min = 8) String newPassword
    ) {
    }

    public record ScheduleDeletionResponse(
            OffsetDateTime scheduledDeleteAt
    ) {
    }

    public record CancelDeletionRequest(String username) {
    }

    public record AssignPlanRequest(
            @jakarta.validation.constraints.NotNull
            uz.zyrak.admin.subscription.SubscriptionPlan plan,
            OffsetDateTime expiresAt,
            String notes
    ) {
    }

    public record GroupTelegramAdminDto(
            Long telegramUserId,
            String role,
            OffsetDateTime syncedAt
    ) {
    }

    public record TopOwnerDto(
            Long ownerId,
            String displayName,
            int groupCount,
            int memberCount,
            OffsetDateTime lastActivity
    ) {
    }

    public record PlatformSummaryDto(
            // User growth
            long totalOwners,
            long newOwnersLast7d,
            long newOwnersLast30d,
            long telegramLoginCount,
            long classicLoginCount,

            // Platform reach
            long totalGroups,
            long activeGroups,
            long groupsAddedLast7d,
            long groupsAddedLast30d,
            long groupsLastActiveLast24h,
            long groupsLastActiveLast7d,
            long blockedGroups,
            long totalMembers,

            // Subscriptions
            Map<String, Long> planDistribution,
            long expiringNext7d,

            // Bot health
            long totalRegisteredBots,
            long assignedBots,
            long healthyBots,
            long warningBots,
            long blockedBots,
            long botsAddedLast7d,

            // Interaction stats (last 7 days, platform-wide)
            long totalInteractions7d,
            double answeredRatePct7d,
            double handoffRatePct7d,
            Map<String, Long> intentDistribution7d,

            // Top 5 most recently active owners
            List<TopOwnerDto> topOwners,

            // Live Gemini key pool status
            List<KeyStatDto> geminiKeys
    ) {
    }
}