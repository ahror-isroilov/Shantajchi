package uz.zyrak.bot;

import jakarta.persistence.*;
import lombok.*;
import uz.zyrak.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "member_profiles")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class MemberProfile {

    @EmbeddedId
    private MemberProfileId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", referencedColumnName = "group_id",
            insertable = false, updatable = false)
    private Group group;

    @Column(name = "name")
    private String name;

    @Column(name = "username")
    private String username;

    @Column(name = "traits", columnDefinition = "TEXT")
    private String traits;

    @Builder.Default
    @Column(name = "last_updated", nullable = false)
    private OffsetDateTime lastUpdated = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        lastUpdated = OffsetDateTime.now();
    }
}