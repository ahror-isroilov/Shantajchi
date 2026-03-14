package uz.shantajchi.bot.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.MemberProfile;
import uz.shantajchi.bot.MemberProfileId;
import uz.shantajchi.bot.MemberQuote;
import uz.shantajchi.bot.repository.MemberProfileRepository;
import uz.shantajchi.bot.repository.MemberQuoteRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.GroupLore;
import uz.shantajchi.group.GroupLoreId;
import uz.shantajchi.group.repository.GroupLoreRepository;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberKnowledgeService {

    private final MemberProfileRepository memberProfileRepository;
    private final MemberQuoteRepository memberQuoteRepository;
    private final GroupLoreRepository groupLoreRepository;
    private final GroupRepository         groupRepository;

    private static final int MAX_QUOTES_PER_MEMBER = 5;

    /**
     * Resolves a Group entity by Telegram chat ID (groups.group_id).
     * Never use groupRepository.getReferenceById() with the Telegram chat ID —
     * that looks up by groups.id (the BIGSERIAL surrogate) and will write the
     * wrong value into every FK column.
     */
    private Group resolveGroup(Long telegramGroupId) {
        return groupRepository.findByGroupId(telegramGroupId)
                .orElseThrow(() -> new NoSuchElementException(
                        "Group not found for Telegram ID: " + telegramGroupId));
    }


    /**
     * Creates or updates a member profile. All style fields are optional —
     * pass null to leave an existing value unchanged.
     */
    @Transactional
    public void upsertMember(Long groupId, Long userId, String name,
                             String traits, String botAttitude,
                             String speechStyle, String catchphrases,
                             String jokePatterns) {
        MemberProfileId id = new MemberProfileId(groupId, userId);
        MemberProfile profile = memberProfileRepository.findById(id)
                .orElseGet(() -> MemberProfile.builder()
                        .group(resolveGroup(groupId))
                        .id(id)
                        .build());

        if (name        != null && !name.isBlank())        profile.setName(name);
        if (traits      != null && !traits.isBlank())      profile.setTraits(traits);
        if (botAttitude != null && !botAttitude.isBlank()) profile.setBotAttitude(botAttitude);
        if (speechStyle != null && !speechStyle.isBlank()) profile.setSpeechStyle(speechStyle);
        if (catchphrases!= null && !catchphrases.isBlank()) profile.setCatchphrases(catchphrases);
        if (jokePatterns!= null && !jokePatterns.isBlank()) profile.setJokePatterns(jokePatterns);
        profile.setLastUpdated(OffsetDateTime.now());

        memberProfileRepository.save(profile);
        log.debug("[Knowledge] Upserted profile: group={} user={} name={}", groupId, userId, name);
    }

    // ── Quote management ──────────────────────────────────────────────────────

    /**
     * Saves a verbatim quote sample and prunes to MAX_QUOTES_PER_MEMBER.
     * Only called by KnowledgeUpdateService with genuinely characteristic quotes.
     */
    @Transactional
    public void addQuote(Long groupId, Long userId, String quote) {
        if (quote == null || quote.isBlank()) return;

        Group group = resolveGroup(groupId);
        memberQuoteRepository.save(MemberQuote.builder()
                .group(group)
                .userId(userId)
                .quote(quote)
                .build());

        // Keep only the newest MAX_QUOTES_PER_MEMBER
        memberQuoteRepository.pruneOldest(groupId, userId, MAX_QUOTES_PER_MEMBER);
        log.debug("[Knowledge] Saved quote for user={} in group={}", userId, groupId);
    }

    // ── Lore upsert ───────────────────────────────────────────────────────────

    @Transactional
    public void upsertLore(Long groupId, String key, String summary, String type) {
        GroupLoreId id = new GroupLoreId(groupId, key);
        GroupLore lore = groupLoreRepository.findById(id)
                .orElseGet(() -> GroupLore.builder()
                        .group(resolveGroup(groupId))
                        .id(id).build());

        lore.setSummary(summary);
        if (type != null && !type.isBlank()) lore.setType(type);
        lore.setLastUpdated(OffsetDateTime.now());
        groupLoreRepository.save(lore);
        log.debug("[Knowledge] Upserted lore: group={} key={} type={}", groupId, key, type);
    }

    // ── Context block builders ────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public String buildMemberBlock(Long groupId) {
        List<MemberProfile> profiles = memberProfileRepository.findByIdGroupId(groupId);
        if (profiles.isEmpty()) return "";

        StringBuilder sb = new StringBuilder("[GROUP MEMBERS — use this to personalise responses]\n");

        for (MemberProfile p : profiles) {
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

            // Append up to 3 verbatim quote samples if available
            List<MemberQuote> quotes = memberQuoteRepository
                    .findTop5ByGroupGroupIdAndUserIdOrderByRecordedAtDesc(groupId, p.getId().getUserId());
            if (!quotes.isEmpty()) {
                String samples = quotes.stream()
                        .limit(3)
                        .map(q -> "\"" + q.getQuote() + "\"")
                        .collect(Collectors.joining(", "));
                sb.append(" | Examples of how they actually write: ").append(samples);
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

        // Group by type so context reads more naturally
        StringBuilder sb = new StringBuilder(
                "[GROUP LORE — shared history and running jokes, use naturally]\n");

        lore.stream()
                .collect(Collectors.groupingBy(
                        l -> l.getType() != null ? l.getType() : "INSIDE_JOKE"))
                .forEach((type, entries) -> {
                    String label = switch (type) {
                        case "INSIDE_JOKE"      -> "Inside jokes";
                        case "RECURRING_DRAMA"  -> "Ongoing drama";
                        case "CATCHPHRASE"      -> "Group catchphrases";
                        case "GROUP_DYNAMIC"    -> "Group dynamics";
                        default                 -> "Other";
                    };
                    sb.append(label).append(":\n");
                    entries.forEach(e ->
                            sb.append("  - ").append(e.getId().getKey())
                                    .append(": ").append(e.getSummary()).append("\n"));
                });

        sb.append("[END GROUP LORE]");
        return sb.toString();
    }

    // ── Combined context ──────────────────────────────────────────────────────

    public record KnowledgeContext(String memberBlock, String loreBlock) {
        public boolean isEmpty() {
            return memberBlock.isBlank() && loreBlock.isBlank();
        }
    }

    @Transactional(readOnly = true)
    public KnowledgeContext buildKnowledgeContext(Long groupId) {
        return new KnowledgeContext(buildMemberBlock(groupId), buildLoreBlock(groupId));
    }
}