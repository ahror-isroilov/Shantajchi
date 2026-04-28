package uz.zyrak.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.MemberQuote;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.bot.repository.MemberQuoteRepository;
import uz.zyrak.group.Group;
import uz.zyrak.group.GroupLore;
import uz.zyrak.group.GroupLoreId;
import uz.zyrak.group.repository.GroupLoreRepository;
import uz.zyrak.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberKnowledgeService {

    private final MemberProfileRepository memberProfileRepository;
    private final MemberQuoteRepository   memberQuoteRepository;
    private final GroupLoreRepository     groupLoreRepository;
    private final GroupRepository         groupRepository;

    private static final int MAX_QUOTES_PER_MEMBER = 5;


    @Transactional
    public void upsertMember(Long groupId, Long userId, String name,
                             String username, String traits, String botAttitude,
                             String speechStyle, String catchphrases,
                             String jokePatterns) {
        memberProfileRepository.upsert(
                groupId, userId, name, username, traits,
                botAttitude, speechStyle, catchphrases, jokePatterns,
                OffsetDateTime.now()
        );
        log.debug("[Knowledge] Upserted profile: group={} user={} name={}", groupId, userId, name);
    }

    /**
     * Resolves a Telegram @username to a stable user_id within a group.
     * Returns null if the username has never been seen in this group.
     * Used by OwnerDirectiveService when saving user-targeted directives.
     */
    @Transactional(readOnly = true)
    public Long resolveUserIdByUsername(Long groupId, String username) {
        if (username == null || username.isBlank()) return null;
        String clean = username.startsWith("@") ? username.substring(1) : username;
        return memberProfileRepository.findByIdGroupIdAndUsername(groupId, clean)
                .map(p -> p.getId().getUserId())
                .orElse(null);
    }


    @Transactional
    public void addQuote(Long groupId, Long userId, String quote) {
        if (quote == null || quote.isBlank()) return;

        Group group = resolveGroup(groupId);
        memberQuoteRepository.save(MemberQuote.builder()
                .group(group)
                .userId(userId)
                .quote(quote)
                .build());

        memberQuoteRepository.pruneOldest(groupId, userId, MAX_QUOTES_PER_MEMBER);
        log.debug("[Knowledge] Saved quote for user={} in group={}", userId, groupId);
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


    private static final int MAX_PROFILES_IN_CONTEXT = 6;

    /**
     * Builds a member profile block filtered to active participants only.
     * Prevents prompt bloat in large groups: instead of injecting all 25+ member
     * profiles on every call, we inject only the members who appear in the recent
     * message buffer, capped at MAX_PROFILES_IN_CONTEXT.
     *
     * Falls back to most-recently-updated profiles if buffer yields fewer than the cap.
     */
    @Transactional(readOnly = true)
    public String buildMemberBlock(Long groupId) {
        return buildMemberBlockForParticipants(groupId, null);
    }

    public String buildMemberBlockForParticipants(Long groupId, Set<String> recentUsernames) {
        List<MemberProfile> all = memberProfileRepository.findByIdGroupId(groupId);
        if (all.isEmpty()) return "";

        List<MemberProfile> toRender;

        if (recentUsernames != null && !recentUsernames.isEmpty()) {
            // Priority 1: members who appeared in recent messages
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
            // No participant filter — still cap to MAX to bound prompt size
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
            if (p.getBotAttitude() != null && !p.getBotAttitude().isBlank())
                sb.append(" | Bot attitude: ").append(p.getBotAttitude());
            if (p.getSpeechStyle() != null && !p.getSpeechStyle().isBlank())
                sb.append(" | How they write: ").append(p.getSpeechStyle());
            if (p.getCatchphrases() != null && !p.getCatchphrases().isBlank())
                sb.append(" | Catchphrases: ").append(p.getCatchphrases());
            if (p.getJokePatterns() != null && !p.getJokePatterns().isBlank())
                sb.append(" | Jokes: ").append(p.getJokePatterns());

            List<MemberQuote> quotes = memberQuoteRepository
                    .findTop5ByGroupGroupIdAndUserIdOrderByRecordedAtDesc(
                            groupId, p.getId().getUserId());
            if (!quotes.isEmpty()) {
                String samples = quotes.stream()
                        .limit(3)
                        .map(q -> "\"" + q.getQuote() + "\"")
                        .collect(Collectors.joining(", "));
                sb.append(" | Examples: ").append(samples);
            }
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


    private Group resolveGroup(Long telegramGroupId) {
        return groupRepository.findByGroupId(telegramGroupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Group not found for Telegram ID: " + telegramGroupId));
    }
}