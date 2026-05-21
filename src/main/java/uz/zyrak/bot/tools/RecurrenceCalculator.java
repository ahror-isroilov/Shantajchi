package uz.zyrak.bot.tools;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

/**
 * Computes the next trigger time for a recurring reminder from a canonical
 * recurrence token. The time-of-day of the original trigger is always preserved;
 * only the date advances.
 *
 * <p>Canonical tokens (produced by Gemini, stored in {@code scheduled_reminders.recurrence_rule}):
 * <ul>
 *   <li>{@code daily} — every day</li>
 *   <li>{@code every_other_day} — every second day</li>
 *   <li>{@code weekly} — same weekday every week</li>
 *   <li>{@code weekdays} — Monday through Friday</li>
 *   <li>{@code weekends} — Saturday and Sunday</li>
 *   <li>{@code monthly} — same day-of-month every month</li>
 * </ul>
 *
 * <p>Tashkent observes no DST, so {@link LocalDateTime} arithmetic stays correct.
 */
public final class RecurrenceCalculator {

    private static final Set<DayOfWeek> WEEKDAYS = Set.of(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);

    private static final Set<DayOfWeek> WEEKEND = Set.of(
            DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);

    private RecurrenceCalculator() {
    }

    /**
     * Returns the next trigger strictly after {@code now}, advancing from
     * {@code lastTrigger} by the given rule. Empty if the rule is unknown or blank —
     * the caller should then treat the reminder as one-time and stop it.
     */
    public static Optional<LocalDateTime> nextTrigger(LocalDateTime lastTrigger,
                                                      LocalDateTime now,
                                                      String rule) {
        String token = rule == null ? "" : rule.trim().toLowerCase();
        if (token.isEmpty()) return Optional.empty();

        LocalDateTime next = lastTrigger;
        // Advance until strictly in the future so a downtime gap can't cause a
        // catch-up burst of fires.
        for (int guard = 0; guard < 800; guard++) {
            next = advanceOnce(next, token);
            if (next == null) return Optional.empty();
            if (next.isAfter(now)) return Optional.of(next);
        }
        return Optional.empty();
    }

    private static LocalDateTime advanceOnce(LocalDateTime from, String token) {
        return switch (token) {
            case "daily"            -> from.plusDays(1);
            case "every_other_day"  -> from.plusDays(2);
            case "weekly"           -> from.plusWeeks(1);
            case "monthly"          -> from.plusMonths(1);
            case "weekdays"         -> nextMatchingDay(from, WEEKDAYS);
            case "weekends"         -> nextMatchingDay(from, WEEKEND);
            default                 -> null;
        };
    }

    private static LocalDateTime nextMatchingDay(LocalDateTime from, Set<DayOfWeek> allowed) {
        LocalDateTime candidate = from.plusDays(1);
        while (!allowed.contains(candidate.getDayOfWeek())) {
            candidate = candidate.plusDays(1);
        }
        return candidate;
    }

    /** Human-readable label for a canonical token, in English (for tool-result text). */
    public static String describe(boolean recurring, String rule) {
        if (!recurring) return "one-time";
        String token = rule == null ? "" : rule.trim().toLowerCase();
        return switch (token) {
            case "daily"           -> "every day";
            case "every_other_day" -> "every other day";
            case "weekly"          -> "every week";
            case "weekdays"        -> "every weekday";
            case "weekends"        -> "every weekend";
            case "monthly"         -> "every month";
            default                -> "recurring";
        };
    }
}
