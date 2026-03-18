package uz.shantajchi.admin.auth.dto;

import java.time.OffsetDateTime;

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