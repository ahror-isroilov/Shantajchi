package uz.zyrak.group;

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
    @JoinColumn(name = "group_id", referencedColumnName = "group_id",
            insertable = false, updatable = false)
    private Group group;

    @Column(name = "summary", nullable = false, columnDefinition = "TEXT")
    private String summary;

    @Builder.Default
    @Column(name = "type", nullable = false, columnDefinition = "lore_type")
    private String type = "INSIDE_JOKE";

    @Builder.Default
    @Column(name = "last_updated", nullable = false)
    private OffsetDateTime lastUpdated = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        lastUpdated = OffsetDateTime.now();
    }
}