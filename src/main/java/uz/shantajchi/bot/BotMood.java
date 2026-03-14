package uz.shantajchi.bot;

import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "bot_mood")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class BotMood {

    @Id
    @Column(name = "group_id")
    private Long groupId;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", referencedColumnName = "group_id",
            insertable = false, updatable = false)
    private Group group;

    @Builder.Default
    @Column(name = "mood", nullable = false)
    private String mood = "neutral";

    @Builder.Default
    @Column(name = "energy", nullable = false)
    private Short energy = 60;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Builder.Default
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
