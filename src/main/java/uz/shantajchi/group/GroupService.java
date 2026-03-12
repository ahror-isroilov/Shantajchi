package uz.shantajchi.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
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

        try {
            insertNewGroup(chat, addedBy);
        } catch (DataIntegrityViolationException e) {
            // Second concurrent myChatMember event lost the race — safe to ignore
            log.warn("[GroupService] Duplicate insert for group {} ignored (concurrent myChatMember events)", groupId);
        }
    }

    /**
     * Runs in its own transaction so that a DataIntegrityViolationException
     * (duplicate concurrent insert) doesn't poison the outer transaction.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void insertNewGroup(Chat chat, Long addedBy) {
        Long groupId = chat.getId();
        String title = chat.getTitle();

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
                .group(group)
                .botName("Shantajchi")
                .baseMood("neutral")
                .responseRate((short) 50)
                .build();
        groupConfigRepository.saveAndFlush(config);

        BotMood mood = BotMood.builder()
                .group(group)
                .mood("neutral")
                .energy((short) 60)
                .reason("Just joined the group.")
                .updatedAt(OffsetDateTime.now())
                .build();
        botMoodRepository.save(mood);

        log.info("[GroupService] Registered new group {} ({}), owner={}", groupId, title, addedBy);
    }

    @Transactional
    public void onBotRemoved(Long groupId) {
        groupRepository.findById(groupId).ifPresent(group -> {
            group.setActive(false);
            groupRepository.save(group);
            log.info("[GroupService] Deactivated group {}", groupId);
        });
    }

    @Transactional(readOnly = true)
    public boolean isActiveGroup(Long groupId) {
        return groupRepository.findByGroupIdAndActiveTrue(groupId).isPresent();
    }

    @Transactional
    public void touchLastActive(Long groupId) {
        groupRepository.findById(groupId).ifPresent(group -> {
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.save(group);
        });
    }

    @Transactional(readOnly = true)
    public Optional<Long> getOwnerId(Long groupId) {
        return groupRepository.findById(groupId).map(Group::getOwnerId);
    }

    @Transactional(readOnly = true)
    public List<Long> getActiveGroupIds() {
        return groupRepository.findAllByActiveTrue()
                .stream()
                .map(Group::getGroupId)
                .toList();
    }
}