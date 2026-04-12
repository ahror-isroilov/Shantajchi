package uz.zyrak.admin;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * Dashboard login account.
 *
 * A SUPER_ADMIN has owner_id = null and sees every group.
 * An OWNER has owner_id set to their Telegram user ID and can only manage
 * groups where groups.owner_id matches that value.
 *
 * Accounts created via Telegram login have password_hash = null
 * and telegram_id set. Classic accounts have password_hash set
 * and telegram_id = null. Both types issue the same JWT on login.
 *
 * scheduled_delete_at — set when user requests account deletion.
 * A nightly job permanently deletes accounts past this timestamp.
 */
@Entity
@Table(name = "admin_users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AdminUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, unique = true, length = 100)
    private String username;

    @Column(name = "password_hash")
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    @Builder.Default
    private AdminRole role = AdminRole.OWNER;

    @Column(name = "owner_id")
    private Long ownerId;

    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "locale", nullable = false, length = 5)
    @Builder.Default
    private String locale = "uz";

    @Column(name = "telegram_id", unique = true)
    private Long telegramId;

    @Column(name = "telegram_name", length = 200)
    private String telegramName;

    @Column(name = "display_name", length = 200)
    private String displayName;

    @Column(name = "scheduled_delete_at")
    private OffsetDateTime scheduledDeleteAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime createdAt = OffsetDateTime.now();

    public boolean isSuperAdmin() {
        return role == AdminRole.SUPER_ADMIN;
    }

    public boolean isOwner() {
        return role == AdminRole.OWNER;
    }

    public boolean isTelegramAccount() {
        return telegramId != null;
    }

    public boolean hasPassword() {
        return passwordHash != null;
    }

    public String resolvedDisplayName() {
        if (displayName != null && !displayName.isBlank()) return displayName;
        if (telegramName != null && !telegramName.isBlank()) return telegramName;
        return username;
    }
}