package uz.shantajchi.bot;


import jakarta.persistence.*;
import lombok.*;
import uz.shantajchi.group.Group;

import java.time.OffsetDateTime;

/**
 * Stores up to 5 verbatim message samples per group member.
 * Used to give Gemini real writing examples when mimic mode fires.
 * <p>
 * KnowledgeUpdateService inserts here and prunes to MAX_QUOTES_PER_MEMBER
 * after each insert using a delete-oldest query.
 */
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
    @JoinColumn(name = "group_id", nullable = false)
    private Group group;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "quote", nullable = false, columnDefinition = "TEXT")
    private String quote;

    @Builder.Default
    @Column(name = "recorded_at", nullable = false)
    private OffsetDateTime recordedAt = OffsetDateTime.now();
}