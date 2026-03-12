package uz.shantajchi.group;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.group.repository.GroupConfigRepository;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupService {
    private final GroupRepository groupRepository;
    private final GroupConfigRepository groupConfigRepository;
    private final BotMoodRepository botMoodRepository;

    /**
     * Bot was added to a group. Registers it if new, reactivates if returning.
     * Also creates default group_config and bot_mood rows.
     *
     * @param chat     the Telegram Chat object from the update
     * @param addedBy  user ID of whoever added the bot
     */
    @Transactional
    public void onBotAdded(Chat chat, Long addedBy) {
        Long groupId = chat.getId();
        String title = chat.getTitle();

        Optional<Group> existing = groupRepository.findById(groupId);

        if (existing.isPresent()) {
            Group group = existing.get();
            group.setActive(true);
            group.setTitle(title);
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.save(group);
            log.info("[GroupService] Reactivated group {} ({})", groupId, title);
            return;
        }

        // Guard against duplicate concurrent inserts (Telegram fires myChatMember twice)
        try {
            Group group = Group.builder()
                    .groupId(groupId)
                    .ownerId(addedBy)
                    .title(title)
                    .language("uz")
                    .active(true)
                    .addedAt(OffsetDateTime.now())
                    .lastActiveAt(OffsetDateTime.now())
                    .build();
            groupRepository.saveAndFlush(group);

            GroupConfig config = GroupConfig.builder()
                    .groupId(groupId)
                    .group(group)
                    .botName("Shantajchi")
                    .baseMood("neutral")
                    .responseRate((short) 50)
                    .build();
            groupConfigRepository.saveAndFlush(config);

            BotMood mood = BotMood.builder()
                    .groupId(groupId)
                    .group(group)
                    .mood("neutral")
                    .energy((short) 60)
                    .reason("Just joined the group.")
                    .updatedAt(OffsetDateTime.now())
                    .build();
            botMoodRepository.save(mood);

            log.info("[GroupService] Registered new group {} ({}), owner={}", groupId, title, addedBy);

        } catch (DataIntegrityViolationException e) {
            // Second concurrent request lost the race — group already inserted, safe to ignore
            log.warn("[GroupService] Duplicate insert for group {} ignored (concurrent myChatMember events)", groupId);
        }
    }

    /**
     * Bot was removed or banned from a group. Marks it inactive ? data is kept.
     */
    @Transactional
    public void onBotRemoved(Long groupId) {
        groupRepository.findById(groupId).ifPresent(group -> {
            group.setActive(false);
            groupRepository.save(group);
            log.info("[GroupService] Deactivated group {}", groupId);
        });
    }

    /**
     * Returns true if this group is registered and active.
     * Used by TelegramUpdateListener to gate all message processing.
     */
    @Transactional(readOnly = true)
    public boolean isActiveGroup(Long groupId) {
        return groupRepository.findByGroupIdAndActiveTrue(groupId).isPresent();
    }

    /**
     * Bumps last_active_at timestamp. Call on every processed message.
     */
    @Transactional
    public void touchLastActive(Long groupId) {
        groupRepository.findById(groupId).ifPresent(group -> {
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.save(group);
        });
    }

    /**
     * Returns the owner ID for a group. Used by OwnerIntentClassifier
     * to determine whether the sender is the group owner.
     */
    @Transactional(readOnly = true)
    public Optional<Long> getOwnerId(Long groupId) {
        return groupRepository.findById(groupId).map(Group::getOwnerId);
    }

    /**
     * Returns all currently active group IDs from DB.
     * Used by BotScheduler to iterate groups without hardcoded config.
     */
    @Transactional(readOnly = true)
    public List<Long> getActiveGroupIds() {
        return groupRepository.findAllByActiveTrue()
                .stream()
                .map(Group::getGroupId)
                .toList();
    }
}