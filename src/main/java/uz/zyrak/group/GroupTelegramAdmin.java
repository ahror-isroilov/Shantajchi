package uz.zyrak.group;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "group_telegram_admins")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GroupTelegramAdmin {

    @EmbeddedId
    private GroupTelegramAdminId id;

    @Column(name = "role", nullable = false, length = 20)
    private String role;

    @Column(name = "synced_at", nullable = false)
    @Builder.Default
    private OffsetDateTime syncedAt = OffsetDateTime.now();

    public Long getGroupId() {
        return id.getGroupId();
    }

    public Long getTelegramUserId() {
        return id.getTelegramUserId();
    }

    public boolean isCreator() {
        return "creator".equals(role);
    }
}