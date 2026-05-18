package uz.zyrak.bot.tools;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "scheduled_reminders")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class ScheduledReminder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "requested_by", nullable = false)
    private Long requestedBy;

    @Column(name = "target_user_id")
    private Long targetUserId;

    @Column(name = "chat_id", nullable = false)
    private String chatId;

    @Column(name = "text", nullable = false)
    private String text;

    @Column(name = "trigger_at", nullable = false)
    private LocalDateTime triggerAt;

    @Builder.Default
    @Column(name = "recurring", nullable = false)
    private boolean recurring = false;

    @Column(name = "recurrence_rule")
    private String recurrenceRule;

    @Builder.Default
    @Column(name = "fired", nullable = false)
    private boolean fired = false;

    @Builder.Default
    @Column(name = "cancelled", nullable = false)
    private boolean cancelled = false;

    @Builder.Default
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
