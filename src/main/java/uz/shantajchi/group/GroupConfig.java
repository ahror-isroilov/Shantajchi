package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

import java.time.OffsetDateTime;

@Entity
@Table(name = "group_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GroupConfig implements Persistable<Long> {
    @Id
    @Column(name = "group_id")
    private Long groupId;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "group_id")
    private Group group;

    @Column(name = "bot_name", nullable = false)
    private String botName = "Shantajchi";

    @Column(name = "base_mood", nullable = false)
    private String baseMood = "neutral";

    @Column(name = "response_rate", nullable = false)
    private Short responseRate = 50;

    @Column(name = "custom_prompt", columnDefinition = "TEXT")
    private String customPrompt;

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

    @Transient
    @Builder.Default
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    void markNotNew() {
        this.isNew = false;
    }
}
