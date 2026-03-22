package uz.shantajchi.admin.dto;

import java.time.OffsetDateTime;

public record GroupSummaryDto(
        Long groupId,
        String title,
        boolean active,
        long memberCount,
        String currentMood,
        long energy,
        long activeDirectives,
        OffsetDateTime lastActiveAt,
        String onboardingStatus,
        String onboardingNotes,
        OffsetDateTime lastVerifiedAt
) {
}