package uz.shantajchi.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatAdministrators;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.group.repository.GroupConfigRepository;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupService {

    private final GroupRepository groupRepository;
    private final GroupConfigRepository groupConfigRepository;
    private final BotMoodRepository botMoodRepository;
    private final TelegramClient telegramClient;

    @Transactional
    public void onBotAdded(Chat chat, Long addedBy) {
        Long groupId = chat.getId();
        String title = chat.getTitle();

        Long ownerId = resolveGroupCreator(groupId, addedBy);

        Optional<Group> existing = groupRepository.findByGroupId(groupId);

        if (existing.isPresent()) {
            Group group = existing.get();
            group.setActive(false);
            group.setTitle(title);
            group.setOwnerId(ownerId); // update owner in case it changed
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.saveAndFlush(group);
            log.info("[GroupService] Reactivated group {} ({}) owner={}", groupId, title, ownerId);
            return;
        }

        Group group = Group.builder()
                .groupId(groupId)
                .ownerId(ownerId)
                .title(title)
                .language("uz")
                .active(false)
                .addedAt(OffsetDateTime.now())
                .lastActiveAt(OffsetDateTime.now())
                .build();
        groupRepository.saveAndFlush(group);

        GroupConfig config = GroupConfig.builder()
                .group(group)
                .botName("Shantajchi")
                .baseMood("neutral")
                .responseRate((short) 50)
                .build();
        groupConfigRepository.saveAndFlush(config);

        BotMood mood = BotMood.builder()
                .groupId(groupId)
                .mood("neutral")
                .energy((short) 60)
                .reason("Just joined the group.")
                .build();
        botMoodRepository.save(mood);

        log.info("[GroupService] Registered new group {} ({}) owner={}", groupId, title, ownerId);
    }

    @Transactional
    public void onBotRemoved(Long groupId) {
        groupRepository.findByGroupId(groupId).ifPresent(group -> {
            group.setActive(false);
            groupRepository.saveAndFlush(group);
            log.info("[GroupService] Deactivated group {}", groupId);
        });
    }

    @Transactional(readOnly = true)
    public boolean isActiveGroup(Long groupId) {
        return groupRepository.findByGroupIdAndActiveTrue(groupId).isPresent();
    }

    @Transactional
    public void touchLastActive(Long groupId) {
        groupRepository.findByGroupId(groupId).ifPresent(group -> {
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.saveAndFlush(group);
        });
    }

    @Transactional(readOnly = true)
    public Optional<Long> getOwnerId(Long groupId) {
        return groupRepository.findByGroupId(groupId).map(Group::getOwnerId);
    }

    @Transactional(readOnly = true)
    public List<Long> getActiveGroupIds() {
        return groupRepository.findAllByActiveTrue()
                .stream()
                .map(Group::getGroupId)
                .toList();
    }

    /**
     * Calls getChatAdministrators and returns the user ID of the member
     * with status="creator". Falls back to addedBy if the API call fails
     * (e.g. bot isn't admin yet, or it's a private group with hidden admins).
     */
    private Long resolveGroupCreator(Long groupId, Long fallback) {
        try {
            List<ChatMember> admins = telegramClient.execute(
                    GetChatAdministrators.builder()
                            .chatId(String.valueOf(groupId))
                            .build()
            );

            return admins.stream()
                    .filter(m -> "creator".equals(m.getStatus()))
                    .map(m -> m.getUser().getId())
                    .findFirst()
                    .orElse(fallback);

        } catch (Exception e) {
            log.warn("[GroupService] Could not resolve group creator for {}: {} — using addedBy={}",
                    groupId, e.getMessage(), fallback);
            return fallback;
        }
    }
}