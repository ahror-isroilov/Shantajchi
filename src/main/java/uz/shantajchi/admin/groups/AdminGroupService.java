package uz.shantajchi.admin.groups;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.auth.dto.AdminDtos;
import uz.shantajchi.bot.BotMood;
import uz.shantajchi.bot.MemberProfile;
import uz.shantajchi.bot.repository.BotMoodRepository;
import uz.shantajchi.bot.repository.MemberProfileRepository;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.GroupConfig;
import uz.shantajchi.group.repository.GroupConfigRepository;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminGroupService {

    private final GroupRepository groupRepository;
    private final GroupConfigRepository groupConfigRepository;
    private final BotMoodRepository botMoodRepository;
    private final OwnerDirectiveRepository ownerDirectiveRepository;
    private final MemberProfileRepository memberProfileRepository;

    @Transactional(readOnly = true)
    public Page<AdminDtos.GroupSummaryDto> listGroups(AdminUserDetails principal, Integer page, Integer size) {
        PageRequest pageable = PageRequest.of(page, size);
        OffsetDateTime now = OffsetDateTime.now();

        Page<AdminDtos.GroupSummaryDto> dtoPage = principal.isSuperAdmin()
                ? groupRepository.findAllGroupSummaries(now, pageable)
                : groupRepository.findGroupSummariesByOwnerId(principal.getOwnerId(), now, pageable);

        return dtoPage.map(dto -> {
            if (dto.currentMood() == null) {
                BotMood defaultMood = defaultMood(dto.groupId());
                return new AdminDtos.GroupSummaryDto(
                        dto.groupId(), dto.title(), dto.active(), dto.memberCount(),
                        defaultMood.getMood(), defaultMood.getEnergy(),
                        dto.activeDirectives(), dto.lastActiveAt()
                );
            }
            return dto;
        });
    }

    @Transactional(readOnly = true)
    public AdminDtos.GroupDetailDto getDetail(Long groupId, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> defaultConfig(group));

        BotMood mood = botMoodRepository
                .findByGroupId(groupId)
                .orElseGet(() -> defaultMood(groupId));

        return new AdminDtos.GroupDetailDto(
                group.getGroupId(),
                group.getTitle(),
                group.getOwnerId(),
                group.getLanguage(),
                group.getActive(),
                group.getAddedAt(),
                group.getLastActiveAt(),
                toConfigDto(config),
                toMoodDto(mood)
        );
    }

    @Transactional
    public AdminDtos.GroupSummaryDto setStatus(Long groupId, boolean active, AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        group.setActive(active);
        groupRepository.save(group);

        log.info("[AdminGroup] group={} active={} by={}", groupId, active, principal.getUsername());
        return toSummary(group);
    }

    @Transactional(readOnly = true)
    public AdminDtos.GroupConfigDto getConfig(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> defaultConfig(requireGroup(groupId)));
        return toConfigDto(config);
    }

    @Transactional
    public AdminDtos.GroupConfigDto updateConfig(Long groupId,
                                                 AdminDtos.UpdateGroupConfigRequest req,
                                                 AdminUserDetails principal) {
        Group group = requireGroup(groupId);
        assertAccess(principal, group);

        GroupConfig config = groupConfigRepository
                .findByGroupGroupId(groupId)
                .orElseGet(() -> GroupConfig.builder().group(group).build());

        if (req.baseMood() != null && !req.baseMood().isBlank())
            config.setBaseMood(req.baseMood());
        if (req.responseRate() != null)
            config.setResponseRate(req.responseRate().shortValue());
        // customPrompt can be set to blank to clear it
        if (req.customPrompt() != null)
            config.setCustomPrompt(req.customPrompt().isBlank() ? null : req.customPrompt());

        groupConfigRepository.save(config);
        log.info("[AdminGroup] Config updated for group={} by={}", groupId, principal.getUsername());
        return toConfigDto(config);
    }

    @Transactional(readOnly = true)
    public AdminDtos.BotMoodDto getMood(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        BotMood mood = botMoodRepository
                .findByGroupId(groupId)
                .orElseGet(() -> defaultMood(groupId));
        return toMoodDto(mood);
    }

    @Transactional(readOnly = true)
    public List<AdminDtos.DirectiveSummaryDto> getDirectives(Long groupId, AdminUserDetails principal) {
        assertAccess(principal, requireGroup(groupId));
        return ownerDirectiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now())
                .stream()
                .map(d -> new AdminDtos.DirectiveSummaryDto(
                        d.getId(),
                        d.getDirective(),
                        d.getRawText(),
                        d.getActive(),
                        d.getIssuedAt(),
                        d.getExpiresAt(),
                        d.getRevokedAt()
                ))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Page<AdminDtos.MemberProfileDto> getMembers(Long groupId, AdminUserDetails principal, Integer page, Integer size) {
        assertAccess(principal, requireGroup(groupId));
        Page<MemberProfile> profiles = memberProfileRepository.findByIdGroupId(groupId, PageRequest.of(page, size));
        return profiles.map(p -> new AdminDtos.MemberProfileDto(
                p.getId().getUserId(),
                p.getName(),
                p.getTraits(),
                p.getBotAttitude(),
                p.getSpeechStyle(),
                p.getCatchphrases(),
                p.getJokePatterns(),
                p.getLastUpdated() != null ? p.getLastUpdated() : null
        ));
    }

    private void assertAccess(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return;
        if (!principal.getOwnerId().equals(group.getOwnerId())) {
            throw new AccessDeniedException(
                    "You do not have access to group: " + group.getGroupId());
        }
    }

    private boolean canAccess(AdminUserDetails principal, Group group) {
        if (principal.isSuperAdmin()) return true;
        return principal.getOwnerId().equals(group.getOwnerId());
    }

    private AdminDtos.GroupSummaryDto toSummary(Group group) {
        BotMood mood = botMoodRepository
                .findByGroupId(group.getGroupId())
                .orElseGet(() -> defaultMood(group.getGroupId()));

        int activeDirectives = ownerDirectiveRepository
                .findActiveByGroupId(group.getGroupId(), OffsetDateTime.now())
                .size();

        int memberCount = memberProfileRepository
                .findByIdGroupId(group.getGroupId())
                .size();

        return new AdminDtos.GroupSummaryDto(
                group.getGroupId(),
                group.getTitle(),
                group.getActive(),
                memberCount,
                mood.getMood(),
                mood.getEnergy(),
                activeDirectives,
                group.getLastActiveAt()
        );
    }

    private AdminDtos.GroupConfigDto toConfigDto(GroupConfig c) {
        return new AdminDtos.GroupConfigDto(
                c.getBotName(),
                c.getBaseMood(),
                c.getResponseRate(),
                c.getCustomPrompt()
        );
    }

    private AdminDtos.BotMoodDto toMoodDto(BotMood m) {
        return new AdminDtos.BotMoodDto(m.getMood(), m.getEnergy(), m.getReason(), m.getUpdatedAt());
    }

    private Group requireGroup(Long groupId) {
        return groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Group not found for ID: " + groupId));
    }

    private GroupConfig defaultConfig(Group group) {
        return GroupConfig.builder()
                .group(group)
                .botName("Shantajchi")
                .baseMood("neutral")
                .responseRate((short) 50)
                .build();
    }

    private BotMood defaultMood(Long groupId) {
        BotMood m = new BotMood();
        m.setGroupId(groupId);
        m.setMood("neutral");
        m.setEnergy((short) 60);
        m.setUpdatedAt(OffsetDateTime.now());
        return m;
    }
}
