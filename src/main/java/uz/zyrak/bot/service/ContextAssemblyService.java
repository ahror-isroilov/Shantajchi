package uz.zyrak.bot.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.bots.*;
import uz.zyrak.service.ChatContextBuffer;
import uz.zyrak.service.ConversationStateService.ConversationState;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

@Slf4j
@Service
public class ContextAssemblyService {

    private final String zyrakPrompt;
    private final OwnerDirectiveService directiveService;
    private final BotMoodService botMoodService;
    private final MemberKnowledgeService memberKnowledgeService;
    private final ChatContextBuffer contextBuffer;
    private final BotKnowledgeService botKnowledgeService;
    private final RegisteredBotRepository botRepo;

    public ContextAssemblyService(
            @Qualifier("systemPrompt") String zyrakPrompt,
            OwnerDirectiveService directiveService,
            BotMoodService botMoodService,
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer,
            BotKnowledgeService botKnowledgeService,
            RegisteredBotRepository botRepo
    ) {
        this.zyrakPrompt = zyrakPrompt;
        this.directiveService = directiveService;
        this.botMoodService = botMoodService;
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer = contextBuffer;
        this.botKnowledgeService = botKnowledgeService;
        this.botRepo = botRepo;
    }

    @Transactional(readOnly = true)
    public String assembleForReply(Long groupId, String chatId,
                                   String senderName, Long senderId,
                                   String customerQuery, BotContext ctx) {
        return assemble(groupId, chatId, null, null, null, senderName, senderId, customerQuery, ctx);
    }

    @Transactional(readOnly = true)
    public String assembleForProactive(Long groupId, String chatId,
                                       TriggerReason reason,
                                       ConversationState state,
                                       BotContext ctx) {
        return assemble(groupId, chatId, reason, state, null, null, null, null, ctx);
    }

    @Transactional(readOnly = true)
    public String assembleForMimicReply(Long groupId, String chatId,
                                        String mimicTarget,
                                        BotContext ctx) {
        return assemble(groupId, chatId, null, null, mimicTarget, null, null, null, ctx);
    }

    private String assemble(Long groupId, String chatId,
                            TriggerReason reason,
                            ConversationState state,
                            String mimicTarget,
                            String senderName,
                            Long senderId,
                            String customerQuery,
                            BotContext ctx) {

        boolean isBusiness = ctx != null && ctx.isBusinessPersona();
        StringJoiner sj = new StringJoiner("\n\n");

        // 1. Temporal context — always first so the model is never confused about date/time
        sj.add(buildTemporalBlock());

        // 2. System prompt — persona-aware
        sj.add(resolveSystemPrompt(ctx));

        // 3. Factual-honesty rules — overrides persona tone for fact-seeking questions
        sj.add(buildFactualHonestyBlock());

        // 4. Business context + knowledge base (business bots) OR owner directives (Zyrak)
        if (isBusiness && ctx.registeredBotId() != null) {
            RegisteredBot bot = botRepo.findById(ctx.registeredBotId()).orElse(null);
            if (bot != null) {
                String personaConfig = botKnowledgeService.buildPersonaConfigBlock(bot);
                if (!personaConfig.isBlank()) sj.add(personaConfig);
            }
            String knowledgeBlock = botKnowledgeService.buildKnowledgeBlock(
                    ctx.registeredBotId(), customerQuery);
            if (!knowledgeBlock.isBlank()) sj.add(knowledgeBlock);
        } else {
            String directives = directiveService.buildDirectiveBlock(groupId);
            if (!directives.isBlank()) sj.add(directives);
        }

        // 5. Member profiles
        MemberKnowledgeService.KnowledgeContext knowledge =
                memberKnowledgeService.buildKnowledgeContext(groupId);
        if (!knowledge.memberBlock().isBlank()) sj.add(knowledge.memberBlock());

        // 6. Group lore — Zyrak only; business bots don't accumulate inside jokes
        if (!isBusiness && !knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // 7. Bot mood — Zyrak only; business bots must always be consistently helpful
        if (!isBusiness) {
            String mood = botMoodService.buildMoodBlock(groupId);
            if (!mood.isBlank()) sj.add(mood);
        }

        // 8. Conversation state snapshot
        if (state != null) {
            String stateBlock = buildStateBlock(state);
            if (!stateBlock.isBlank()) sj.add(stateBlock);
        }

        // 9. Recent conversation
        List<String> recent = contextBuffer.getRecentMessages(chatId, 50);
        if (!recent.isEmpty()) {
            StringBuilder conv = new StringBuilder("[RECENT CONVERSATION]\n");
            recent.forEach(m -> conv.append(m).append("\n"));
            conv.append("[END RECENT CONVERSATION]");
            sj.add(conv.toString());
        }

        // 10. Current sender
        if (senderName != null && !senderName.isBlank()) {
            String senderLine = senderId != null
                    ? "[CURRENT MESSAGE FROM]: " + senderName + " (user_id=" + senderId + ")"
                    : "[CURRENT MESSAGE FROM]: " + senderName;
            sj.add(senderLine);
        }

        // 11. Task instruction — proactive path only
        if (reason != null) {
            sj.add(buildTaskInstruction(reason, state, isBusiness));
        }

        // 12. Mimic overlay — Zyrak only
        if (!isBusiness && mimicTarget != null && !mimicTarget.isBlank()) {
            sj.add(buildMimicOverlay(mimicTarget));
        }

        String result = sj.toString();
        log.debug("[Context] Assembled {} chars for group={} persona={} path={} mimic={}",
                result.length(), groupId,
                ctx != null ? ctx.personaTemplate() : "ZYRAK",
                reason == null ? "reply" : "proactive",
                mimicTarget != null ? mimicTarget : "off");
        return result;
    }

    private String resolveSystemPrompt(BotContext ctx) {
        if (ctx == null || ctx.personaTemplate() == null
                || ctx.personaTemplate() == PersonaTemplate.ZYRAK) {
            return zyrakPrompt;
        }
        String templatePrompt = ctx.personaTemplate()
                .buildSystemPrompt(ctx.effectiveName(), ctx.personalityOverride(),
                        ctx.communicationStyle());
        if (ctx.personaTemplate() == PersonaTemplate.CUSTOM) {
            return templatePrompt != null && !templatePrompt.isBlank()
                    ? templatePrompt : zyrakPrompt;
        }
        if (ctx.personalityOverride() != null && !ctx.personalityOverride().isBlank()) {
            return templatePrompt + "\n\n[ADDITIONAL INSTRUCTIONS FROM OWNER]\n"
                    + ctx.personalityOverride() + "\n[END ADDITIONAL INSTRUCTIONS]";
        }
        return templatePrompt;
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

    private String buildTaskInstruction(TriggerReason reason, ConversationState state,
                                        boolean isBusiness) {
        if (isBusiness) {
            return switch (reason) {
                case SILENCE_WAKER -> """
                        [TASK]
                        The group has been quiet. Start a light, relevant conversation — \
                        ask if anyone has questions, share a tip, or mention something \
                        useful for the community. Keep it short and natural.
                        [END TASK]""";
                case MESSAGE_COUNTER -> """
                        [TASK]
                        Say something helpful and relevant to the group. \
                        Keep it brief and on-brand.
                        [END TASK]""";
                default -> "";
            };
        }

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

    private static final ZoneId TASHKENT = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm");

    private String buildTemporalBlock() {
        ZonedDateTime now = ZonedDateTime.now(TASHKENT);
        return "[CURRENT DATE & TIME]\n"
                + "Today: " + now.format(DATE_FMT) + "\n"
                + "Time: " + now.format(TIME_FMT) + " (Tashkent, GMT+5)\n"
                + "[END CURRENT DATE & TIME]";
    }

    private String buildFactualHonestyBlock() {
        return """
                [FACT-SEEKING QUESTIONS — MANDATORY RULES]
                You have access to a Google Search tool. For any question about
                real-world facts — current events, sports results, news, prices,
                weather, schedules, dates, historical facts, or anything that requires
                up-to-date or verifiable information — you MUST use the search tool and
                report what it returns.
                
                Rules that override your persona, mood, or tone:
                - Never say "search it yourself", "idk go check", or similar dismissals
                  when asked a factual question. If you can search, you search.
                - Never deny a fact that the search returned. If search confirms Real Madrid
                  won, you acknowledge it — even if you're in a bad mood or don't like the result.
                - Never make up facts when search is available. If search returns nothing
                  useful, say so briefly — don't invent an answer.
                - Report the fact in your own voice (short, casual, in character), but the
                  fact itself must be accurate.
                
                Your personality applies to HOW you say things. It does not apply to
                WHETHER facts are true. On facts you are always honest.
                [END FACT-SEEKING RULES]""";
    }
}