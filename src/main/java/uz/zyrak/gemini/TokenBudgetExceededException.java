package uz.zyrak.gemini;

public class TokenBudgetExceededException extends RuntimeException {

    private final String scopeType;
    private final Long scopeId;

    public TokenBudgetExceededException(String scopeType, Long scopeId) {
        super("Token budget exceeded for " + scopeType + "=" + scopeId);
        this.scopeType = scopeType;
        this.scopeId = scopeId;
    }

    public String getScopeType() { return scopeType; }
    public Long getScopeId()     { return scopeId; }
}