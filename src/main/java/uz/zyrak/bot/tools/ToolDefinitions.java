package uz.zyrak.bot.tools;

import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.Schema;
import com.google.genai.types.Tool;
import com.google.genai.types.Type;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds Gemini function-calling tool declarations based on which tools
 * are enabled for a given group.
 */
@Component
public class ToolDefinitions {

    private static final Type STRING       = new Type(Type.Known.STRING);
    private static final Type INTEGER      = new Type(Type.Known.INTEGER);
    private static final Type BOOLEAN_TYPE = new Type(Type.Known.BOOLEAN);
    private static final Type OBJECT       = new Type(Type.Known.OBJECT);

    public List<Tool> buildToolsForGroup(GroupToolSettings settings) {
        if (settings == null) settings = GroupToolSettings.defaults();

        List<FunctionDeclaration> functions = new ArrayList<>();

        // Always available
        if (settings.summarizeEnabled()) {
            functions.add(buildSummarize());
        }

        if (settings.remindersEnabled()) {
            functions.add(buildScheduleReminder());
            functions.add(buildCancelReminder());
        }

        if (settings.moderationEnabled()) {
            functions.add(buildWarnUser());
            functions.add(buildRestrictUser());
            functions.add(buildUnrestrictUser());
        }

        if (settings.deleteSpamEnabled() || settings.deleteSensitiveEnabled()) {
            functions.add(buildDeleteMessage());
        }

        // Always available for Zyrak to self-correct
        functions.add(buildEditOwnMessage());

        if (functions.isEmpty()) return List.of();
        return List.of(Tool.builder().functionDeclarations(functions).build());
    }

    private FunctionDeclaration buildRestrictUser() {
        return FunctionDeclaration.builder()
                .name("restrict_user")
                .description("Restrict a user from sending messages in the group. " +
                        "Use only when the user has already been warned and continues the same behavior, " +
                        "OR when the behavior is extremely severe (mass spam, explicit threats).")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "user_id", Schema.builder().type(INTEGER)
                                        .description("Telegram user ID to restrict").build(),
                                "duration_minutes", Schema.builder().type(INTEGER)
                                        .description("How long to restrict. Scale with severity: 15-30 for first restrict, 60-240 for repeat, 1440 for severe.").build(),
                                "reason", Schema.builder().type(STRING)
                                        .description("Short reason in the group's language").build()
                        ))
                        .required(List.of("user_id", "duration_minutes", "reason"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildWarnUser() {
        return FunctionDeclaration.builder()
                .name("warn_user")
                .description("Issue a verbal warning to a user. Use before restricting. " +
                        "The warning text will be sent as Zyrak's message in the group.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "user_id", Schema.builder().type(INTEGER).build(),
                                "warn_text", Schema.builder().type(STRING)
                                        .description("What to say to the user — in Zyrak's natural voice, not robotic").build()
                        ))
                        .required(List.of("user_id", "warn_text"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildUnrestrictUser() {
        return FunctionDeclaration.builder()
                .name("unrestrict_user")
                .description("Remove messaging restriction from a user.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "user_id", Schema.builder().type(INTEGER).build()
                        ))
                        .required(List.of("user_id"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildDeleteMessage() {
        return FunctionDeclaration.builder()
                .name("delete_message")
                .description("Delete a message from the group. Use only for: " +
                        "1) Spam flood (5+ identical messages in short window), " +
                        "2) Publicly shared sensitive personal data (card numbers, passwords, personal addresses), " +
                        "3) Content explicitly violating an owner rule. " +
                        "Never delete opinions, arguments, or content you merely disagree with.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "message_id", Schema.builder().type(INTEGER)
                                        .description("Telegram message ID to delete").build(),
                                "reason", Schema.builder().type(STRING).build()
                        ))
                        .required(List.of("message_id", "reason"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildScheduleReminder() {
        return FunctionDeclaration.builder()
                .name("schedule_reminder")
                .description("Schedule a reminder for a user or the whole group. " +
                        "If the time is ambiguous, ask for clarification before scheduling. " +
                        "Confirm with the user after scheduling.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "text", Schema.builder().type(STRING)
                                        .description("Reminder text").build(),
                                "trigger_at_iso", Schema.builder().type(STRING)
                                        .description("ISO 8601 datetime WITH explicit Tashkent offset +05:00. " +
                                                "Format: YYYY-MM-DDTHH:MM:SS+05:00 (e.g. 2026-05-19T23:30:00+05:00). " +
                                                "Never omit the offset, never use Z.").build(),
                                "scope", Schema.builder().type(STRING)
                                        .description("'user' for personal reminder, 'group' for whole group").build(),
                                "target_user_id", Schema.builder().type(INTEGER)
                                        .description("Required when scope=user. The user who requested it.").build(),
                                "recurring", Schema.builder().type(BOOLEAN_TYPE).build(),
                                "recurrence_rule", Schema.builder().type(STRING)
                                        .description("Natural description of recurrence if recurring=true, e.g. 'every friday 18:00'").build()
                        ))
                        .required(List.of("text", "trigger_at_iso", "scope"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildCancelReminder() {
        return FunctionDeclaration.builder()
                .name("cancel_reminder")
                .description("Cancel a previously scheduled reminder.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "reminder_id", Schema.builder().type(INTEGER).build()
                        ))
                        .required(List.of("reminder_id"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildSummarize() {
        return FunctionDeclaration.builder()
                .name("summarize_chat")
                .description("Summarize the recent conversation in this group. " +
                        "Triggered when someone asks what happened recently or asks for a summary.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "hours_back", Schema.builder().type(INTEGER)
                                        .description("How many hours back to summarize. Default 2 if not specified by user.").build()
                        ))
                        .required(List.of("hours_back"))
                        .build())
                .build();
    }

    private FunctionDeclaration buildEditOwnMessage() {
        return FunctionDeclaration.builder()
                .name("edit_own_message")
                .description("Edit one of Zyrak's own previously sent messages. " +
                        "Use when Zyrak stated something incorrect and wants to correct it, " +
                        "or when a user points out an error in Zyrak's message.")
                .parameters(Schema.builder()
                        .type(OBJECT)
                        .properties(Map.of(
                                "message_id", Schema.builder().type(INTEGER)
                                        .description("Message ID of Zyrak's own message to edit").build(),
                                "new_text", Schema.builder().type(STRING)
                                        .description("The corrected text").build()
                        ))
                        .required(List.of("message_id", "new_text"))
                        .build())
                .build();
    }
}
