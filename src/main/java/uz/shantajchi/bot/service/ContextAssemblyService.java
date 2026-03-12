package uz.shantajchi.bot.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.StringJoiner;

/**
 * Assembles the full system prompt for every Gemini call.
 * Output structure (each block only appended if non-empty):
 * [PERSONALITY]          <- static system-prompt.txt
 * [OWNER INSTRUCTIONS]   <- active owner_directives from PostgreSQL
 * [BOT CURRENT STATE]    <- mood + energy from bot_mood
 * [GROUP MEMBERS]        <- member_profiles from PostgreSQL
 * [GROUP LORE]           <- group_lore from PostgreSQL
 * [RECENT CONVERSATION]  <- last N messages from Redis (proactive path only)
 * [TASK]                 <- what to do right now (proactive path only)
 */
@Slf4j
@Service
public class ContextAssemblyService {

    private final String systemPrompt;
    private final OwnerDirectiveService directiveService;
    private final BotMoodService botMoodService;
    private final MemberKnowledgeService memberKnowledgeService;

    public ContextAssemblyService(
            @Qualifier("systemPrompt") String systemPrompt,
            OwnerDirectiveService directiveService,
            BotMoodService botMoodService,
            MemberKnowledgeService memberKnowledgeService
    ) {
        this.systemPrompt = systemPrompt;
        this.directiveService = directiveService;
        this.botMoodService = botMoodService;
        this.memberKnowledgeService = memberKnowledgeService;
    }

    @Transactional(readOnly = true)
    public String assembleForReply(Long groupId) {
        return assemble(groupId, null, null);
    }

    @Transactional(readOnly = true)
    public String assembleForProactive(Long groupId,
                                       List<String> recentMessages,
                                       TriggerReason reason) {
        return assemble(groupId, recentMessages, reason);
    }

    private String assemble(Long groupId,
                            List<String> recentMessages,
                            TriggerReason reason) {

        StringJoiner sj = new StringJoiner("\n\n");

        // 1. Static personality — always first, always present
        sj.add(systemPrompt);

        // 2. Owner directives — override personality where they conflict
        String directives = directiveService.buildDirectiveBlock(groupId);
        if (!directives.isBlank()) sj.add(directives);

        // 3. Bot current mood + energy
        String mood = botMoodService.buildMoodBlock(groupId);
        if (!mood.isBlank()) sj.add(mood);

        // 4. Member profiles
        MemberKnowledgeService.KnowledgeContext knowledge =
                memberKnowledgeService.buildKnowledgeContext(groupId);
        if (!knowledge.memberBlock().isBlank()) sj.add(knowledge.memberBlock());

        // 5. Group lore
        if (!knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // 6. Recent conversation window — proactive path only
        if (recentMessages != null && !recentMessages.isEmpty()) {
            StringBuilder conv = new StringBuilder("[RECENT CONVERSATION]\n");
            recentMessages.forEach(m -> conv.append(m).append("\n"));
            conv.append("[END RECENT CONVERSATION]");
            sj.add(conv.toString());
        }

        // 7. Task instruction — proactive path only
        if (reason != null) {
            sj.add(buildTaskInstruction(reason));
        }

        String result = sj.toString();
        log.debug("[Context] Assembled {} chars for group={} path={}",
                result.length(), groupId, reason == null ? "reply" : "proactive");
        return result;
    }

    private String buildTaskInstruction(TriggerReason reason) {
        String instruction = switch (reason) {
            case DRAMA_HEAT -> """
                    There is a roast or argument heating up in the group. \
                    This is your moment — jump in hard. \
                    Pick a side, escalate it, or mock everyone involved equally. \
                    1-2 sentences max. Dark humor welcome. Uzbek street slang.""";

            case MESSAGE_COUNTER -> """
                    You feel like saying something. \
                    Drop a hot take, react to the last thing said, make an observation, \
                    or just say something random and slightly unhinged. \
                    1 sentence max. Make it land or make it weird — both are fine.""";

            case SILENCE_WAKER -> """
                    The group has been dead silent. You hate silence. \
                    Wake it up — no greeting, just dive straight into something. \
                    Call someone out, ask a chaotic question, say something that will \
                    make at least one person respond out of confusion or annoyance. \
                    Short. Unexpected. No "salom" or any opener.""";

            default -> "Say something to the group. Make it count.";
        };

        return "[TASK — what to do right now]\n" + instruction + "\n[END TASK]";
    }
}
