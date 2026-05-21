package uz.zyrak.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.group.GroupLore;
import uz.zyrak.group.GroupLoreId;
import uz.zyrak.group.repository.GroupLoreRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberKnowledgeService {

    private final MemberProfileRepository memberProfileRepository;
    private final GroupLoreRepository groupLoreRepository;

    private static final int MAX_PROFILES_IN_CONTEXT = 6;

    @Transactional
    public void upsertMember(Long groupId, Long userId, String name,
                             String username, String traits) {
        memberProfileRepository.upsert(
                groupId, userId, name, username, traits,
                OffsetDateTime.now()
        );
        log.debug("[Knowledge] Upserted profile: group={} user={} name={}", groupId, userId, name);
    }

    @Transactional
    public void removeMember(Long groupId, Long userId) {
        memberProfileRepository.deleteByGroupAndUser(groupId, userId);
        log.debug("[Knowledge] Removed profile: group={} user={}", groupId, userId);
    }

    @Transactional(readOnly = true)
    public Long resolveUserIdByUsername(Long groupId, String username) {
        if (username == null || username.isBlank()) return null;
        String clean = username.startsWith("@") ? username.substring(1) : username;
        return memberProfileRepository.findByIdGroupIdAndUsername(groupId, clean)
                .map(p -> p.getId().getUserId())
                .orElse(null);
    }

    @Transactional
    public void upsertLore(Long groupId, String key, String summary, String type) {
        GroupLoreId id = new GroupLoreId(groupId, key);
        GroupLore lore = groupLoreRepository.findById(id)
                .orElseGet(() -> GroupLore.builder()
                        .id(id)
                        .build());

        lore.setSummary(summary);
        if (type != null && !type.isBlank()) lore.setType(type);
        lore.setLastUpdated(OffsetDateTime.now());
        groupLoreRepository.save(lore);
        log.debug("[Knowledge] Upserted lore: group={} key={} type={}", groupId, key, type);
    }

    @Transactional(readOnly = true)
    public String buildMemberBlock(Long groupId) {
        return buildMemberBlockForParticipants(groupId, null);
    }

    public String buildMemberBlockForParticipants(Long groupId, Set<String> recentUsernames) {
        List<MemberProfile> all = memberProfileRepository.findByIdGroupId(groupId);
        if (all.isEmpty()) return "";

        List<MemberProfile> toRender;

        if (recentUsernames != null && !recentUsernames.isEmpty()) {
            List<MemberProfile> active = all.stream()
                    .filter(p -> p.getUsername() != null
                            && recentUsernames.contains(p.getUsername().toLowerCase()))
                    .limit(MAX_PROFILES_IN_CONTEXT)
                    .toList();

            if (active.size() < MAX_PROFILES_IN_CONTEXT) {
                Set<Long> activeIds = active.stream()
                        .map(p -> p.getId().getUserId())
                        .collect(java.util.stream.Collectors.toSet());
                List<MemberProfile> extras = all.stream()
                        .filter(p -> !activeIds.contains(p.getId().getUserId()))
                        .sorted((a, b) -> {
                            if (a.getLastUpdated() == null) return 1;
                            if (b.getLastUpdated() == null) return -1;
                            return b.getLastUpdated().compareTo(a.getLastUpdated());
                        })
                        .limit(MAX_PROFILES_IN_CONTEXT - active.size())
                        .toList();
                List<MemberProfile> combined = new java.util.ArrayList<>(active);
                combined.addAll(extras);
                toRender = combined;
            } else {
                toRender = active;
            }
        } else {
            toRender = all.size() <= MAX_PROFILES_IN_CONTEXT ? all
                    : all.stream()
                      .sorted((a, b) -> {
                          if (a.getLastUpdated() == null) return 1;
                          if (b.getLastUpdated() == null) return -1;
                          return b.getLastUpdated().compareTo(a.getLastUpdated());
                      })
                      .limit(MAX_PROFILES_IN_CONTEXT)
                      .toList();
        }

        StringBuilder sb = new StringBuilder("[GROUP MEMBERS — use this to personalise responses]\n");
        for (MemberProfile p : toRender) {
            sb.append("- ").append(p.getName());
            if (p.getTraits() != null && !p.getTraits().isBlank())
                sb.append(": ").append(p.getTraits());
            sb.append("\n");
        }
        sb.append("[END GROUP MEMBERS]");
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public String buildLoreBlock(Long groupId) {
        List<GroupLore> lore = groupLoreRepository.findByIdGroupId(groupId);
        if (lore.isEmpty()) return "";

        StringBuilder sb = new StringBuilder(
                "[GROUP LORE — shared history and running jokes, use naturally]\n");

        lore.stream()
                .collect(Collectors.groupingBy(
                        l -> l.getType() != null ? l.getType() : "INSIDE_JOKE"))
                .forEach((type, entries) -> {
                    String label = switch (type) {
                        case "INSIDE_JOKE"     -> "Inside jokes";
                        case "RECURRING_DRAMA" -> "Ongoing drama";
                        case "CATCHPHRASE"     -> "Group catchphrases";
                        case "GROUP_DYNAMIC"   -> "Group dynamics";
                        default                -> "Other";
                    };
                    sb.append(label).append(":\n");
                    entries.forEach(e ->
                            sb.append("  - ").append(e.getId().getKey())
                                    .append(": ").append(e.getSummary()).append("\n"));
                });

        sb.append("[END GROUP LORE]");
        return sb.toString();
    }

    public record KnowledgeContext(String memberBlock, String loreBlock) {
        public boolean isEmpty() {
            return memberBlock.isBlank() && loreBlock.isBlank();
        }
    }

    @Transactional(readOnly = true)
    public KnowledgeContext buildKnowledgeContext(Long groupId) {
        return new KnowledgeContext(buildMemberBlock(groupId), buildLoreBlock(groupId));
    }

    @Transactional(readOnly = true)
    public KnowledgeContext buildKnowledgeContextForParticipants(Long groupId, Set<String> recentUsernames) {
        return new KnowledgeContext(
                buildMemberBlockForParticipants(groupId, recentUsernames),
                buildLoreBlock(groupId)
        );
    }
}
