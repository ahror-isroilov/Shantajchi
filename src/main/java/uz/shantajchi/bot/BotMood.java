package uz.shantajchi.bot;

import jakarta.persistence.*;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "bot_mood")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BotMood implements Persistable<Long> {
    @Id
    @Column(name = "group_id")
    private Long groupId;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "group_id")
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

    @Override
    public @Nullable Long getId() {
        return groupId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @Transient
    @Builder.Default
    private boolean isNew = true;

}
