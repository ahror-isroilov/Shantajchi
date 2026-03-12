package uz.shantajchi.bot;

import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "bot_mood")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BotMood {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", nullable = false, unique = true)
    private Group group;

    @Column(name = "mood", nullable = false)
    private String mood = "neutral";

    @Column(name = "energy", nullable = false)
    private Short energy = 60;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
