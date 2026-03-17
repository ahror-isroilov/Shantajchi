package uz.shantajchi.admin.bots;


import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "registered_bots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegisteredBot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "bot_token_enc", nullable = false, unique = true)
    private String botTokenEnc;

    @Column(name = "bot_username", nullable = false, length = 100)
    private String botUsername;

    @Column(name = "bot_name", nullable = false, length = 200)
    private String botName;

    @Column(name = "webhook_secret", nullable = false, unique = true, length = 64)
    private String webhookSecret;

    @Column(name = "personality", columnDefinition = "TEXT")
    private String personality;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "registered_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime registeredAt = OffsetDateTime.now();
}
