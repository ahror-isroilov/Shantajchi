package uz.shantajchi.admin.dto;

import jakarta.validation.constraints.*;
import uz.shantajchi.admin.AdminRole;
import uz.shantajchi.admin.bots.PersonaTemplate;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaType;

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

    public record GroupSummaryDto(
            Long groupId,
            String title,
            boolean active,
            int memberCount,
            String currentMood,
            int energy,
            int activeDirectives,
            OffsetDateTime lastActiveAt,
            String onboardingStatus,
            String onboardingNotes,
            OffsetDateTime lastVerifiedAt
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
            AdminRole role,
            Long ownerId,
            boolean active,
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

    public record UpdateAdminUserRequest(AdminRole role, Long ownerId, Boolean active) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(min = 8) String newPassword) {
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
            OffsetDateTime registeredAt
    ) {
    }

    public record RegisteredBotDetailDto(
            Long id,
            String botUsername,
            String botName,
            PersonaTemplate personaTemplate,
            uz.shantajchi.admin.bots.CommunicationStyle communicationStyle,
            String businessName,
            String businessDescription,
            String escalationContact,
            String customInstructions,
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

    public record RegisterBotRequest(
            @NotBlank String plainToken,
            @NotNull PersonaTemplate personaTemplate
    ) {
    }

    public record UpdateBotRequest(
            @NotNull PersonaTemplate personaTemplate
    ) {
    }

    public record UpdatePersonaConfigRequest(
            uz.shantajchi.admin.bots.CommunicationStyle communicationStyle,
            String businessName,
            String businessDescription,
            String escalationContact,
            String customInstructions
    ) {
    }

    public record KnowledgeItemDto(
            Long id,
            String category,
            String itemKey,
            String itemValue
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
            @NotNull uz.shantajchi.admin.bots.BotKnowledgeItem.KnowledgeCategory category,
            @NotBlank String itemKey,
            @NotBlank String itemValue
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

    public record AssignPlanRequest(
            @jakarta.validation.constraints.NotNull
            uz.shantajchi.admin.subscription.SubscriptionPlan plan,
            OffsetDateTime expiresAt,
            String notes
    ) {
    }
}