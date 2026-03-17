package uz.shantajchi.bot;

import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

@Entity
@Table(name = "owner_directives")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OwnerDirective {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", referencedColumnName = "group_id", nullable = false)
    private Group group;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "raw_text", nullable = false, columnDefinition = "TEXT")
    private String rawText;

    @Column(name = "directive", nullable = false, columnDefinition = "TEXT")
    private String directive;

    @Builder.Default
    @Column(name = "active", nullable = false)
    private Boolean active = true;

    @Builder.Default
    @Column(name = "issued_at", nullable = false, updatable = false)
    private OffsetDateTime issuedAt = OffsetDateTime.now();

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @Column(name = "target_user_id")
    private Long targetUserId;

    public boolean isExpired() {
        return expiresAt != null && OffsetDateTime.now().isAfter(expiresAt);
    }
}
