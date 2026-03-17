package uz.shantajchi.group;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "group_config")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class GroupConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", referencedColumnName = "group_id",
            nullable = false, unique = true)
    private Group group;

    @Builder.Default
    @Column(name = "bot_name", nullable = false)
    private String botName = "Shantajchi";

    @Builder.Default
    @Column(name = "base_mood", nullable = false)
    private String baseMood = "neutral";

    @Builder.Default
    @Column(name = "response_rate", nullable = false)
    private Short responseRate = 50;

    @Builder.Default
    @Column(name = "media_stickers_enabled", nullable = false)
    private Boolean mediaStickersEnabled = true;

    @Builder.Default
    @Column(name = "media_gifs_enabled", nullable = false)
    private Boolean mediaGifsEnabled = true;

    @Builder.Default
    @Column(name = "media_voice_enabled", nullable = false)
    private Boolean mediaVoiceEnabled = true;

    @Column(name = "custom_prompt", columnDefinition = "TEXT")
    private String customPrompt;

    @Builder.Default
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    @PreUpdate
    public void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}