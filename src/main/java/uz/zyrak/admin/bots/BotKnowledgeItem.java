package uz.zyrak.admin.bots;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "bot_knowledge_items")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class BotKnowledgeItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "registered_bot_id", nullable = false)
    private Long registeredBotId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private KnowledgeCategory category;

    @Column(name = "item_key", nullable = false, length = 300)
    private String itemKey;

    @Column(name = "item_value", nullable = false, columnDefinition = "TEXT")
    private String itemValue;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    @Builder.Default
    private KnowledgeSource source = KnowledgeSource.MANUAL;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime createdAt = OffsetDateTime.now();

    public boolean isExpired() {
        return expiresAt != null && OffsetDateTime.now().isAfter(expiresAt);
    }

    public enum KnowledgeCategory {
        PRODUCT, FAQ, POLICY, CONTACT, HOURS
    }

    public enum KnowledgeSource {
        MANUAL, IMPORT, API
    }
}