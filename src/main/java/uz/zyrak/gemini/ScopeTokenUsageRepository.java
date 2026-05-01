package uz.zyrak.gemini;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface ScopeTokenUsageRepository extends JpaRepository<ScopeTokenUsage, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO scope_token_usage
                (scope_type, scope_id, model_id, usage_date,
                 prompt_tokens, output_tokens, search_tokens, call_count)
            VALUES (:scopeType, :scopeId, :modelId, :usageDate,
                    :promptTokens, :outputTokens, :searchTokens, 1)
            ON CONFLICT (scope_type, scope_id, model_id, usage_date) DO UPDATE SET
                prompt_tokens = scope_token_usage.prompt_tokens + EXCLUDED.prompt_tokens,
                output_tokens = scope_token_usage.output_tokens + EXCLUDED.output_tokens,
                search_tokens = scope_token_usage.search_tokens + EXCLUDED.search_tokens,
                call_count    = scope_token_usage.call_count    + 1
            """, nativeQuery = true)
    void upsert(
            @Param("scopeType")    String scopeType,
            @Param("scopeId")      long scopeId,
            @Param("modelId")      String modelId,
            @Param("usageDate")    LocalDate usageDate,
            @Param("promptTokens") long promptTokens,
            @Param("outputTokens") long outputTokens,
            @Param("searchTokens") long searchTokens
    );

    @Query(value = """
            SELECT model_id,
                   SUM(prompt_tokens) AS prompt_tokens,
                   SUM(output_tokens) AS output_tokens,
                   SUM(search_tokens) AS search_tokens,
                   SUM(call_count)    AS call_count
            FROM scope_token_usage
            WHERE scope_type = :scopeType AND scope_id = :scopeId
              AND usage_date BETWEEN :from AND :to
            GROUP BY model_id
            """, nativeQuery = true)
    List<Object[]> findModelBreakdownForScope(
            @Param("scopeType") String scopeType,
            @Param("scopeId")   long scopeId,
            @Param("from")      LocalDate from,
            @Param("to")        LocalDate to
    );
}