package uz.zyrak.gemini;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;

@Entity
@Table(name = "scope_token_usage",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_scope_model_date",
                columnNames = {"scope_type", "scope_id", "model_id", "usage_date"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ScopeTokenUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** "group" or "bot" */
    @Column(name = "scope_type", nullable = false, length = 10)
    private String scopeType;

    @Column(name = "scope_id",   nullable = false)
    private long scopeId;

    @Column(name = "model_id",   nullable = false, length = 80)
    private String modelId;

    @Column(name = "usage_date", nullable = false)
    private LocalDate usageDate;

    @Column(name = "prompt_tokens",  nullable = false)
    private long promptTokens;

    @Column(name = "output_tokens",  nullable = false)
    private long outputTokens;

    @Column(name = "search_tokens",  nullable = false)
    private long searchTokens;

    @Column(name = "call_count",     nullable = false)
    private int callCount;
}