package uz.shantajchi.bot.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.service.ChatContextBuffer;
import uz.shantajchi.service.ConversationStateService.ConversationState;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.StringJoiner;

/**
 * Assembles the full system-prompt context that GeminiService sends on every call.
 * <p>
 * Step order:
 * 1. Static personality (system-prompt.txt)
 * 2. Owner directives
 * 3. Bot mood + energy
 * 4. Member profiles (with speech styles + quote samples)
 * 5. Group lore
 * 6. ConversationState snapshot
 * 7. Last 50 messages (with timestamps + reply threading)
 * 8. Task instruction  ← proactive only
 * 9. Mimic overlay     ← injected when mimic mode is active
 */
@Slf4j
@Service
public class ContextAssemblyService {

    private final String systemPrompt;
    private final OwnerDirectiveService directiveService;
    private final BotMoodService botMoodService;
    private final MemberKnowledgeService memberKnowledgeService;
    private final ChatContextBuffer contextBuffer;

    public ContextAssemblyService(
            @Qualifier("systemPrompt") String systemPrompt,
            OwnerDirectiveService directiveService,
            BotMoodService botMoodService,
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer
    ) {
        this.systemPrompt = systemPrompt;
        this.directiveService = directiveService;
        this.botMoodService = botMoodService;
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer = contextBuffer;
    }


    @Transactional(readOnly = true)
    public String assembleForReply(Long groupId, String chatId, String senderName, Long senderId) {
        return assemble(groupId, chatId, null, null, null, senderName, senderId);
    }

    @Transactional(readOnly = true)
    public String assembleForProactive(Long groupId, String chatId,
                                       TriggerReason reason,
                                       ConversationState state) {
        return assemble(groupId, chatId, reason, state, null, null, null);
    }

    @Transactional(readOnly = true)
    public String assembleForMimicReply(Long groupId, String chatId,
                                        String mimicTarget) {
        return assemble(groupId, chatId, null, null, mimicTarget, null, null);
    }


    private String assemble(Long groupId, String chatId,
                            TriggerReason reason,
                            ConversationState state,
                            String mimicTarget,
                            String senderName,
                            Long senderId) {

        StringJoiner sj = new StringJoiner("\n\n");

        // 1. Static personality — never changes, always the cache prefix anchor
        sj.add(systemPrompt);

        // 2. Owner directives — changes rarely (only when owner issues a command)
        String directives = directiveService.buildDirectiveBlock(groupId);
        if (!directives.isBlank()) sj.add(directives);

        // 3. Member profiles — changes every ~50 messages (knowledge extraction)
        MemberKnowledgeService.KnowledgeContext knowledge =
                memberKnowledgeService.buildKnowledgeContext(groupId);
        if (!knowledge.memberBlock().isBlank()) sj.add(knowledge.memberBlock());

        // 4. Group lore — changes every ~50 messages alongside member profiles
        if (!knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // ── Everything above this line is the stable prefix for implicit caching ──
        // Gemini caches tokens with a common prefix automatically (75% discount).
        // Keep all frequently-changing content BELOW here.

        // 5. Bot mood — changes every message, must come after the stable prefix
        String mood = botMoodService.buildMoodBlock(groupId);
        if (!mood.isBlank()) sj.add(mood);

        // 6. ConversationState snapshot — updated every 15 messages
        if (state != null) {
            String stateBlock = buildStateBlock(state);
            if (!stateBlock.isBlank()) sj.add(stateBlock);
        }

        // 7. Recent conversation — changes on every message
        List<String> recent = contextBuffer.getRecentMessages(chatId, 50);
        if (!recent.isEmpty()) {
            StringBuilder conv = new StringBuilder("[RECENT CONVERSATION]\n");
            recent.forEach(m -> conv.append(m).append("\n"));
            conv.append("[END RECENT CONVERSATION]");
            sj.add(conv.toString());
        }

        // 8. Current sender — name + user_id so user-targeted directives resolve correctly.
        //    Directives stored with [applies only to user_id=X] are matched here.
        if (senderName != null && !senderName.isBlank()) {
            String senderLine = senderId != null
                    ? "[CURRENT MESSAGE FROM]: " + senderName + " (user_id=" + senderId + ")"
                    : "[CURRENT MESSAGE FROM]: " + senderName;
            sj.add(senderLine);
        }

        // 9. Task instruction — proactive path only
        if (reason != null) {
            sj.add(buildTaskInstruction(reason, state));
        }

        // 10. Mimic overlay — only when BotResponseService decides to activate it
        if (mimicTarget != null && !mimicTarget.isBlank()) {
            sj.add(buildMimicOverlay(mimicTarget));
        }

        String result = sj.toString();
        log.debug("[Context] Assembled {} chars for group={} path={} mimic={}",
                result.length(), groupId,
                reason == null ? "reply" : "proactive",
                mimicTarget != null ? mimicTarget : "off");
        return result;
    }


    private String buildStateBlock(ConversationState state) {
        if (state.state().equals("CASUAL") && state.momentum() == 0) return "";

        StringBuilder sb = new StringBuilder("[CURRENT CONVERSATION STATE]\n");
        sb.append("State: ").append(state.state()).append("\n");
        sb.append("Momentum: ").append(state.momentum()).append("/100\n");

        if (state.topic() != null && !state.topic().isBlank())
            sb.append("Topic right now: ").append(state.topic()).append("\n");

        if (state.hotParticipant() != null && !state.hotParticipant().isBlank())
            sb.append("Driving the energy: ").append(state.hotParticipant()).append("\n");

        if (state.joinReason() != null && !state.joinReason().isBlank())
            sb.append("Why you should join: ").append(state.joinReason()).append("\n");

        sb.append("[END CONVERSATION STATE]");
        return sb.toString();
    }

    private String buildTaskInstruction(TriggerReason reason, ConversationState state) {
        String instruction = switch (reason) {

            case DRAMA_HEAT -> """
                    There is a roast or heated argument going on. \
                    Jump in hard — pick a side, escalate it, or mock everyone equally. \
                    1-2 sentences. Dark humor welcome. Pure Uzbek street slang.""";

            case JOINT_LAUGH -> """
                    The whole group is laughing together. \
                    Add to the laugh — throw in a one-liner, pile on the joke, \
                    or make it even more absurd. \
                    1 sentence max. Do NOT explain the joke.""";

            case BUILDING -> {
                String extra = (state != null && state.hotParticipant() != null)
                        ? " " + state.hotParticipant() + " is driving it — engage with them directly."
                        : "";
                yield "Conversation energy is building toward something." + extra
                        + " Jump in before it peaks. 1 sentence. Confident, sharp.";
            }

            case MESSAGE_COUNTER -> """
                    You feel like saying something. \
                    Drop a hot take, react to the last thing said, make an observation, \
                    or just say something random and slightly unhinged. \
                    1 sentence max. Make it land or make it weird — both are fine.""";

            case SILENCE_WAKER -> """
                    The group has been dead silent. You hate silence. \
                    Wake it up — no greeting, just dive straight in. \
                    Call someone out, ask a chaotic question, say something that will \
                    make at least one person respond out of confusion or annoyance. \
                    Short. Unexpected. No "salom" or any opener.""";

            default -> "Say something to the group. Make it count.";
        };

        return "[TASK — what to do right now]\n" + instruction + "\n[END TASK]";
    }

    private String buildMimicOverlay(String targetName) {
        return """
                [STYLE OVERLAY — apply for THIS response only]
                Pattern your message after how %s actually writes. \
                Use their sentence length, their slang, their punctuation habits. \
                Look at the quote samples in the member profiles above for reference. \
                Do NOT announce you are mimicking anyone — just write like them naturally.
                [END STYLE OVERLAY]
                """.formatted(targetName);
    }
}