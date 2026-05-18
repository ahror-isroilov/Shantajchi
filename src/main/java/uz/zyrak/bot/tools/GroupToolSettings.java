package uz.zyrak.bot.tools;

/**
 * Immutable snapshot of which tools are enabled for a group.
 * Constructed from GroupConfig fields; carried in BotContext.
 */
public record GroupToolSettings(
        boolean moderationEnabled,
        boolean deleteSpamEnabled,
        boolean deleteSensitiveEnabled,
        boolean remindersEnabled,
        boolean summarizeEnabled
) {
    /** All tools off except always-on defaults (summarize, reminders). */
    public static GroupToolSettings defaults() {
        return new GroupToolSettings(false, false, false, true, true);
    }

    public static GroupToolSettings fromConfig(uz.zyrak.group.GroupConfig config) {
        return new GroupToolSettings(
                Boolean.TRUE.equals(config.getModerationEnabled()),
                Boolean.TRUE.equals(config.getDeleteSpamEnabled()),
                Boolean.TRUE.equals(config.getDeleteSensitiveEnabled()),
                Boolean.TRUE.equals(config.getRemindersEnabled()),
                Boolean.TRUE.equals(config.getSummarizeEnabled())
        );
    }

    /** True if any tool beyond the always-available ones is enabled. */
    public boolean hasAnyToolEnabled() {
        return moderationEnabled || deleteSpamEnabled || deleteSensitiveEnabled
                || remindersEnabled || summarizeEnabled;
    }
}
