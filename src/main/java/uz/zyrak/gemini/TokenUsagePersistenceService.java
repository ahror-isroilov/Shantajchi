package uz.zyrak.gemini;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Handles DB persistence of token usage records.
 *
 * Exists as a separate Spring bean so that @Transactional(REQUIRES_NEW)
 * is applied through the proxy — calling it directly from within
 * TokenUsageTracker (self-invocation) would bypass the proxy and silently
 * drop all writes with "Executing an update/delete query" errors.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsagePersistenceService {

    private final ApiKeyTokenUsageRepository keyUsageRepo;
    private final ScopeTokenUsageRepository scopeUsageRepo;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persist(String keyHash, String modelId,
                        Long groupId, Long botId,
                        int basePrompt, int outputTokens, int searchTokens) {
        try {
            GeminiModelRate rate = GeminiModelRate.forModelId(modelId);
            double cost = rate.computeCost(basePrompt + searchTokens, outputTokens);
            BigDecimal costUsd = BigDecimal.valueOf(cost).setScale(6, RoundingMode.HALF_UP);
            LocalDate today = LocalDate.now();
            String safeModel = modelId != null ? modelId : "unknown";

            keyUsageRepo.upsert(keyHash, safeModel, today,
                    basePrompt, outputTokens, searchTokens, 0, costUsd);

            if (groupId != null) {
                scopeUsageRepo.upsert("group", groupId, safeModel, today,
                        basePrompt, outputTokens, searchTokens);
            }
            if (botId != null) {
                scopeUsageRepo.upsert("bot", botId, safeModel, today,
                        basePrompt, outputTokens, searchTokens);
            }
        } catch (Exception e) {
            log.warn("[TokenPersist] DB persist failed for key={} model={}: {}",
                    keyHash, modelId, e.getMessage());
        }
    }
}