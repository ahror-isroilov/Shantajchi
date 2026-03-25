package uz.shantajchi.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.dto.AdminDtos.*;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotInsightsService {

    private final BotInteractionRepository interactionRepo;
    private final RegisteredBotRepository botRepo;

    // ── Summary ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public InsightsSummaryDto getSummary(Long botId, int days, AdminUserDetails principal) {
        requireAccess(botId, principal);
        OffsetDateTime since = OffsetDateTime.now().minusDays(days);

        long total        = interactionRepo.countTotal(botId, since);
        long unanswered   = interactionRepo.countUnanswered(botId, since);
        long handoff      = interactionRepo.countPendingHandoff(botId, since);

        // Sentiment score — % of positive out of all classified
        List<Object[]> sentimentRows = interactionRepo.sentimentByDay(botId, since);
        long positive = 0, totalSentiment = 0;
        for (Object[] row : sentimentRows) {
            long cnt = ((Number) row[2]).longValue();
            totalSentiment += cnt;
            if ("POSITIVE".equals(row[1])) positive += cnt;
        }
        double positiveRate = totalSentiment > 0
                ? Math.round((positive * 100.0 / totalSentiment) * 10.0) / 10.0
                : 0.0;

        return new InsightsSummaryDto(total, unanswered, handoff, positiveRate, since);
    }

    @Transactional(readOnly = true)
    public PageDto<UnansweredItemDto> getUnanswered(Long botId, int days,
                                                    int page, int size,
                                                    AdminUserDetails principal) {
        requireAccess(botId, principal);
        OffsetDateTime since = OffsetDateTime.now().minusDays(days);
        PageRequest pr = PageRequest.of(page, size);

        Page<BotInteraction> result = interactionRepo.findUnanswered(botId, since, pr);
        List<UnansweredItemDto> content = result.getContent().stream()
                .map(i -> new UnansweredItemDto(
                        i.getId(), i.getMessageText(), i.getUserName(),
                        i.getSentiment().name(), i.telegramLink(), i.getOccurredAt()))
                .collect(Collectors.toList());

        return new PageDto<>(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public List<TopQuestionDto> getTopQuestions(Long botId, int days, int limit,
                                                AdminUserDetails principal) {
        requireAccess(botId, principal);
        OffsetDateTime since = OffsetDateTime.now().minusDays(days);

        List<BotInteraction> questions = interactionRepo.findQuestions(botId, since);

        // Group by normalized message text (lowercase, trimmed)
        return questions.stream()
                .collect(Collectors.groupingBy(
                        i -> i.getMessageText().toLowerCase().trim(),
                        Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(limit)
                .map(e -> new TopQuestionDto(e.getKey(), e.getValue()))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public PageDto<HandoffItemDto> getHandoffQueue(Long botId, int days,
                                                   int page, int size,
                                                   AdminUserDetails principal) {
        requireAccess(botId, principal);
        OffsetDateTime since = OffsetDateTime.now().minusDays(days);
        PageRequest pr = PageRequest.of(page, size);

        Page<BotInteraction> result = interactionRepo.findHandoffQueue(botId, since, pr);
        List<HandoffItemDto> content = result.getContent().stream()
                .map(i -> new HandoffItemDto(
                        i.getId(), i.getMessageText(), i.getUserName(),
                        i.getUserId(), i.getSentiment().name(),
                        i.telegramLink(), i.getOccurredAt()))
                .collect(Collectors.toList());

        return new PageDto<>(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public List<SentimentDayDto> getSentimentTrend(Long botId, int days,
                                                   AdminUserDetails principal) {
        requireAccess(botId, principal);
        OffsetDateTime since = OffsetDateTime.now().minusDays(days);

        List<Object[]> rows = interactionRepo.sentimentByDay(botId, since);

        // Group by date, collect all sentiments per day
        Map<String, Map<String, Long>> byDate = new LinkedHashMap<>();
        DateTimeFormatter fmt = DateTimeFormatter.ISO_LOCAL_DATE;

        for (Object[] row : rows) {
            // row[0] = java.sql.Timestamp or OffsetDateTime, row[1] = sentiment string, row[2] = count
            String date = toDateString(row[0], fmt);
            String sentiment = (String) row[1];
            long count = ((Number) row[2]).longValue();
            byDate.computeIfAbsent(date, k -> new HashMap<>())
                    .merge(sentiment, count, Long::sum);
        }

        return byDate.entrySet().stream()
                .map(e -> new SentimentDayDto(
                        e.getKey(),
                        e.getValue().getOrDefault("POSITIVE", 0L),
                        e.getValue().getOrDefault("NEUTRAL", 0L),
                        e.getValue().getOrDefault("NEGATIVE", 0L),
                        e.getValue().getOrDefault("FRUSTRATED", 0L)))
                .collect(Collectors.toList());
    }

    private RegisteredBot requireAccess(Long botId, AdminUserDetails principal) {
        RegisteredBot bot = botRepo.findById(botId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
        if (!bot.isActive()) throw new NoSuchElementException("Bot not found: " + botId);
        if (!principal.isSuperAdmin() && !principal.getOwnerId().equals(bot.getOwnerId())) {
            throw new AccessDeniedException("You do not own this bot.");
        }
        return bot;
    }

    private String toDateString(Object value, DateTimeFormatter fmt) {
        try {
            if (value instanceof java.sql.Timestamp ts) {
                return ts.toInstant().atOffset(ZoneOffset.UTC).format(fmt);
            }
            if (value instanceof OffsetDateTime odt) {
                return odt.format(fmt);
            }
            return value.toString().substring(0, 10);
        } catch (Exception e) {
            return value.toString().substring(0, 10);
        }
    }
}