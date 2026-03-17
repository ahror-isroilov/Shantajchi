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
    }   // utility class — no instances

    // ══════════════════════════════════════════════════════════════════════════
    // Analytics
    // ══════════════════════════════════════════════════════════════════════════

    public record AnalyticsSummaryDto(
            int totalGroups,
            int activeGroups,
            int totalMembers,
            int activeDirectives,
            Map<String, Long> moodDistribution   // "neutral" → 5, "amused" → 2, …
    ) {
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Groups
    // ══════════════════════════════════════════════════════════════════════════

    public record GroupSummaryDto(
            Long groupId,
            String title,
            boolean active,
            int memberCount,
            String currentMood,
            int energy,
            int activeDirectives,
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

    // ══════════════════════════════════════════════════════════════════════════
    // Group Config
    // ══════════════════════════════════════════════════════════════════════════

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

    // ══════════════════════════════════════════════════════════════════════════
    // Bot Mood
    // ══════════════════════════════════════════════════════════════════════════

    public record BotMoodDto(
            String mood,
            int energy,
            String reason,
            OffsetDateTime updatedAt
    ) {
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Owner Directives
    // ══════════════════════════════════════════════════════════════════════════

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

    // ══════════════════════════════════════════════════════════════════════════
    // Member Profiles
    // ══════════════════════════════════════════════════════════════════════════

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

    // ══════════════════════════════════════════════════════════════════════════
    // Media Items
    // ══════════════════════════════════════════════════════════════════════════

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

    // ══════════════════════════════════════════════════════════════════════════
    // Admin Users  (SUPER_ADMIN only)
    // ══════════════════════════════════════════════════════════════════════════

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

    // ══════════════════════════════════════════════════════════════════════════
    // Group status toggle
    // ══════════════════════════════════════════════════════════════════════════

    public record UpdateGroupStatusRequest(
            @NotNull Boolean active
    ) {
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Paginated wrapper
    // ══════════════════════════════════════════════════════════════════════════

    public record PageDto<T>(
            List<T> content,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }
}

