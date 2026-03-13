package uz.shantajchi.bot.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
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
import java.util.stream.Collectors;

@Slf4j
@Service
public class OwnerDirectiveService {

    private final OwnerDirectiveRepository directiveRepository;
    private final GroupRepository groupRepository;
    private final Client geminiClient;
    private final ObjectMapper objectMapper;
    private final String modelId;

    public OwnerDirectiveService(
            OwnerDirectiveRepository directiveRepository,
            GroupRepository groupRepository,
            ObjectMapper objectMapper,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.directiveRepository = directiveRepository;
        this.groupRepository = groupRepository;
        this.objectMapper = objectMapper;
        this.modelId = modelId;
        this.geminiClient = Client.builder().apiKey(apiKey).build();
    }

    /**
     * Persists a new directive. Before saving, runs conflict resolution:
     * any existing active directive that semantically contradicts the new one
     * is deactivated first.
     *
     * @return list of directives that were deactivated as conflicts (may be empty)
     */
    @Transactional
    public List<String> saveWithConflictResolution(Long groupId, Long ownerId,
                                                   String rawText, String directive,
                                                   List<String> conflictKeywords,
                                                   OffsetDateTime expiresAt) {
        List<String> deactivated = resolveConflicts(groupId, directive, conflictKeywords);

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
        log.info("[Directives] Saved '{}' for group {} (conflicts removed: {})",
                directive, groupId, deactivated.size());
        return deactivated;
    }

    /**
     * Revokes directives by keyword match — still available for explicit single revocations.
     *
     * @return list of directive texts that were deactivated
     */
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

    /**
     * Bulk-deactivates every active directive for the group.
     *
     * @return number of directives cleared
     */
    @Transactional
    public int deactivateAll(Long groupId) {
        int count = directiveRepository.deactivateAllByGroupId(groupId, OffsetDateTime.now());
        log.info("[Directives] Cleared all {} directives for group {}", count, groupId);
        return count;
    }

    /**
     * Two-pass conflict resolution:
     * Pass 1 — keyword match against conflict_keywords from the classifier (free).
     * Pass 2 — if Pass 1 finds nothing, ask Gemini to detect semantic contradictions.
     *
     * @return list of directive texts that were deactivated
     */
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
            log.info("[Directives] Conflict-removed id={} group={}: '{}'", d.getId(), groupId, d.getDirective());
        }

        return deactivated;
    }

    /**
     * Asks Gemini which of the existing directives directly contradict the new one.
     * Returns the subset to deactivate. Fails safe — returns empty list on any error.
     */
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
                - "ignore Matjon" contradicts "be nice to Matjon"
                - "stop roasting" contradicts "roast everyone"
                
                New directive: "%s"
                
                Existing directives:
                """.formatted(newDirective));

        for (OwnerDirective d : candidates) {
            prompt.append("  ID ").append(d.getId()).append(": ").append(d.getDirective()).append("\n");
        }

        prompt.append("""
                
                Reply ONLY with valid JSON, no markdown, no backticks:
                { "conflicting_ids": [list of integer IDs, or empty array] }
                """);

        try {
            GenerateContentResponse response = geminiClient.models
                    .generateContent(modelId, prompt.toString(), null);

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

    /**
     * Builds a short in-character confirmation to send to the group after a directive action.
     * Keeps Shantajchi's voice — short, flat, not overly formal.
     */
    public String buildConfirmation(DirectiveIntent intent,
                                    List<String> deactivated) {
        return switch (intent) {
            case CLEAR_ALL -> "xop, hammasi o'chirildi";

            case REVOKE -> deactivated.isEmpty()
                    ? "nima o'chirishni bilmadim"
                    : "bo'ldi, o'chirildi";

            case ADD -> {
                if (deactivated.isEmpty()) {
                    yield "xop, eslab qoldim";
                } else {
                    String old = deactivated.getFirst().length() > 40
                            ? deactivated.getFirst().substring(0, 40) + "..."
                            : deactivated.getFirst();
                    yield "xop. avvalgi \"" + old + "\" ni o'chirib, yangi qoida qo'shdim";
                }
            }
        };
    }

    public enum DirectiveIntent {ADD, REVOKE, CLEAR_ALL}

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expireOldDirectives() {
        int count = directiveRepository.expireOldDirectives(OffsetDateTime.now());
        if (count > 0) log.info("[Directives] Expired {} timed-out directives", count);
    }
}