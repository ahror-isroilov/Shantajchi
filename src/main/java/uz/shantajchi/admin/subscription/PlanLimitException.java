package uz.shantajchi.admin.subscription;

import lombok.Getter;

@Getter
public class PlanLimitException extends RuntimeException {

    private final String limitType;
    private final SubscriptionPlan currentPlan;
    private final SubscriptionPlan requiredPlan;

    public PlanLimitException(String limitType,
                              SubscriptionPlan currentPlan,
                              SubscriptionPlan requiredPlan) {
        super("Plan limit reached: " + limitType
                + ". Current plan: " + currentPlan.displayName()
                + ". Required: " + requiredPlan.displayName() + " or higher.");
        this.limitType = limitType;
        this.currentPlan = currentPlan;
        this.requiredPlan = requiredPlan;
    }
}