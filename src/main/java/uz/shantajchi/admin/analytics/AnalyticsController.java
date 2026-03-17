package uz.shantajchi.admin.analytics;


import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;

@RestController
@RequestMapping("/api/admin/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;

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
}