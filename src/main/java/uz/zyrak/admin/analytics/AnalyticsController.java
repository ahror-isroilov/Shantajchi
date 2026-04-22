package uz.zyrak.admin.analytics;


import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos;

@RestController
@RequestMapping("/api/admin/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final PlatformAnalyticsService platformAnalyticsService;

    /**
     * GET /api/admin/analytics/summary
     * SUPER_ADMIN: totals across all groups.
     * OWNER: totals scoped to their groups only.
     */
    @GetMapping("/summary")
    public ResponseEntity<AdminDtos.AnalyticsSummaryDto> summary(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(analyticsService.getSummary(principal));
    }

    /**
     * GET /api/admin/analytics/platform
     * SUPER_ADMIN only. Returns platform-wide operational metrics:
     * user growth, group reach, subscription breakdown, bot health,
     * interaction stats, and top owner leaderboard.
     */
    @GetMapping("/platform")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<AdminDtos.PlatformSummaryDto> platform() {
        return ResponseEntity.ok(platformAnalyticsService.getSummary());
    }
}