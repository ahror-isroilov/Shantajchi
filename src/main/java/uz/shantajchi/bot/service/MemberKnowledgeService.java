package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.MemberProfile;
import uz.shantajchi.bot.MemberProfileId;
import uz.shantajchi.bot.repository.MemberProfileRepository;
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

    /**
     * Returns all known member profiles for a group, formatted as a
     * prompt injection block for ContextAssemblyService.
     * <p>
     * Example output:
     * [GROUP MEMBERS]
     * - Ahror (owner): perfectionist, gets annoyed by sloppy arguments.
     * Bot attitude: respectful but doesn't hold back.
     * - Asadbek: loud, always confident even when wrong. Bot attitude: favorite target.
     * [END GROUP MEMBERS]
     */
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

    /**
     * Upserts a member profile. Called by KnowledgeUpdateService after
     * each async Gemini evaluation.
     */
    @Transactional
    public void upsertMember(Long groupId, Long userId, String name,
                             String traits, String botAttitude) {
        MemberProfileId id = new MemberProfileId(groupId, userId);
        MemberProfile profile = memberProfileRepository.findById(id)
                .orElseGet(() -> MemberProfile.builder()
                        .group(groupRepository.getReferenceById(groupId))
                        .id(id)
                        .build());

        profile.setName(name);
        if (traits != null && !traits.isBlank()) profile.setTraits(traits);
        if (botAttitude != null && !botAttitude.isBlank()) profile.setBotAttitude(botAttitude);
        profile.setLastUpdated(OffsetDateTime.now());

        memberProfileRepository.save(profile);
        log.debug("[Knowledge] Upserted member profile: group={} user={} name={}", groupId, userId, name);
    }

    /**
     * Returns all group lore entries formatted as a prompt injection block.
     * <p>
     * Example output:
     * [GROUP LORE — shared history and running jokes]
     * - inside_joke: "qovoqbosh" is what they call anyone who loses an argument.
     * - drama: Asadbek and Matjon had a fight about CS2 ranks that lasted 3 days.
     * [END GROUP LORE]
     */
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

    /**
     * Upserts a lore entry. Key examples: "inside_joke", "drama", "recurring_topic".
     * Called by KnowledgeUpdateService.
     */
    @Transactional
    public void upsertLore(Long groupId, String key, String summary) {
        GroupLoreId id = new GroupLoreId(groupId, key);
        GroupLore lore = groupLoreRepository.findById(id)
                .orElseGet(() -> GroupLore.builder()
                        .group(groupRepository.getReferenceById(groupId))
                        .id(id).build());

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
