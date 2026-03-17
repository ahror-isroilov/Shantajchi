package uz.shantajchi.admin.bots;


import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(
        name = "bot_group_assignments",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_bot_group", columnNames = {"registered_bot_id", "group_id"}
        )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BotGroupAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "registered_bot_id", nullable = false)
    private RegisteredBot registeredBot;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "group_title", length = 255)
    private String groupTitle;

    @Column(name = "onboarding_status", nullable = false, length = 20)
    @Builder.Default
    private String onboardingStatus = "pending";

    @Column(name = "onboarding_notes", columnDefinition = "TEXT")
    private String onboardingNotes;

    @Column(name = "last_checked_at")
    private OffsetDateTime lastCheckedAt;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "added_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime addedAt = OffsetDateTime.now();

    public boolean isHealthy() {
        return "healthy".equals(onboardingStatus);
    }

    public boolean isWarning() {
        return "warning".equals(onboardingStatus);
    }

    public boolean isBlocked() {
        return "blocked".equals(onboardingStatus);
    }

    public boolean isPending() {
        return "pending".equals(onboardingStatus);
    }
}
