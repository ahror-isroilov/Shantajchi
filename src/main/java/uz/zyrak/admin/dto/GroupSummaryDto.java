package uz.zyrak.admin.dto;

import java.time.OffsetDateTime;

public record GroupSummaryDto(
        Long groupId,
        String title,
        boolean active,
        long memberCount,
        long activeDirectives,
        OffsetDateTime lastActiveAt,
        String onboardingStatus,
        String onboardingNotes,
        OffsetDateTime lastVerifiedAt,
        AdminDtos.TokenUsageDto tokenUsage
) {
    // 9-arg JPQL-compatible constructor — tokenUsage defaults to null, populated in service
    public GroupSummaryDto(Long groupId, String title, boolean active,
                           long memberCount,
                           long activeDirectives, OffsetDateTime lastActiveAt,
                           String onboardingStatus, String onboardingNotes,
                           OffsetDateTime lastVerifiedAt) {
        this(groupId, title, active, memberCount,
                activeDirectives, lastActiveAt, onboardingStatus, onboardingNotes,
                lastVerifiedAt, null);
    }

    public GroupSummaryDto withTokenUsage(AdminDtos.TokenUsageDto usage) {
        return new GroupSummaryDto(groupId, title, active, memberCount,
                activeDirectives, lastActiveAt, onboardingStatus, onboardingNotes,
                lastVerifiedAt, usage);
    }
}
