package uz.shantajchi.bot.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.service.ChatContextBuffer;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
public class ContextAssemblyService {

    private final String                 systemPrompt;
    private final OwnerDirectiveService  directiveService;
    private final BotMoodService         botMoodService;
    private final MemberKnowledgeService memberKnowledgeService;
    private final ChatContextBuffer      contextBuffer;

    public ContextAssemblyService(
            @Qualifier("systemPrompt") String systemPrompt,
            OwnerDirectiveService directiveService,
            BotMoodService botMoodService,
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer
    ) {
        this.systemPrompt          = systemPrompt;
        this.directiveService      = directiveService;
        this.botMoodService        = botMoodService;
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer         = contextBuffer;
    }

    @Transactional(readOnly = true)
    public String assembleForReply(Long groupId, String chatId) {
        return assemble(groupId, chatId, null);
    }

    @Transactional(readOnly = true)
    public String assembleForProactive(Long groupId, String chatId, TriggerReason reason) {
        return assemble(groupId, chatId, reason);
    }

    private String assemble(Long groupId, String chatId, TriggerReason reason) {
        StringJoiner sj = new StringJoiner("\n\n");

        // 1. Static personality (includes media tag format + group list)
        sj.add(systemPrompt);

        // 2. Owner directives
        String directives = directiveService.buildDirectiveBlock(groupId);
        if (!directives.isBlank()) sj.add(directives);

        // 3. Bot mood + energy
        String mood = botMoodService.buildMoodBlock(groupId);
        if (!mood.isBlank()) sj.add(mood);

        // 4. Member profiles
        MemberKnowledgeService.KnowledgeContext knowledge =
                memberKnowledgeService.buildKnowledgeContext(groupId);
        if (!knowledge.memberBlock().isBlank()) sj.add(knowledge.memberBlock());

        // 5. Group lore
        if (!knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // 6. Last 50 messages from the group — always included
        List<String> recent = contextBuffer.getRecentMessages(chatId, 50);
        if (!recent.isEmpty()) {
            StringBuilder conv = new StringBuilder("[RECENT CONVERSATION]\n");
            recent.forEach(m -> conv.append(m).append("\n"));
            conv.append("[END RECENT CONVERSATION]");
            sj.add(conv.toString());
        }

        // 7. Task instruction — proactive only
        if (reason != null) {
            sj.add(buildTaskInstruction(reason));
        }

        // 8. Contextual media nudge — injected dynamically based on situation
        String mediaNudge = buildMediaNudge(reason);
        if (mediaNudge != null) sj.add(mediaNudge);

        String result = sj.toString();
        log.debug("[Context] Assembled {} chars for group={} path={}",
                result.length(), groupId, reason == null ? "reply" : "proactive");
        return result;
    }

    // ── Task instructions ─────────────────────────────────────────────────────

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


    /**
     * Returns a short situational hint telling Gemini which media group fits
     * the current moment — or null (no nudge) ~40% of the time so media stays rare.
     *
     * Rules:
     * - Proactive drama → push spicy groups (roast, clown, wtf)
     * - Proactive silence → push ambient groups (awkward, weird, npc)
     * - Proactive counter → small random chance, any group
     * - Direct reply → small random chance, any group
     * - Never tells Gemini to "always" add media — phrased as an option
     */
    private String buildMediaNudge(TriggerReason reason) {
        double roll = ThreadLocalRandom.current().nextDouble();

        if (reason == TriggerReason.DRAMA_HEAT) {
            if (roll > 0.70) return null;
            return """
                    [MEDIA HINT]
                    The chat is heated right now. If your reply is a roast or you're \
                    calling someone out, a sticker can land harder than words. \
                    Good fits: [ST:roast] [ST:clown] [ST:award] [GIF:wtf] [GIF:lmao] [VOICE:roast] [VOICE:clown]
                    Optional — only use it if it genuinely fits. One tag, end of reply.
                    [END MEDIA HINT]""";
        }

        if (reason == TriggerReason.SILENCE_WAKER) {
            if (roll > 0.50) return null;
            return """
                    [MEDIA HINT]
                    The group is completely silent. Dropping a GIF or sticker out of \
                    nowhere with no text can be funnier than anything you could write. \
                    Good fits: [GIF:awkward] [GIF:weird] [ST:npc] [ST:sad] [VOICE:awkward] [VOICE:weird]
                    Optional — only if it feels right. Or just send text. One tag max.
                    [END MEDIA HINT]""";
        }

        if (reason == TriggerReason.MESSAGE_COUNTER) {
            if (roll > 0.25) return null;
            return """
                    [MEDIA HINT]
                    You can end your reply with a voice or sticker or GIF if the moment calls \
                    for it — or send just a sticker with no text at all. \
                    Use whatever group fits the vibe. One tag, end of reply.
                    [END MEDIA HINT]""";
        }

        if (roll > 0.20) return null;
        return """
                [MEDIA HINT]
                If your reply is short enough that a voice would say the rest, \
                add one at the end — or reply with only a voice or sticker and no text. \
                Use whatever group fits. One tag max, always last.
                [END MEDIA HINT]""";
    }
}