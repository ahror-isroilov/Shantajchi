package uz.zyrak.bot.tools;

import com.google.genai.types.FunctionCall;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.groupadministration.RestrictChatMember;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.ChatPermissions;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.service.ChatContextBuffer;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Executes tool calls returned by Gemini's function calling.
 * Returns optional text to send to the group (e.g. confirmation message).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolExecutor {

    private final TelegramClient mainTelegramClient;
    private final WarnLogRepository warnLogRepository;
    private final ScheduledReminderRepository reminderRepository;
    private final ChatContextBuffer contextBuffer;

    public Optional<String> execute(FunctionCall call, Message triggerMsg,
                                    BotContext ctx, String chatId) {
        String name = call.name().orElse("");
        Map<String, Object> args = call.args().orElse(Map.of());

        return switch (name) {
            case "restrict_user"     -> restrictUser(args, ctx, chatId);
            case "unrestrict_user"   -> unrestrictUser(args, ctx, chatId);
            case "warn_user"         -> warnUser(args, ctx, chatId);
            case "delete_message"    -> deleteMessage(args, ctx, chatId);
            case "schedule_reminder" -> scheduleReminder(args, triggerMsg, ctx, chatId);
            case "list_reminders"    -> listReminders(chatId);
            case "cancel_reminder"   -> cancelReminder(args, chatId);
            case "summarize_chat"    -> summarizeChat(args, ctx, chatId);
            case "edit_own_message"  -> editOwnMessage(args, ctx, chatId);
            default -> {
                log.warn("[ToolExecutor] Unknown tool: {}", name);
                yield Optional.empty();
            }
        };
    }

    private Optional<String> restrictUser(Map<String, Object> args, BotContext ctx, String chatId) {
        try {
            long userId = toLong(args.get("user_id"));
            int durationMinutes = toInt(args.get("duration_minutes"));
            String reason = toString(args.get("reason"));

            TelegramClient client = resolveClient(ctx);
            RestrictChatMember restrict = RestrictChatMember.builder()
                    .chatId(chatId)
                    .userId(userId)
                    .permissions(new ChatPermissions())  // all false = no permissions
                    .untilDate((int) (System.currentTimeMillis() / 1000 + durationMinutes * 60L))
                    .build();
            client.execute(restrict);

            log.info("[ToolExecutor] Restricted user={} in chat={} for {}min reason={}",
                    userId, chatId, durationMinutes, reason);
            return Optional.empty(); // Gemini already provides the text response
        } catch (Exception e) {
            log.error("[ToolExecutor] restrict_user failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> unrestrictUser(Map<String, Object> args, BotContext ctx, String chatId) {
        try {
            long userId = toLong(args.get("user_id"));
            TelegramClient client = resolveClient(ctx);

            ChatPermissions permissions = ChatPermissions.builder()
                    .canSendMessages(true)
                    .canSendOtherMessages(true)
                    .build();

            RestrictChatMember unrestrict = RestrictChatMember.builder()
                    .chatId(chatId)
                    .userId(userId)
                    .permissions(permissions)
                    .build();
            client.execute(unrestrict);
            log.info("[ToolExecutor] Unrestricted user={} in chat={}", userId, chatId);
            return Optional.empty();
        } catch (Exception e) {
            log.error("[ToolExecutor] unrestrict_user failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> warnUser(Map<String, Object> args, BotContext ctx, String chatId) {
        long userId = toLong(args.get("user_id"));
        String warnText = toString(args.get("warn_text"));

        // Persist warn to DB
        UserWarnLog warn = UserWarnLog.builder()
                .groupId(Long.parseLong(chatId))
                .userId(userId)
                .reason(warnText)
                .expiresAt(LocalDateTime.now().plusDays(7))
                .build();
        warnLogRepository.save(warn);

        log.info("[ToolExecutor] Warned user={} in chat={}", userId, chatId);
        // The warn_text itself becomes Zyrak's reply
        return Optional.of(warnText);
    }

    private Optional<String> deleteMessage(Map<String, Object> args, BotContext ctx, String chatId) {
        try {
            int messageId = toInt(args.get("message_id"));
            String reason = toString(args.get("reason"));
            TelegramClient client = resolveClient(ctx);
            client.execute(DeleteMessage.builder().chatId(chatId).messageId(messageId).build());
            log.info("[ToolExecutor] Deleted message={} in chat={} reason={}", messageId, chatId, reason);
        } catch (Exception e) {
            log.error("[ToolExecutor] delete_message failed: {}", e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<String> scheduleReminder(Map<String, Object> args, Message triggerMsg,
                                               BotContext ctx, String chatId) {
        String text = toString(args.get("text"));
        String triggerAtIso = toString(args.get("trigger_at_iso"));
        String scope = toString(args.getOrDefault("scope", "user"));
        boolean recurring = toBool(args.get("recurring"));
        String recurrenceRule = toString(args.get("recurrence_rule"));

        Long targetUserId = "user".equals(scope) && args.containsKey("target_user_id")
                ? toLong(args.get("target_user_id"))
                : null;

        LocalDateTime triggerAt = parseTriggerAt(triggerAtIso);
        if (triggerAt == null) {
            log.warn("[ToolExecutor] Could not parse trigger_at: {}", triggerAtIso);
            return Optional.of("Vaqtni tushunmadim, qayta aytib bering");
        }

        ScheduledReminder reminder = ScheduledReminder.builder()
                .groupId(triggerMsg.getChatId())
                .requestedBy(triggerMsg.getFrom().getId())
                .targetUserId(targetUserId)
                .chatId(chatId)
                .text(text)
                .triggerAt(triggerAt)
                .recurring(recurring)
                .recurrenceRule(recurrenceRule)
                .build();
        reminderRepository.save(reminder);

        log.info("[ToolExecutor] Scheduled reminder id={} at={} scope={}", reminder.getId(), triggerAt, scope);
        return Optional.empty(); // Gemini provides the confirmation text
    }

    private Optional<String> listReminders(String chatId) {
        List<ScheduledReminder> active = reminderRepository
                .findByChatIdAndFiredFalseAndCancelledFalseOrderByTriggerAtAsc(chatId);

        if (active.isEmpty()) {
            return Optional.of("No active reminders or tasks in this group.");
        }

        StringBuilder sb = new StringBuilder("Active reminders/tasks (by position):\n");
        int pos = 1;
        for (ScheduledReminder r : active) {
            sb.append(pos++).append(". ")
                    .append('"').append(r.getText()).append('"')
                    .append(" — ").append(formatTrigger(r.getTriggerAt()))
                    .append(" (").append(RecurrenceCalculator.describe(r.isRecurring(), r.getRecurrenceRule())).append(")")
                    .append(" [id=").append(r.getId()).append("]\n");
        }
        return Optional.of(sb.toString().trim());
    }

    private Optional<String> cancelReminder(Map<String, Object> args, String chatId) {
        ScheduledReminder target = resolveReminderToCancel(args, chatId);
        if (target == null) {
            return Optional.of("Could not find that reminder. Ask the user to clarify which one, "
                    + "or list the active reminders first.");
        }
        target.setCancelled(true);
        reminderRepository.save(target);
        log.info("[ToolExecutor] Cancelled reminder id={} in chat={}", target.getId(), chatId);
        return Optional.of("Cancelled reminder: \"" + target.getText() + "\".");
    }

    private ScheduledReminder resolveReminderToCancel(Map<String, Object> args, String chatId) {
        if (args.containsKey("reminder_id") && args.get("reminder_id") != null) {
            long reminderId = toLong(args.get("reminder_id"));
            return reminderRepository.findById(reminderId)
                    .filter(r -> chatId.equals(r.getChatId()) && !r.isFired() && !r.isCancelled())
                    .orElse(null);
        }
        if (args.containsKey("position") && args.get("position") != null) {
            int position = toInt(args.get("position"));
            List<ScheduledReminder> active = reminderRepository
                    .findByChatIdAndFiredFalseAndCancelledFalseOrderByTriggerAtAsc(chatId);
            if (position >= 1 && position <= active.size()) {
                return active.get(position - 1);
            }
        }
        return null;
    }

    private Optional<String> summarizeChat(Map<String, Object> args, BotContext ctx, String chatId) {
        int hoursBack = toInt(args.getOrDefault("hours_back", 2));
        List<String> messages = contextBuffer.getRecentMessages(chatId, hoursBack * 20);
        if (messages.isEmpty()) return Optional.of("Bu vaqt oralig'ida xabar topilmadi");

        int limit = Math.min(messages.size(), hoursBack * 15);
        String joined = String.join("\n", messages.subList(
                Math.max(0, messages.size() - limit), messages.size()
        ));
        // Return a signal that the executor handled it — GeminiService will summarize
        return Optional.of("__SUMMARIZE__:" + joined);
    }

    private Optional<String> editOwnMessage(Map<String, Object> args, BotContext ctx, String chatId) {
        try {
            int messageId = toInt(args.get("message_id"));
            String newText = toString(args.get("new_text"));
            TelegramClient client = resolveClient(ctx);
            client.execute(EditMessageText.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .text(newText)
                    .build());
            log.info("[ToolExecutor] Edited message={} in chat={}", messageId, chatId);
        } catch (Exception e) {
            log.error("[ToolExecutor] edit_own_message failed: {}", e.getMessage());
        }
        return Optional.empty();
    }

    private TelegramClient resolveClient(BotContext ctx) {
        return (ctx != null && ctx.client() != null) ? ctx.client() : mainTelegramClient;
    }

    private static final ZoneId BOT_ZONE = ZoneId.of("Asia/Tashkent");

    private static final DateTimeFormatter TRIGGER_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private static String formatTrigger(LocalDateTime triggerAt) {
        return triggerAt != null ? triggerAt.format(TRIGGER_FORMAT) : "?";
    }

    private static LocalDateTime parseTriggerAt(String value) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        try {
            return OffsetDateTime.parse(trimmed)
                    .atZoneSameInstant(BOT_ZONE)
                    .toLocalDateTime();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed);
        } catch (DateTimeParseException ignored) {
        }
        return null;
    }

    // --- Type conversion helpers for Map<String, Object> from Gemini ---

    private static long toLong(Object val) {
        if (val instanceof Number n) return n.longValue();
        if (val instanceof String s) return Long.parseLong(s);
        return 0L;
    }

    private static int toInt(Object val) {
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s) return Integer.parseInt(s);
        return 0;
    }

    private static boolean toBool(Object val) {
        if (val instanceof Boolean b) return b;
        if (val instanceof String s) return Boolean.parseBoolean(s);
        return false;
    }

    private static String toString(Object val) {
        return val != null ? val.toString() : null;
    }
}
