package uz.zyrak.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatAdministrators;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.group.repository.GroupTelegramAdminRepository;

import java.time.OffsetDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupAdminSyncService {

    private final GroupTelegramAdminRepository adminRepo;

    /**
     * Full sync — fetches the current admin list from Telegram and replaces all rows
     * for this group. Called when the bot is added to a group.
     *
     * @return the list of ChatMember objects fetched, so callers can reuse them
     *         (e.g. to find the creator) without a second API call.
     */
    @Transactional
    public List<ChatMember> syncAdmins(Long groupId, TelegramClient client) {
        List<ChatMember> admins;
        try {
            admins = client.execute(
                    GetChatAdministrators.builder()
                            .chatId(String.valueOf(groupId))
                            .build());
        } catch (Exception e) {
            log.warn("[AdminSync] getChatAdministrators failed for group={}: {}", groupId, e.getMessage());
            return List.of();
        }

        adminRepo.deleteByGroupId(groupId);

        List<GroupTelegramAdmin> toSave = new java.util.ArrayList<>();
        for (ChatMember member : admins) {
            String status = member.getStatus();
            if (!"creator".equals(status) && !"administrator".equals(status)) continue;
            if (Boolean.TRUE.equals(member.getUser().getIsBot())) continue;

            Long telegramUserId = member.getUser().getId();
            toSave.add(GroupTelegramAdmin.builder()
                    .id(new GroupTelegramAdminId(groupId, telegramUserId))
                    .role(status)
                    .syncedAt(OffsetDateTime.now())
                    .build());
        }

        if (!toSave.isEmpty()) {
            adminRepo.saveAll(toSave);
        }

        log.info("[AdminSync] Synced {} admins for group={}", toSave.size(), groupId);
        return admins;
    }

    /**
     * Partial sync — called on a chat_member update when a user is promoted to admin.
     */
    @Transactional
    public void onAdminPromoted(Long groupId, Long telegramUserId, String role) {
        if (!"creator".equals(role) && !"administrator".equals(role)) return;

        GroupTelegramAdmin row = adminRepo
                .findById(new GroupTelegramAdminId(groupId, telegramUserId))
                .orElse(GroupTelegramAdmin.builder()
                        .id(new GroupTelegramAdminId(groupId, telegramUserId))
                        .build());
        row.setRole(role);
        row.setSyncedAt(OffsetDateTime.now());
        adminRepo.save(row);
        log.info("[AdminSync] Promoted telegramUserId={} as {} in group={}", telegramUserId, role, groupId);
    }

    /**
     * Partial sync — called on a chat_member update when a user loses admin status.
     */
    @Transactional
    public void onAdminDemoted(Long groupId, Long telegramUserId) {
        adminRepo.deleteByGroupIdAndTelegramUserId(groupId, telegramUserId);
        log.info("[AdminSync] Demoted telegramUserId={} in group={}", telegramUserId, groupId);
    }
}