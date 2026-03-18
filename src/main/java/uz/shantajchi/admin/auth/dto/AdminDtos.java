package uz.shantajchi.admin.auth.dto;


import jakarta.validation.constraints.*;
import uz.shantajchi.admin.AdminRole;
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
            int totalBotGroups,
            Map<String, Long> moodDistribution   // "neutral" → 5, "amused" → 2, …
    ) {
    }

    public record GroupSummaryDto(
            Long groupId,
            String title,
            boolean active,
            long memberCount,
            String currentMood,
            long energy,
            long activeDirectives,
            OffsetDateTime lastActiveAt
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
            GroupConfigDto config,
            BotMoodDto mood
    ) {
    }

    public record GroupConfigDto(
            String botName,
            String baseMood,
            @Min(0) @Max(100)
            int responseRate,
            String customPrompt
    ) {
    }

    public record UpdateGroupConfigRequest(
            String baseMood,
            @Min(0) @Max(100)
            Integer responseRate,
            String customPrompt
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

    public record UpdateMediaRequest(
            MediaGroup group,
            String description
    ) {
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
            @NotBlank @Size(min = 3, max = 100)
            String username,
            @NotBlank @Size(min = 8)
            String password,
            @NotNull
            AdminRole role,
            Long ownerId     // required when role == OWNER
    ) {
    }

    public record UpdateAdminUserRequest(
            AdminRole role,
            Long ownerId,
            Boolean active
    ) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(min = 8)
            String newPassword
    ) {
    }

    public record UpdateGroupStatusRequest(
            @NotNull Boolean active
    ) {
    }

    /**
     * Summary row — used in the "My Bots" list.
     */
    public record RegisteredBotDto(
            Long id,
            String botUsername,
            String botName,
            boolean active,
            Integer groupCount,
            Integer unhealthyGroupCount,
            OffsetDateTime registeredAt
    ) {
    }

    /**
     * Full detail for a single bot, including all group assignments.
     */
    public record RegisteredBotDetailDto(
            Long id,
            String botUsername,
            String botName,
            String personality,
            boolean active,
            List<BotGroupAssignmentDto> groups,
            OffsetDateTime registeredAt
    ) {
    }

    /**
     * Register a new white-label bot.
     * plainToken is used to call getMe + setWebhook, then encrypted at rest.
     * It is NEVER stored raw and NEVER returned in any response.
     */
    public record RegisterBotRequest(
            @NotBlank String plainToken,
            String personality
    ) {
    }

    /**
     * Update personality only. Token cannot be changed after registration.
     */
    public record UpdateBotRequest(String personality) {
    }


    public record BotGroupAssignmentDto(
            Long id,
            Long groupId,
            String groupTitle,
            String onboardingStatus,
            String onboardingNotes,
            OffsetDateTime lastCheckedAt,
            OffsetDateTime addedAt
    ) {
    }

    public record AddGroupRequest(@NotNull Long groupId) {
    }

    /**
     * Result of a verify call — includes step-by-step fix instructions
     * so the frontend can render them directly without hardcoding.
     */
    public record VerifyGroupResponse(
            Long assignmentId,
            Long groupId,
            String groupTitle,
            String status,
            String notes,
            List<String> fixStepsA,
            List<String> fixStepsB,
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
}

