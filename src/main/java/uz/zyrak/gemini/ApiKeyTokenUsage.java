package uz.zyrak.gemini;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "api_key_token_usage",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_key_model_date",
                columnNames = {"key_hash", "model_id", "usage_date"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApiKeyTokenUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "key_hash",   nullable = false, length = 20)
    private String keyHash;

    @Column(name = "model_id",   nullable = false, length = 80)
    private String modelId;

    @Column(name = "usage_date", nullable = false)
    private LocalDate usageDate;

    @Column(name = "prompt_tokens",  nullable = false)
    private long promptTokens;

    @Column(name = "output_tokens",  nullable = false)
    private long outputTokens;

    /** Tokens injected by Google Search grounding — billed at prompt rate but tracked separately. */
    @Column(name = "search_tokens",  nullable = false)
    private long searchTokens;

    @Column(name = "search_queries", nullable = false)
    private int searchQueries;

    @Column(name = "call_count",     nullable = false)
    private int callCount;

    @Column(name = "estimated_cost_usd", nullable = false, precision = 12, scale = 6)
    private BigDecimal estimatedCostUsd;
}