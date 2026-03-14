package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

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

    @Column(name = "summary", nullable = false, columnDefinition = "TEXT")
    private String summary;

    // INSIDE_JOKE | RECURRING_DRAMA | CATCHPHRASE | GROUP_DYNAMIC
    @Builder.Default
    @Column(name = "type", nullable = false)
    private String type = "INSIDE_JOKE";

    @Column(name = "last_updated", nullable = false)
    private OffsetDateTime lastUpdated = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        lastUpdated = OffsetDateTime.now();
    }
}
