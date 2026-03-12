package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

import java.time.OffsetDateTime;

@Entity
@Table(name = "groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Group implements Persistable<Long> {
    @Id
    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "title")
    private String title;

    @Column(name = "language", nullable = false)
    private String language = "uz";

    @Column(name = "active", nullable = false)
    private Boolean active = true;

    @Column(name = "added_at", nullable = false, updatable = false)
    private OffsetDateTime addedAt = OffsetDateTime.now();

    @Column(name = "last_active_at")
    private OffsetDateTime lastActiveAt;

    @Transient
    @Builder.Default
    private boolean isNew = true;


    @Override
    public @Nullable Long getId() {
        return groupId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    void markNotNew() {
        this.isNew = false;
    }
}
