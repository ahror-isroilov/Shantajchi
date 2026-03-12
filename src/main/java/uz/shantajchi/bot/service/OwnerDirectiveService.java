package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.OwnerDirective;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OwnerDirectiveService {
    private final OwnerDirectiveRepository directiveRepository;
    private final GroupRepository groupRepository;

    /**
     * Persists a new directive extracted from the owner's message.
     *
     * @param groupId   Telegram group ID
     * @param ownerId   Telegram user ID of the owner
     * @param rawText   original message text e.g. "stop roasting everyone"
     * @param directive normalized English directive e.g. "Do not roast any group member"
     * @param expiresAt null = permanent until revoked
     */
    @Transactional
    public void save(Long groupId, Long ownerId, String rawText,
                     String directive, OffsetDateTime expiresAt) {

        Group group = groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + groupId));

        OwnerDirective entity = OwnerDirective.builder()
                .group(group)
                .ownerId(ownerId)
                .rawText(rawText)
                .directive(directive)
                .active(true)
                .issuedAt(OffsetDateTime.now())
                .expiresAt(expiresAt)
                .build();

        directiveRepository.save(entity);
        log.info("[Directives] Saved directive for group {}: {}", groupId, directive);
    }

    /**
     * Revokes a directive when the owner cancels it.
     * e.g. owner says "ok you can roast again" ? classifier detects revocation
     * ? we find related active directives and deactivate them.
     *
     * @param groupId Telegram group ID
     * @param keyword a keyword from the directive to match against e.g. "roast"
     */
    @Transactional
    public void revokeByKeyword(Long groupId, String keyword) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());

        String lower = keyword.toLowerCase();
        active.stream()
                .filter(d -> d.getDirective().toLowerCase().contains(lower))
                .forEach(d -> {
                    d.setActive(false);
                    d.setRevokedAt(OffsetDateTime.now());
                    directiveRepository.save(d);
                    log.info("[Directives] Revoked directive id={} for group {}: {}",
                            d.getId(), groupId, d.getDirective());
                });
    }

    /**
     * Loads all currently active, non-expired directives for a group
     * and formats them as a prompt block to inject into the system context.
     * <p>
     * Returns empty string if no active directives — nothing gets injected.
     */
    @Transactional(readOnly = true)
    public String buildDirectiveBlock(Long groupId) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());

        if (active.isEmpty()) return "";

        String lines = active.stream()
                .map(d -> "- " + d.getDirective())
                .collect(Collectors.joining("\n"));

        return """
                [OWNER INSTRUCTIONS — follow these above all else, they override your default behavior]
                %s
                [END OWNER INSTRUCTIONS]
                """.formatted(lines);
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireOldDirectives() {
        int count = directiveRepository.expireOldDirectives(OffsetDateTime.now());
        if (count > 0) {
            log.info("[Directives] Expired {} timed-out directives", count);
        }
    }
}
