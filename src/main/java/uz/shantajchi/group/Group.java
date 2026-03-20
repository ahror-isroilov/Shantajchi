package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Group {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false, unique = true)
    private Long groupId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "title")
    private String title;

//  encoding fix
    @Column(name = "language", nullable = false)
    private String language = "uz";

    @Column(name = "active", nullable = false)
    private Boolean active = true;

    @Column(name = "added_at", nullable = false, updatable = false)
    private OffsetDateTime addedAt = OffsetDateTime.now();

    @Column(name = "last_active_at")
    private OffsetDateTime lastActiveAt;
}
