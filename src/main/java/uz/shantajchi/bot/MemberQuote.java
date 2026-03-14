package uz.shantajchi.bot;


import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;


@Entity
@Table(name = "member_quotes",
        indexes = @Index(name = "idx_member_quotes_group_user",
                columnList = "group_id, user_id, recorded_at DESC"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MemberQuote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", referencedColumnName = "group_id", nullable = false)
    private Group group;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "quote", nullable = false, columnDefinition = "TEXT")
    private String quote;

    @Builder.Default
    @Column(name = "recorded_at", nullable = false)
    private OffsetDateTime recordedAt = OffsetDateTime.now();
}

