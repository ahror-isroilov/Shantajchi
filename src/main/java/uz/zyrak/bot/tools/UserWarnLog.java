package uz.zyrak.bot.tools;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_warn_log")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class UserWarnLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "reason")
    private String reason;

    @Builder.Default
    @Column(name = "warned_at", nullable = false)
    private LocalDateTime warnedAt = LocalDateTime.now();

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;
}
