package uz.shantajchi.admin.bots;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos.*;
import uz.shantajchi.admin.subscription.PlanEnforcer;

import java.util.List;

@RestController
@RequestMapping("/api/admin/bots/{botId}/insights")
@RequiredArgsConstructor
public class BotInsightsController {

    private final BotInsightsService insightsService;
    private final PlanEnforcer       planEnforcer;

    @GetMapping("/summary")
    public ResponseEntity<InsightsSummaryDto> getSummary(
            @PathVariable Long botId,
            @RequestParam(defaultValue = "7") int days,
            @AuthenticationPrincipal AdminUserDetails principal) {
        planEnforcer.requireBotAnalytics(principal);
        return ResponseEntity.ok(insightsService.getSummary(botId, days, principal));
    }

    @GetMapping("/unanswered")
    public ResponseEntity<PageDto<UnansweredItemDto>> getUnanswered(
            @PathVariable Long botId,
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal AdminUserDetails principal) {
        planEnforcer.requireBotAnalytics(principal);
        return ResponseEntity.ok(insightsService.getUnanswered(botId, days, page, size, principal));
    }

    @GetMapping("/top-questions")
    public ResponseEntity<List<TopQuestionDto>> getTopQuestions(
            @PathVariable Long botId,
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "10") int limit,
            @AuthenticationPrincipal AdminUserDetails principal) {
        planEnforcer.requireBotAnalytics(principal);
        return ResponseEntity.ok(insightsService.getTopQuestions(botId, days, limit, principal));
    }

    @GetMapping("/handoff")
    public ResponseEntity<PageDto<HandoffItemDto>> getHandoffQueue(
            @PathVariable Long botId,
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal AdminUserDetails principal) {
        planEnforcer.requireBotAnalytics(principal);
        return ResponseEntity.ok(insightsService.getHandoffQueue(botId, days, page, size, principal));
    }

    @GetMapping("/sentiment")
    public ResponseEntity<List<SentimentDayDto>> getSentiment(
            @PathVariable Long botId,
            @RequestParam(defaultValue = "30") int days,
            @AuthenticationPrincipal AdminUserDetails principal) {
        planEnforcer.requireBotAnalytics(principal);
        return ResponseEntity.ok(insightsService.getSentimentTrend(botId, days, principal));
    }
}