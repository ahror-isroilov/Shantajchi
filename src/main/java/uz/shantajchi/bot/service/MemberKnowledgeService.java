package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.MemberProfile;
import uz.shantajchi.bot.MemberProfileId;
import uz.shantajchi.bot.repository.MemberProfileRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.GroupLore;
import uz.shantajchi.group.GroupLoreId;
import uz.shantajchi.group.repository.GroupLoreRepository;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberKnowledgeService {
    private final MemberProfileRepository memberProfileRepository;
    private final GroupLoreRepository groupLoreRepository;
    private final GroupRepository groupRepository;

    @Transactional(readOnly = true)
    public String buildMemberBlock(Long groupId) {
        List<MemberProfile> profiles = memberProfileRepository.findByIdGroupId(groupId);
        if (profiles.isEmpty()) return "";

        String lines = profiles.stream()
                .map(p -> {
                    String attitude = (p.getBotAttitude() != null && !p.getBotAttitude().isBlank())
                            ? " Bot attitude: " + p.getBotAttitude() + "."
                            : "";
                    String traits = (p.getTraits() != null && !p.getTraits().isBlank())
                            ? ": " + p.getTraits()
                            : "";
                    return "- " + p.getName() + traits + attitude;
                })
                .collect(Collectors.joining("\n"));

        return """
                [GROUP MEMBERS — use this to personalise responses]
                %s
                [END GROUP MEMBERS]
                """.formatted(lines);
    }

    @Transactional
    public void upsertMember(Long groupId, Long userId, String name,
                             String traits, String botAttitude) {
        // Look up by Telegram group_id (not surrogate id)
        Group group = groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + groupId));

        MemberProfileId id = new MemberProfileId(group.getId(), userId);
        MemberProfile profile = memberProfileRepository.findById(id)
                .orElseGet(() -> {
                    MemberProfile p = new MemberProfile();
                    p.setId(id);
                    p.setGroup(group);
                    p.setBotAttitude("neutral");
                    p.setLastUpdated(OffsetDateTime.now());
                    return p;
                });

        profile.setName(name);
        if (traits != null && !traits.isBlank()) profile.setTraits(traits);
        if (botAttitude != null && !botAttitude.isBlank()) profile.setBotAttitude(botAttitude);
        profile.setLastUpdated(OffsetDateTime.now());

        memberProfileRepository.save(profile);
        log.debug("[Knowledge] Upserted member profile: group={} user={} name={}", groupId, userId, name);
    }

    @Transactional(readOnly = true)
    public String buildLoreBlock(Long groupId) {
        List<GroupLore> lore = groupLoreRepository.findByIdGroupId(groupId);
        if (lore.isEmpty()) return "";

        String lines = lore.stream()
                .map(l -> "- " + l.getId().getKey() + ": " + l.getSummary())
                .collect(Collectors.joining("\n"));

        return """
                [GROUP LORE — shared history and running jokes, use naturally]
                %s
                [END GROUP LORE]
                """.formatted(lines);
    }

    @Transactional
    public void upsertLore(Long groupId, String key, String summary) {
        Group group = groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + groupId));

        GroupLoreId id = new GroupLoreId(group.getId(), key);
        GroupLore lore = groupLoreRepository.findById(id)
                .orElseGet(() -> {
                    GroupLore l = new GroupLore();
                    l.setId(id);
                    l.setGroup(group);
                    l.setLastUpdated(OffsetDateTime.now());
                    return l;
                });

        lore.setSummary(summary);
        lore.setLastUpdated(OffsetDateTime.now());

        groupLoreRepository.save(lore);
        log.debug("[Knowledge] Upserted lore: group={} key={}", groupId, key);
    }

    public record KnowledgeContext(String memberBlock, String loreBlock) {
        public boolean isEmpty() {
            return memberBlock.isBlank() && loreBlock.isBlank();
        }
    }

    @Transactional(readOnly = true)
    public KnowledgeContext buildKnowledgeContext(Long groupId) {
        return new KnowledgeContext(
                buildMemberBlock(groupId),
                buildLoreBlock(groupId)
        );
    }
}