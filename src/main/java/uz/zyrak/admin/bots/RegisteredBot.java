package uz.zyrak.admin.bots;


import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "registered_bots")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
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

    @Enumerated(EnumType.STRING)
    @Column(name = "persona_template", nullable = false, length = 30)
    @Builder.Default
    private PersonaTemplate personaTemplate = PersonaTemplate.ZYRAK;

    @Enumerated(EnumType.STRING)
    @Column(name = "communication_style", length = 30)
    private CommunicationStyle communicationStyle;

    @Column(name = "business_name", length = 200)
    private String businessName;

    @Column(name = "business_description", columnDefinition = "TEXT")
    private String businessDescription;

    @Column(name = "escalation_contact", length = 200)
    private String escalationContact;

    @Column(name = "custom_instructions", columnDefinition = "TEXT")
    private String customInstructions;

    @Column(name = "personality", columnDefinition = "TEXT")
    private String personality;

    @Column(name = "persona_description", columnDefinition = "TEXT")
    private String personaDescription;

    @Column(name = "persona_icon", length = 10)
    private String personaIcon;

    @Column(name = "persona_color", length = 7)
    private String personaColor;

    @Column(name = "chit_chat_mode", nullable = false)
    private boolean chitChatMode = false;

    @Column(name = "response_rate", nullable = false)
    private short responseRate = 50;

    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "group_title", length = 255)
    private String groupTitle;

    @Column(name = "group_active", nullable = false)
    @Builder.Default
    private boolean groupActive = false;

    @Column(name = "group_last_active")
    private OffsetDateTime groupLastActive;

    @Column(name = "onboarding_status", nullable = false, length = 20)
    @Builder.Default
    private String onboardingStatus = "pending";

    @Column(name = "onboarding_notes", columnDefinition = "TEXT")
    private String onboardingNotes;

    @Column(name = "last_verified_at")
    private OffsetDateTime lastVerifiedAt;

    @Column(name = "dm_replies_enabled", nullable = false)
    @Builder.Default
    private boolean dmRepliesEnabled = false;

    @Column(name = "managed_bot_source", nullable = false)
    @Builder.Default
    private boolean managedBotSource = false;

    @Column(name = "telegram_creator_id")
    private Long telegramCreatorId;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "registered_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime registeredAt = OffsetDateTime.now();

    public boolean isAssigned()        { return groupId != null; }
    public boolean isHealthy()         { return "healthy".equals(onboardingStatus); }
    public boolean isWarning()         { return "warning".equals(onboardingStatus); }
    public boolean isBlocked()         { return "blocked".equals(onboardingStatus); }
    public boolean isPending()         { return "pending".equals(onboardingStatus); }
    public boolean isBusinessPersona() { return personaTemplate != PersonaTemplate.ZYRAK; }

    public void assignGroup(Long groupId, String groupTitle) {
        this.groupId = groupId;
        this.groupTitle = groupTitle;
        this.groupActive = true;
        this.onboardingStatus = "pending";
        this.onboardingNotes = null;
    }

    public void unassignGroup() {
        this.groupId = null;
        this.groupTitle = null;
        this.groupActive = false;
        this.onboardingStatus = "pending";
        this.onboardingNotes = null;
        this.lastVerifiedAt = null;
    }

    public void touchGroupActive() {
        this.groupLastActive = OffsetDateTime.now();
    }
}