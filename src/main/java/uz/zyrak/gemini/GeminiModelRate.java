package uz.zyrak.gemini;

/**
 * Official Gemini API pricing as of May 2026 (from Google AI Studio pricing page).
 *
 * gemini-3-flash-preview:        $0.50/M input, $3.00/M output
 * gemini-3.1-flash-lite-preview: $0.25/M input, $1.50/M output
 * Google Search grounding:       5,000 queries/month free, then $14 / 1,000 queries
 */
public enum GeminiModelRate {

    FLASH(
            "gemini-3-flash-preview",
            0.50,  // $ per million input tokens
            3.00   // $ per million output tokens
    ),
    FLASH_LITE(
            "gemini-3.1-flash-lite-preview",
            0.25,
            1.50
    ),
    UNKNOWN(
            "unknown",
            0.50,  // conservative default — treat unknowns as flash
            3.00
    );

    /** Monthly free quota for Google Search grounding (shared across all Gemini 3 models). */
    public static final int SEARCH_FREE_MONTHLY = 5_000;

    /** Cost per 1,000 search queries after free quota. */
    public static final double SEARCH_COST_PER_THOUSAND = 14.00;

    public final String modelId;
    public final double inputPerMillion;
    public final double outputPerMillion;

    GeminiModelRate(String modelId, double inputPerMillion, double outputPerMillion) {
        this.modelId = modelId;
        this.inputPerMillion = inputPerMillion;
        this.outputPerMillion = outputPerMillion;
    }

    /**
     * Looks up the rate for a given model ID string.
     * Falls back to UNKNOWN (flash-level pricing) for unrecognised models.
     */
    public static GeminiModelRate forModelId(String modelId) {
        if (modelId == null) return UNKNOWN;
        for (GeminiModelRate r : values()) {
            if (r.modelId.equalsIgnoreCase(modelId.trim())) return r;
        }
        // Partial match for model families
        String lower = modelId.toLowerCase();
        if (lower.contains("lite")) return FLASH_LITE;
        if (lower.contains("flash")) return FLASH;
        return UNKNOWN;
    }

    /**
     * Computes estimated USD cost for the given token counts.
     *
     * @param promptTokens  billable prompt tokens (excluding search-injected tokens)
     * @param outputTokens  output tokens
     * @return cost in USD
     */
    public double computeCost(long promptTokens, long outputTokens) {
        return (promptTokens * inputPerMillion + outputTokens * outputPerMillion) / 1_000_000.0;
    }

    /**
     * Estimates cost of Google Search queries beyond the free monthly quota.
     * Pass the running monthly query count to get the marginal cost of additional queries.
     *
     * @param queriesThisMonth total search queries so far this calendar month
     * @param newQueries       new queries being recorded now
     */
    public static double computeSearchCost(int queriesThisMonth, int newQueries) {
        int billableStart = Math.max(0, queriesThisMonth - SEARCH_FREE_MONTHLY);
        int billableNew   = Math.max(0, (queriesThisMonth + newQueries) - SEARCH_FREE_MONTHLY) - billableStart;
        if (billableNew <= 0) return 0.0;
        return (billableNew / 1000.0) * SEARCH_COST_PER_THOUSAND;
    }
}