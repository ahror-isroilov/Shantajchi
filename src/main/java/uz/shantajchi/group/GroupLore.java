package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "group_lore")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class GroupLore {

    @EmbeddedId
    private GroupLoreId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("groupId")
    @JoinColumn(name = "group_id")
    private Group group;

    // AI-written running summary: "Ongoing rent dispute since Tuesday.
    // Davron keeps calculating who owes what."
    @Column(name = "summary", nullable = false, columnDefinition = "TEXT")
    private String summary;

    @Column(name = "last_updated", nullable = false)
    private OffsetDateTime lastUpdated = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        lastUpdated = OffsetDateTime.now();
    }
}