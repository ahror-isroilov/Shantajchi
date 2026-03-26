package uz.shantajchi.admin.subscription;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    private final SubscriptionRepository subscriptionRepo;

    @Transactional(readOnly = true)
    public SubscriptionPlan getActivePlan(Long ownerId) {
        if (ownerId == null) return SubscriptionPlan.ENTERPRISE; // SUPER_ADMIN
        return subscriptionRepo.findActiveByOwnerId(ownerId)
                .filter(Subscription::isActive)
                .map(Subscription::getPlan)
                .orElse(SubscriptionPlan.FREE);
    }

    @Transactional(readOnly = true)
    public Subscription getActiveSubscription(Long ownerId) {
        if (ownerId == null) return null;
        return subscriptionRepo.findActiveByOwnerId(ownerId).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<Subscription> getHistory(Long ownerId) {
        return subscriptionRepo.findByOwnerIdOrderByCreatedAtDesc(ownerId);
    }

    @Transactional(readOnly = true)
    public List<Subscription> listAllActive() {
        return subscriptionRepo.findByStatusOrderByCreatedAtDesc("active");
    }

    @Transactional
    public Subscription assignPlan(Long ownerId, SubscriptionPlan plan,
                                   OffsetDateTime expiresAt, String notes) {
        subscriptionRepo.deactivateAllActiveForOwner(ownerId, "cancelled");

        Subscription sub = Subscription.builder()
                .ownerId(ownerId)
                .plan(plan)
                .status("active")
                .expiresAt(expiresAt)
                .notes(notes)
                .build();

        subscriptionRepo.save(sub);
        log.info("[Subscription] Assigned plan={} to ownerId={} expires={}", plan, ownerId, expiresAt);
        return sub;
    }

    @Transactional
    public void cancelSubscription(Long ownerId) {
        subscriptionRepo.deactivateAllActiveForOwner(ownerId, "cancelled");

        subscriptionRepo.save(Subscription.builder()
                .ownerId(ownerId)
                .plan(SubscriptionPlan.FREE)
                .status("active")
                .notes("Reverted to FREE after cancellation")
                .build());

        log.info("[Subscription] Cancelled subscription for ownerId={}, reverted to FREE", ownerId);
    }

    @Scheduled(cron = "0 0 0 * * *")
    @Transactional
    public void processExpired() {
        int expired = subscriptionRepo.expireAllOverdue(OffsetDateTime.now());
        if (expired == 0) return;

        log.info("[Subscription] Expired {} subscriptions — seeding FREE fallback", expired);

        // For each newly-expired owner that has no remaining active sub, create FREE
        subscriptionRepo.findByStatusOrderByCreatedAtDesc("expired").stream()
                .filter(s -> subscriptionRepo.findActiveByOwnerId(s.getOwnerId()).isEmpty())
                .map(Subscription::getOwnerId)
                .distinct()
                .forEach(ownerId -> {
                    subscriptionRepo.save(Subscription.builder()
                            .ownerId(ownerId)
                            .plan(SubscriptionPlan.FREE)
                            .status("active")
                            .notes("Auto-downgraded after plan expiry")
                            .build());
                    log.info("[Subscription] Auto-downgraded ownerId={} to FREE", ownerId);
                });
    }
}