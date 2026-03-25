package uz.shantajchi.admin.bots;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "bot_interactions")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class BotInteraction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "registered_bot_id", nullable = false)
    private Long registeredBotId;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "user_name", length = 255)
    private String userName;

    @Column(name = "message_text", nullable = false, columnDefinition = "TEXT")
    private String messageText;

    @Enumerated(EnumType.STRING)
    @Column(name = "intent", nullable = false, length = 20)
    @Builder.Default
    private Intent intent = Intent.OTHER;

    @Enumerated(EnumType.STRING)
    @Column(name = "sentiment", nullable = false, length = 20)
    @Builder.Default
    private Sentiment sentiment = Sentiment.NEUTRAL;

    @Column(name = "was_answered", nullable = false)
    @Builder.Default
    private boolean wasAnswered = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "confidence", nullable = false, length = 10)
    @Builder.Default
    private Confidence confidence = Confidence.HIGH;

    @Column(name = "needs_handoff", nullable = false)
    @Builder.Default
    private boolean needsHandoff = false;

    @Column(name = "message_id")
    private Long messageId;

    @Column(name = "group_username", length = 100)
    private String groupUsername;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime occurredAt = OffsetDateTime.now();

    public String telegramLink() {
        if (messageId == null) return null;
        if (groupUsername != null && !groupUsername.isBlank()) {
            return "https://t.me/" + groupUsername + "/" + messageId;
        }
        String chatPart = String.valueOf(groupId).replaceFirst("^-100", "");
        return "https://t.me/c/" + chatPart + "/" + messageId;
    }

    public enum Intent {
        QUESTION, COMPLAINT, BUY_INTENT, CHIT_CHAT, OTHER
    }

    public enum Sentiment {
        POSITIVE, NEUTRAL, NEGATIVE, FRUSTRATED
    }

    public enum Confidence {
        HIGH, LOW
    }
}