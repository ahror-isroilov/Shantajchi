package uz.zyrak.admin.analytics;


import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.dto.AdminDtos;

import java.util.List;

@RestController
@RequestMapping("/api/admin/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final PlatformAnalyticsService platformAnalyticsService;
    private final TokenUsageAnalyticsService tokenUsageAnalyticsService;

    @GetMapping("/summary")
    public ResponseEntity<AdminDtos.AnalyticsSummaryDto> summary(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(analyticsService.getSummary(principal));
    }

    @GetMapping("/platform")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<AdminDtos.PlatformSummaryDto> platform() {
        return ResponseEntity.ok(platformAnalyticsService.getSummary());
    }

    /**
     * GET /api/admin/analytics/gemini-keys
     * Live snapshot — RPM, in-flight, circuit state + today's token totals from DB.
     * Suitable for polling every 5-10s.
     */
    @GetMapping("/gemini-keys")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<List<AdminDtos.KeyStatDto>> geminiKeys() {
        return ResponseEntity.ok(tokenUsageAnalyticsService.getKeyStats());
    }

    /**
     * GET /api/admin/analytics/gemini-keys/detail
     * Full per-key, per-model breakdown with USD cost estimates.
     */
    @GetMapping("/gemini-keys/detail")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<List<AdminDtos.ApiKeyDetailDto>> geminiKeyDetail() {
        return ResponseEntity.ok(tokenUsageAnalyticsService.getKeyDetails());
    }

    /**
     * GET /api/admin/analytics/credit-usage?days=30
     * Daily credit spend history. Defaults to last 30 days.
     */
    @GetMapping("/credit-usage")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<AdminDtos.CreditUsageDto> creditUsage(
            @RequestParam(defaultValue = "30") int days) {
        int clampedDays = Math.clamp(days, 1, 90);
        return ResponseEntity.ok(tokenUsageAnalyticsService.getCreditUsage(clampedDays));
    }
}