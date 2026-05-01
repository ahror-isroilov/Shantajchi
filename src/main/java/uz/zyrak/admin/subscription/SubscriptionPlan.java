package uz.zyrak.admin.subscription;

public enum SubscriptionPlan {
    FREE,
    PRO,
    BUSINESS,
    ENTERPRISE;

    public int maxGroups() {
        return switch (this) {
            case FREE                         -> 1;
            case PRO, BUSINESS, ENTERPRISE    -> 3;
        };
    }

    public int maxBots() {
        return switch (this) {
            case FREE, PRO  -> 0;
            case BUSINESS   -> 1;
            case ENTERPRISE -> 3;
        };
    }

    public int responseRateCap() {
        return this == FREE ? 30 : -1;
    }

    public boolean canUseDmReplies()     { return this == BUSINESS || this == ENTERPRISE; }
    public boolean canUseDirectives()    { return this != FREE; }
    public boolean canUsePersonaTypes()  { return this == BUSINESS || this == ENTERPRISE; }
    public boolean canUseCustomPersona() { return this == ENTERPRISE; }
    public boolean canUseBotAnalytics()  { return this == BUSINESS || this == ENTERPRISE; }
    public boolean canUseKnowledgeBase() { return this == BUSINESS || this == ENTERPRISE; }
    public boolean canUseCustomPrompt()  { return this != FREE; }

    public long dailyTokenBudget() {
        return switch (this) {
            case FREE       ->    100_000L;
            case PRO        ->   500_000L;
            case BUSINESS   ->   1_333_000L;
            case ENTERPRISE ->   6_666_000L;
        };
    }

    public boolean satisfies(SubscriptionPlan required) {
        return this.ordinal() >= required.ordinal();
    }

    public String displayName() {
        return switch (this) {
            case FREE       -> "Free";
            case PRO        -> "Pro";
            case BUSINESS   -> "Business";
            case ENTERPRISE -> "Enterprise";
        };
    }

    public SubscriptionPlan nextPlan() {
        return switch (this) {
            case FREE       -> PRO;
            case PRO        -> BUSINESS;
            case BUSINESS   -> ENTERPRISE;
            case ENTERPRISE -> ENTERPRISE;
        };
    }
}