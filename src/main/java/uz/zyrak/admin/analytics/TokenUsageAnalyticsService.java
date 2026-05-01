package uz.zyrak.admin.analytics;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.dto.AdminDtos.*;
import uz.zyrak.gemini.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class TokenUsageAnalyticsService {

    private final ApiKeyTokenUsageRepository keyUsageRepo;
    private final GeminiKeyPool geminiKeyPool;
    private final TokenUsageTracker tokenUsageTracker;

    /**
     * Returns the detailed per-key, per-model breakdown for today.
     * Reads live RPM/in-flight from memory, token counts from DB (today's rows).
     */
    @Transactional(readOnly = true)
    public List<ApiKeyDetailDto> getKeyDetails() {
        List<Object[]> dbRows = keyUsageRepo.findDailyBreakdownByKeyAndModel(LocalDate.now());
        List<GeminiKeyPool.KeyStatus> liveStatuses = geminiKeyPool.getKeyStatuses(tokenUsageTracker);

        return liveStatuses.stream().map(live -> {
            // Collect all DB rows for this key
            List<ModelUsageDto> modelBreakdown = dbRows.stream()
                    .filter(r -> live.keyHash().equals(r[0]))
                    .map(r -> {
                        String modelId  = (String) r[1];
                        long prompt     = toLong(r[2]);
                        long output     = toLong(r[3]);
                        long search     = toLong(r[4]);
                        int  calls      = toInt(r[6]);
                        GeminiModelRate rate = GeminiModelRate.forModelId(modelId);
                        double cost = rate.computeCost(prompt + search, output);
                        return new ModelUsageDto(modelId, prompt, output, search, calls, cost);
                    })
                    .toList();

            double totalCost24h = modelBreakdown.stream()
                    .mapToDouble(ModelUsageDto::estimatedCostUsd).sum();
            double projectedMonth = totalCost24h * 30;

            return new ApiKeyDetailDto(
                    live.keyHash(), live.rpm(), live.rpmLimit(),
                    live.inFlight(), live.backingOff(), live.backOffRemainingMs(),
                    live.circuitState(),
                    modelBreakdown,
                    totalCost24h,
                    projectedMonth
            );
        }).toList();
    }

    /**
     * Returns a daily credit usage summary for the last N days.
     */
    @Transactional(readOnly = true)
    public CreditUsageDto getCreditUsage(int days) {
        LocalDate to   = LocalDate.now();
        LocalDate from = to.minusDays(days - 1L);

        List<Object[]> rows = keyUsageRepo.findDailyCreditSummary(from, to);

        List<CreditDayDto> dayDtos = rows.stream().map(r -> new CreditDayDto(
                r[0].toString(),
                toLong(r[1]),
                toLong(r[2]),
                toLong(r[3]),
                toInt(r[4]),
                toDouble(r[5])
        )).toList();

        double total = dayDtos.stream().mapToDouble(CreditDayDto::costUsd).sum();
        double avg   = dayDtos.isEmpty() ? 0 : total / dayDtos.size();

        return new CreditUsageDto(dayDtos, total, avg, avg * 30);
    }

    /**
     * Builds a KeyStatDto list for the platform summary — includes model breakdown from DB.
     */
    @Transactional(readOnly = true)
    public List<KeyStatDto> getKeyStats() {
        List<Object[]> dbRows = keyUsageRepo.findDailyBreakdownByKeyAndModel(LocalDate.now());
        List<GeminiKeyPool.KeyStatus> liveStatuses = geminiKeyPool.getKeyStatuses(tokenUsageTracker);

        return liveStatuses.stream().map(live -> {
            List<ModelUsageDto> breakdown = dbRows.stream()
                    .filter(r -> live.keyHash().equals(r[0]))
                    .map(r -> {
                        String modelId = (String) r[1];
                        long prompt = toLong(r[2]);
                        long output = toLong(r[3]);
                        long search = toLong(r[4]);
                        int calls   = toInt(r[6]);
                        double cost = GeminiModelRate.forModelId(modelId).computeCost(prompt + search, output);
                        return new ModelUsageDto(modelId, prompt, output, search, calls, cost);
                    })
                    .toList();

            double totalCost = breakdown.stream().mapToDouble(ModelUsageDto::estimatedCostUsd).sum();
            long totalPrompt = breakdown.stream().mapToLong(ModelUsageDto::promptTokens).sum();
            long totalOutput = breakdown.stream().mapToLong(ModelUsageDto::outputTokens).sum();

            return new KeyStatDto(
                    live.keyHash(), live.rpm(), live.rpmLimit(),
                    live.inFlight(), live.backingOff(), live.backOffRemainingMs(),
                    totalPrompt, totalOutput, live.circuitState(),
                    breakdown, totalCost
            );
        }).toList();
    }

    private long toLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(v.toString()); } catch (Exception e) { return 0L; }
    }

    private int toInt(Object v) { return (int) toLong(v); }

    private double toDouble(Object v) {
        if (v == null) return 0.0;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(v.toString()); } catch (Exception e) { return 0.0; }
    }
}