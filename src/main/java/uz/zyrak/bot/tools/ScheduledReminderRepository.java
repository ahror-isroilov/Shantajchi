package uz.zyrak.bot.tools;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ScheduledReminderRepository extends JpaRepository<ScheduledReminder, Long> {

    List<ScheduledReminder> findByFiredFalseAndCancelledFalseAndTriggerAtBefore(
            LocalDateTime now);

    List<ScheduledReminder> findByChatIdAndFiredFalseAndCancelledFalseOrderByTriggerAtAsc(
            String chatId);
}
