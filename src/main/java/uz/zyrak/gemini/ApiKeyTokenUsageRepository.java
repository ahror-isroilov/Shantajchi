package uz.zyrak.gemini;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface ApiKeyTokenUsageRepository extends JpaRepository<ApiKeyTokenUsage, Long> {

    /**
     * Atomic upsert — safe for concurrent virtual threads.
     * On conflict (same key_hash + model_id + usage_date) increments all counters.
     */
    @Modifying
    @Query(value = """
            INSERT INTO api_key_token_usage
                (key_hash, model_id, usage_date, prompt_tokens, output_tokens,
                 search_tokens, search_queries, call_count, estimated_cost_usd)
            VALUES (:keyHash, :modelId, :usageDate, :promptTokens, :outputTokens,
                    :searchTokens, :searchQueries, 1, :costUsd)
            ON CONFLICT (key_hash, model_id, usage_date) DO UPDATE SET
                prompt_tokens      = api_key_token_usage.prompt_tokens  + EXCLUDED.prompt_tokens,
                output_tokens      = api_key_token_usage.output_tokens  + EXCLUDED.output_tokens,
                search_tokens      = api_key_token_usage.search_tokens  + EXCLUDED.search_tokens,
                search_queries     = api_key_token_usage.search_queries + EXCLUDED.search_queries,
                call_count         = api_key_token_usage.call_count     + 1,
                estimated_cost_usd = api_key_token_usage.estimated_cost_usd + EXCLUDED.estimated_cost_usd
            """, nativeQuery = true)
    void upsert(
            @Param("keyHash")       String keyHash,
            @Param("modelId")       String modelId,
            @Param("usageDate")     LocalDate usageDate,
            @Param("promptTokens")  long promptTokens,
            @Param("outputTokens")  long outputTokens,
            @Param("searchTokens")  long searchTokens,
            @Param("searchQueries") int searchQueries,
            @Param("costUsd")       BigDecimal costUsd
    );

    List<ApiKeyTokenUsage> findByUsageDateBetweenOrderByUsageDateDesc(LocalDate from, LocalDate to);

    List<ApiKeyTokenUsage> findByKeyHashAndUsageDateBetweenOrderByUsageDateDesc(
            String keyHash, LocalDate from, LocalDate to);

    @Query(value = """
            SELECT key_hash, model_id,
                   SUM(prompt_tokens)      AS prompt_tokens,
                   SUM(output_tokens)      AS output_tokens,
                   SUM(search_tokens)      AS search_tokens,
                   SUM(search_queries)     AS search_queries,
                   SUM(call_count)         AS call_count,
                   SUM(estimated_cost_usd) AS estimated_cost_usd
            FROM api_key_token_usage
            WHERE usage_date = :date
            GROUP BY key_hash, model_id
            ORDER BY key_hash, model_id
            """, nativeQuery = true)
    List<Object[]> findDailyBreakdownByKeyAndModel(@Param("date") LocalDate date);

    @Query(value = """
            SELECT usage_date,
                   SUM(prompt_tokens)      AS prompt_tokens,
                   SUM(output_tokens)      AS output_tokens,
                   SUM(search_tokens)      AS search_tokens,
                   SUM(call_count)         AS call_count,
                   SUM(estimated_cost_usd) AS total_cost_usd
            FROM api_key_token_usage
            WHERE usage_date BETWEEN :from AND :to
            GROUP BY usage_date
            ORDER BY usage_date DESC
            """, nativeQuery = true)
    List<Object[]> findDailyCreditSummary(@Param("from") LocalDate from, @Param("to") LocalDate to);
}