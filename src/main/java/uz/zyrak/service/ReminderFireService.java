package uz.zyrak.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.bot.tools.ScheduledReminder;
import uz.zyrak.bot.tools.ScheduledReminderRepository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Fires due reminders every 30 seconds.
 * Sends the reminder text to the group chat, mentioning the target user if scoped.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReminderFireService {

    private final ScheduledReminderRepository reminderRepo;
    private final TelegramClient mainTelegramClient;

    @Scheduled(fixedDelay = 30_000)
    public void fireReminders() {
        List<ScheduledReminder> due = reminderRepo
                .findByFiredFalseAndCancelledFalseAndTriggerAtBefore(LocalDateTime.now());

        for (ScheduledReminder reminder : due) {
            try {
                fireReminder(reminder);
            } catch (Exception e) {
                log.error("[ReminderFire] Failed to fire reminder id={}: {}",
                        reminder.getId(), e.getMessage());
            }
        }
    }

    private void fireReminder(ScheduledReminder reminder) {
        String text = reminder.getTargetUserId() != null
                ? buildUserMention(reminder.getTargetUserId()) + " " + reminder.getText()
                : reminder.getText();

        sendMessage(reminder.getChatId(), text);

        if (reminder.isRecurring()) {
            log.info("[ReminderFire] Recurring reminder id={} rule={} — rescheduling",
                    reminder.getId(), reminder.getRecurrenceRule());
            reminder.setFired(false);
            reminder.setTriggerAt(reminder.getTriggerAt().plusDays(7)); // naive weekly
        } else {
            reminder.setFired(true);
        }
        reminderRepo.save(reminder);

        log.info("[ReminderFire] Fired reminder id={} to chatId={}",
                reminder.getId(), reminder.getChatId());
    }

    private String buildUserMention(Long userId) {
        return "<a href=\"tg://user?id=" + userId + "\">hey</a>,";
    }

    private void sendMessage(String chatId, String text) {
        try {
            mainTelegramClient.execute(SendMessage.builder()
                    .chatId(chatId)
                    .text(text)
                    .parseMode("HTML")
                    .build());
        } catch (Exception e) {
            log.error("[ReminderFire] sendMessage failed chatId={}: {}", chatId, e.getMessage());
        }
    }
}
