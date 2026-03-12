package uz.shantajchi.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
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

        int inserted = groupRepository.insertIfAbsent(groupId, addedBy, title);

        if (inserted == 0) {
            groupRepository.reactivate(groupId, title);
            log.info("[GroupService] Reactivated group {} ({})", groupId, title);
        } else {
            groupConfigRepository.insertIfAbsent(groupId);
            botMoodRepository.insertIfAbsent(groupId);
            log.info("[GroupService] Registered new group {} ({}), owner={}", groupId, title, addedBy);
        }
    }

    @Transactional
    public void onBotRemoved(Long groupId) {
        groupRepository.findByGroupId(groupId).ifPresent(group -> {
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
        groupRepository.findByGroupId(groupId).ifPresent(group -> {
            group.setLastActiveAt(OffsetDateTime.now());
            groupRepository.save(group);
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
}