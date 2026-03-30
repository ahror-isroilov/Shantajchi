package uz.shantajchi.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uz.shantajchi.gemini.GeminiKeyPool;
import com.google.genai.types.GenerateContentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.bot.OwnerDirective;
import uz.shantajchi.bot.repository.OwnerDirectiveRepository;
import uz.shantajchi.group.Group;
import uz.shantajchi.group.repository.GroupRepository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
public class OwnerDirectiveService {

    private final OwnerDirectiveRepository directiveRepository;
    private final GroupRepository groupRepository;
    private final MemberKnowledgeService memberKnowledgeService;
    private final GeminiKeyPool keyPool;
    private final ObjectMapper objectMapper;
    private final String modelId;

    // Matches @username in any text
    private static final Pattern MENTION_PATTERN = Pattern.compile("@(\\w+)");

    private static final String CONFIRMATION_SYSTEM = """
            You are Shantajchi, a 21-year-old Uzbek guy in a Telegram group chat.
            The group owner just said something to you and you understood what they want.
            Reply to them directly and naturally — like you're actually in the chat responding.
            
            Rules:
            - Reply TO their message, not about what you did internally
            - 1 sentence max, sometimes 2-4 words is enough
            - Mixed Uzbek/Russian street slang: "xop", "bo'ldi", "okay bro", "tushundim", "yaxshi", etc.
            - Echo their intent back casually in your own words — show you understood
            - Never say what you "updated" or "removed" — just respond like a person would
            - Typos are fine. No formal punctuation needed.
            """;

    public OwnerDirectiveService(
            OwnerDirectiveRepository directiveRepository,
            GroupRepository groupRepository,
            MemberKnowledgeService memberKnowledgeService,
            ObjectMapper objectMapper,
            GeminiKeyPool keyPool,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.directiveRepository = directiveRepository;
        this.groupRepository = groupRepository;
        this.memberKnowledgeService = memberKnowledgeService;
        this.objectMapper = objectMapper;
        this.modelId = modelId;
        this.keyPool = keyPool;
    }

    /**
     * Saves a new directive. If the raw text contains @mentions, resolves them
     * to user_ids and stores the first one as target_user_id.
     */
    @Transactional
    public List<String> saveWithConflictResolution(Long groupId, Long ownerId,
                                                   String rawText, String directive,
                                                   List<String> conflictKeywords,
                                                   OffsetDateTime expiresAt) {
        List<String> deactivated = resolveConflicts(groupId, directive, conflictKeywords);

        Group group = groupRepository.findByGroupId(groupId)
                .orElseThrow(() -> new IllegalStateException("Group not found: " + groupId));

        // Resolve @mention → user_id if present in raw owner text
        Long targetUserId = extractTargetUserId(groupId, rawText);

        directiveRepository.save(OwnerDirective.builder()
                .group(group)
                .ownerId(ownerId)
                .rawText(rawText)
                .directive(directive)
                .targetUserId(targetUserId)
                .active(true)
                .issuedAt(OffsetDateTime.now())
                .expiresAt(expiresAt)
                .build());

        log.info("[Directives] Saved '{}' for group {} target_user={} expires={} (conflicts removed: {})",
                directive, groupId, targetUserId, expiresAt, deactivated.size());
        return deactivated;
    }

    @Transactional
    public List<String> revokeByKeyword(Long groupId, String keyword) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());

        String lower = keyword.toLowerCase();
        List<String> revoked = new ArrayList<>();

        active.stream()
                .filter(d -> d.getDirective().toLowerCase().contains(lower))
                .forEach(d -> {
                    d.setActive(false);
                    d.setRevokedAt(OffsetDateTime.now());
                    directiveRepository.save(d);
                    revoked.add(d.getDirective());
                    log.info("[Directives] Revoked id={} group={}: {}", d.getId(), groupId, d.getDirective());
                });

        return revoked;
    }

    @Transactional
    public int deactivateAll(Long groupId) {
        int count = directiveRepository.deactivateAllByGroupId(groupId, OffsetDateTime.now());
        log.info("[Directives] Cleared all {} directives for group {}", count, groupId);
        return count;
    }

    @Transactional
    public List<String> resolveConflicts(Long groupId, String newDirective,
                                         List<String> conflictKeywords) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());
        if (active.isEmpty()) return List.of();

        List<OwnerDirective> toDeactivate = new ArrayList<>();

        if (conflictKeywords != null && !conflictKeywords.isEmpty()) {
            for (OwnerDirective d : active) {
                String lower = d.getDirective().toLowerCase();
                boolean matches = conflictKeywords.stream()
                        .anyMatch(kw -> lower.contains(kw.toLowerCase()));
                if (matches) toDeactivate.add(d);
            }
        }

        if (toDeactivate.isEmpty()) {
            toDeactivate.addAll(semanticConflictCheck(newDirective, active));
        }

        List<String> deactivated = new ArrayList<>();
        OffsetDateTime now = OffsetDateTime.now();
        for (OwnerDirective d : toDeactivate) {
            d.setActive(false);
            d.setRevokedAt(now);
            directiveRepository.save(d);
            deactivated.add(d.getDirective());
            log.info("[Directives] Conflict-removed id={} group={}: '{}'",
                    d.getId(), groupId, d.getDirective());
        }

        return deactivated;
    }

    // ── Context block ─────────────────────────────────────────────────────────

    /**
     * Builds the directive block injected into the system prompt.
     * User-targeted directives include the user_id so Gemini can match them
     * against the [CURRENT MESSAGE FROM] line in context.
     */
    @Transactional(readOnly = true)
    public String buildDirectiveBlock(Long groupId) {
        List<OwnerDirective> active = directiveRepository
                .findActiveByGroupId(groupId, OffsetDateTime.now());

        if (active.isEmpty()) return "";

        String lines = active.stream()
                .map(d -> {
                    if (d.getTargetUserId() != null) {
                        // Include user_id so Gemini can match against [CURRENT MESSAGE FROM]
                        return "- " + d.getDirective()
                                + " [applies only to user_id=" + d.getTargetUserId() + "]";
                    }
                    return "- " + d.getDirective();
                })
                .collect(Collectors.joining("\n"));

        return """
                [OWNER INSTRUCTIONS — follow these above all else, they override your default behavior]
                %s
                [END OWNER INSTRUCTIONS]
                """.formatted(lines);
    }

    // ── Confirmation ──────────────────────────────────────────────────────────

    public String buildConfirmation(DirectiveIntent intent, String rawOwnerMessage,
                                    List<String> deactivated) {
        String ownerText = (rawOwnerMessage != null && !rawOwnerMessage.isBlank())
                ? rawOwnerMessage : intentFallbackHint(intent);
        try {
            String prompt = CONFIRMATION_SYSTEM
                    + "\n\nOwner said: \"" + ownerText + "\""
                    + "\n\nYour reply:";

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(modelId, prompt, null);
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }


            String text = response.text();
            if (text != null && !text.isBlank()) return text.strip();
        } catch (Exception e) {
            log.warn("[Directives] Confirmation generation failed: {}", e.getMessage());
        }

        return switch (intent) {
            case ADD -> "xop, esladim";
            case REVOKE -> deactivated.isEmpty() ? "nima o'chirishni bilmadim" : "bo'ldi, o'chirildi";
            case CLEAR_ALL -> "hammasi tozalandi";
            case MEDIA_SETTINGS -> "xop, o'zgartirdim";
        };
    }

    private String intentFallbackHint(DirectiveIntent intent) {
        return switch (intent) {
            case ADD -> "follow this new rule";
            case REVOKE -> "cancel that previous rule";
            case CLEAR_ALL -> "forget all previous instructions";
            case MEDIA_SETTINGS -> "update media sending settings";
        };
    }

    // ── Username → user_id resolution ─────────────────────────────────────────

    /**
     * Scans raw owner text for @mentions and returns the user_id of the first
     * one that can be resolved via member_profiles. Returns null if no match.
     */
    private Long extractTargetUserId(Long groupId, String rawText) {
        if (rawText == null) return null;
        Matcher m = MENTION_PATTERN.matcher(rawText);
        while (m.find()) {
            String username = m.group(1);
            Long userId = memberKnowledgeService.resolveUserIdByUsername(groupId, username);
            if (userId != null) {
                log.debug("[Directives] Resolved @{} → user_id={} in group={}", username, userId, groupId);
                return userId;
            }
            log.debug("[Directives] @{} not found in member_profiles for group={}", username, groupId);
        }
        return null;
    }

    // ── Semantic conflict check ───────────────────────────────────────────────

    private List<OwnerDirective> semanticConflictCheck(String newDirective,
                                                       List<OwnerDirective> candidates) {
        if (candidates.isEmpty()) return List.of();

        StringBuilder prompt = new StringBuilder();
        prompt.append("""
                A Telegram group bot has a new behavioral directive from the group owner.
                Check the existing active directives and return the IDs of any that
                directly contradict or are superseded by the new directive.
                
                A contradiction means the two directives cannot both be followed at the same time.
                Examples:
                - "be polite" contradicts "be rude and swear"
                - "respond less often" contradicts "respond to every message"
                
                New directive: "%s"
                
                Existing directives:
                """.formatted(newDirective));

        candidates.forEach(d ->
                prompt.append("  ID ").append(d.getId()).append(": ").append(d.getDirective()).append("\n"));

        prompt.append("""
                
                Reply ONLY with valid JSON, no markdown, no backticks:
                { "conflicting_ids": [list of integer IDs, or empty array] }
                """);

        try {
            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(modelId, prompt.toString(), null);
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }


            String raw = response.text().strip();
            if (raw.startsWith("```")) {
                raw = raw.replaceAll("```[a-z]*\\n?", "").replace("```", "").strip();
            }

            JsonNode json = objectMapper.readTree(raw);
            JsonNode ids = json.path("conflicting_ids");
            if (!ids.isArray()) return List.of();

            List<Long> conflictingIds = new ArrayList<>();
            ids.forEach(node -> conflictingIds.add(node.asLong()));

            return candidates.stream()
                    .filter(d -> conflictingIds.contains(d.getId()))
                    .collect(Collectors.toList());

        } catch (Exception e) {
            log.warn("[Directives] Semantic conflict check failed — skipping: {}", e.getMessage());
            return List.of();
        }
    }

    // ── Scheduled expiry ──────────────────────────────────────────────────────

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireOldDirectives() {
        int count = directiveRepository.expireOldDirectives(OffsetDateTime.now());
        if (count > 0) log.info("[Directives] Expired {} timed-out directives", count);
    }

    public enum DirectiveIntent {ADD, REVOKE, CLEAR_ALL, MEDIA_SETTINGS}
}