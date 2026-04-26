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
import uz.zyrak.gemini.GeminiKeyPool;
import uz.zyrak.gemini.TokenUsageTracker;

import java.util.List;

@RestController
@RequestMapping("/api/admin/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final PlatformAnalyticsService platformAnalyticsService;
    private final GeminiKeyPool geminiKeyPool;
    private final TokenUsageTracker tokenUsageTracker;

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
     * SUPER_ADMIN only. Live snapshot of all API key statuses — no DB hit, pure Redis + memory.
     * Suitable for polling every 5-10 seconds on the dashboard.
     */
    @GetMapping("/gemini-keys")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ResponseEntity<List<AdminDtos.KeyStatDto>> geminiKeys() {
        List<AdminDtos.KeyStatDto> stats = geminiKeyPool.getKeyStatuses(tokenUsageTracker).stream()
                .map(s -> new AdminDtos.KeyStatDto(
                        s.keyHash(), s.rpm(), s.rpmLimit(), s.inFlight(),
                        s.backingOff(), s.backOffRemainingMs(),
                        s.promptTokens24h(), s.outputTokens24h(), s.circuitState()))
                .toList();
        return ResponseEntity.ok(stats);
    }}