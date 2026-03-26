package uz.shantajchi.admin.subscription;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin/subscriptions")
@RequiredArgsConstructor
public class AdminSubscriptionController {

    private final SubscriptionService subscriptionService;

    @GetMapping("/my")
    public ResponseEntity<SubscriptionDto> getMy(
            @AuthenticationPrincipal AdminUserDetails principal) {
        SubscriptionPlan plan = principal.getPlan();
        Subscription sub = subscriptionService.getActiveSubscription(principal.getOwnerId());
        return ResponseEntity.ok(toDto(sub, plan));
    }

    @GetMapping("/my/history")
    public ResponseEntity<List<SubscriptionDto>> getMyHistory(
            @AuthenticationPrincipal AdminUserDetails principal) {
        return ResponseEntity.ok(
                subscriptionService.getHistory(principal.getOwnerId()).stream()
                        .map(s -> toDto(s, s.getPlan()))
                        .collect(Collectors.toList())
        );
    }

    @GetMapping
    public ResponseEntity<List<SubscriptionDto>> listAll(
            @AuthenticationPrincipal AdminUserDetails principal) {
        requireSuperAdmin(principal);
        return ResponseEntity.ok(
                subscriptionService.listAllActive().stream()
                        .map(s -> toDto(s, s.getPlan()))
                        .collect(Collectors.toList())
        );
    }

    @GetMapping("/{ownerId}")
    public ResponseEntity<SubscriptionDto> getForOwner(
            @PathVariable Long ownerId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        requireSuperAdmin(principal);
        SubscriptionPlan plan = subscriptionService.getActivePlan(ownerId);
        Subscription sub = subscriptionService.getActiveSubscription(ownerId);
        return ResponseEntity.ok(toDto(sub, plan));
    }

    @PostMapping("/{ownerId}/assign")
    public ResponseEntity<SubscriptionDto> assign(
            @PathVariable Long ownerId,
            @Valid @RequestBody AssignPlanRequest req,
            @AuthenticationPrincipal AdminUserDetails principal) {
        requireSuperAdmin(principal);
        Subscription sub = subscriptionService.assignPlan(
                ownerId, req.plan(), req.expiresAt(), req.notes());
        return ResponseEntity.ok(toDto(sub, sub.getPlan()));
    }

    @PostMapping("/{ownerId}/cancel")
    public ResponseEntity<Void> cancel(
            @PathVariable Long ownerId,
            @AuthenticationPrincipal AdminUserDetails principal) {
        requireSuperAdmin(principal);
        subscriptionService.cancelSubscription(ownerId);
        return ResponseEntity.noContent().build();
    }

    private void requireSuperAdmin(AdminUserDetails principal) {
        if (!principal.isSuperAdmin()) {
            throw new AccessDeniedException("Super admin only.");
        }
    }

    private SubscriptionDto toDto(Subscription sub, SubscriptionPlan plan) {
        PlanLimitsDto limits = new PlanLimitsDto(
                plan.maxGroups(),
                plan.maxBots(),
                plan.responseRateCap(),
                plan.canUseDirectives(),
                plan.canUsePersonaTypes(),
                plan.canUseCustomPersona(),
                plan.canUseBotAnalytics()
        );

        if (sub == null) {
            return new SubscriptionDto(null, plan.name(), "active",
                    null, null, null, limits);
        }

        return new SubscriptionDto(
                sub.getId(),
                sub.getPlan().name(),
                sub.getStatus(),
                sub.getStartedAt(),
                sub.getExpiresAt(),
                sub.getNotes(),
                limits
        );
    }
}