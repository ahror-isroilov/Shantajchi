package uz.zyrak.payment.payme;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.subscription.SubscriptionPlan;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/subscriptions")
@RequiredArgsConstructor
public class SubscriptionPaymentController {

    private final PaymeProperties props;

    @GetMapping("/checkout-link")
    public ResponseEntity<?> getCheckoutLink(
            @RequestParam String plan,
            @AuthenticationPrincipal AdminUserDetails principal) {

        if (!props.isEnabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "Online payments are not available"));
        }
        if (principal.getTelegramId() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Telegram account not linked"));
        }

        SubscriptionPlan subscriptionPlan;
        try {
            subscriptionPlan = SubscriptionPlan.valueOf(plan.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid plan: " + plan));
        }
        if (subscriptionPlan == SubscriptionPlan.FREE || subscriptionPlan == SubscriptionPlan.ENTERPRISE) {
            return ResponseEntity.badRequest().body(Map.of("error", "Plan not available for purchase: " + plan));
        }

        Long tiyin = props.getPrices().get(subscriptionPlan.name());
        if (tiyin == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Price not configured for plan: " + plan));
        }

        String url = props.buildCheckoutUrl(principal.getTelegramId(), subscriptionPlan.name(), tiyin);
        return ResponseEntity.ok(Map.of("url", url));
    }
}
