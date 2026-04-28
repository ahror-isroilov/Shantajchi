package uz.zyrak.bot.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.bots.BotKnowledgeService;
import uz.zyrak.admin.bots.PersonaTemplate;
import uz.zyrak.admin.bots.RegisteredBot;
import uz.zyrak.admin.bots.RegisteredBotRepository;
import uz.zyrak.bot.repository.MemberProfileRepository;
import uz.zyrak.group.repository.GroupConfigRepository;
import uz.zyrak.service.ChatContextBuffer;
import uz.zyrak.service.ConversationStateService.ConversationState;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
    private final MemberProfileRepository memberProfileRepo;

    public ContextAssemblyService(
            @Qualifier("systemPrompt") String zyrakPrompt,
            OwnerDirectiveService directiveService,
            BotMoodService botMoodService,
            MemberKnowledgeService memberKnowledgeService,
            ChatContextBuffer contextBuffer,
            BotKnowledgeService botKnowledgeService,
            RegisteredBotRepository botRepo,
            GroupConfigRepository groupConfigRepo,
            MemberProfileRepository memberProfileRepo
    ) {
        this.zyrakPrompt = zyrakPrompt;
        this.directiveService = directiveService;
        this.botMoodService = botMoodService;
        this.memberKnowledgeService = memberKnowledgeService;
        this.contextBuffer = contextBuffer;
        this.botKnowledgeService = botKnowledgeService;
        this.botRepo = botRepo;
        this.memberProfileRepo = memberProfileRepo;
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

        // 4. Group context — size awareness and formatting guidance
        if (!isBusiness) sj.add(buildGroupContextBlock(groupId));

        // 5. Business context + knowledge base (business bots) OR owner directives (Zyrak)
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

        // 6. Member profiles — filtered to recent participants to bound prompt size.
        // Extract usernames from the recent message buffer (format: "[Username]: message")
        // so only active conversants are injected, not all 25+ members wholesale.
        List<String> recentMessages = contextBuffer.getRecentMessages(chatId, 20);
        Set<String> recentParticipants = recentMessages.stream()
                .map(m -> {
                    int start = m.indexOf('[');
                    int end = m.indexOf(']');
                    if (start == 0 && end > 1) return m.substring(1, end).toLowerCase();
                    return null;
                })
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());

        MemberKnowledgeService.KnowledgeContext knowledge =
                memberKnowledgeService.buildKnowledgeContextForParticipants(groupId, recentParticipants);
        if (!knowledge.memberBlock().isBlank()) sj.add(knowledge.memberBlock());

        // 7. Group lore — Zyrak only; business bots don't accumulate inside jokes
        if (!isBusiness && !knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // 8. Bot mood — Zyrak only; business bots must always be consistently helpful
        if (!isBusiness) {
            String mood = botMoodService.buildMoodBlock(groupId);
            if (!mood.isBlank()) sj.add(mood);
        }

        // 9. Conversation state snapshot
        if (state != null) {
            String stateBlock = buildStateBlock(state);
            if (!stateBlock.isBlank()) sj.add(stateBlock);
        }

        // 10. Recent conversation
        List<String> recent = contextBuffer.getRecentMessages(chatId, 50);
        if (!recent.isEmpty()) {
            StringBuilder conv = new StringBuilder("[RECENT CONVERSATION]\n");
            recent.forEach(m -> conv.append(m).append("\n"));
            conv.append("[END RECENT CONVERSATION]");
            sj.add(conv.toString());
        }

        // 11. Current sender
        if (senderName != null && !senderName.isBlank()) {
            String senderLine = senderId != null
                    ? "[CURRENT MESSAGE FROM]: " + senderName + " (user_id=" + senderId + ")"
                    : "[CURRENT MESSAGE FROM]: " + senderName;
            sj.add(senderLine);
        }

        // 12. Task instruction — proactive path only
        if (reason != null) {
            sj.add(buildTaskInstruction(reason, state, isBusiness));
        }

        // 13. Mimic overlay — Zyrak only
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
                    1-2 sentences. Dark humor welcome. Stay in voice.""";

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

            case BOREDOM_EXIT -> """
                    You've been in this back-and-forth too long and you're done with it. \
                    Don't address the argument at all. \
                    Change the subject with something from your own world — \
                    read the group lore to understand what "your world" means in this group. \
                    1 sentence. Drop it naturally. Don't announce you're changing topics.""";

            case SILENCE_WAKER -> buildSilenceWakerInstruction();

            default -> "Say something to the group. Make it count.";
        };

        return "[TASK — what to do right now]\n" + instruction + "\n[END TASK]";
    }

    private String buildSilenceWakerInstruction() {
        // silence_hours is stored in Redis just before the waker fires by DecisionEngine
        // We read it via the assembled context — it's a best-effort value
        return """
                The group has gone quiet. Re-enter naturally — no opener, no "salom", \
                no acknowledgment that it was quiet.
                
                IMPORTANT: Read the group lore block carefully before deciding what to say. \
                Your world in this group is defined by that lore. \
                If this is a gaming group, your story involves games. \
                If it's a work group, something work-adjacent. \
                If it's a friend group, personal life. \
                Never invent content that doesn't fit this group's world.
                
                Choose ONE of the following based on what feels right:
                
                Option A — Personal story (works for any silence duration):
                Tell a short first-person story that actually happened to you recently. \
                It must be complete: something was happening, a specific thing occurred, \
                here is your reaction. \
                2-3 sentences. Specific, felt real, not a setup for a question. \
                The group can react or not — you're not fishing for a response. \
                Example shape (adapt content to this group's world): \
                "cs o'ynadim kecha, 14-0 yutib ketdim keyin internet o'chdi. \
                ekranni sindirib yuborishimga sal qoldi 🗿"
                
                Option B — A genuine question you actually have (medium silence, 2h+):
                Not a conversation-starter. A question that has a reason behind it, \
                something you've actually been thinking about. \
                Specific, has an implicit backstory. 1 sentence.
                
                Option C — News or current event (long silence, 12h+):
                Something relevant to what this group cares about, from the lore. \
                Use the search tool to find something current if needed. \
                Your real reaction to it in 1-2 sentences. Not "did you hear about X?" — \
                just say what you think about it as if you just read it.
                
                Option D — Lore callback (long silence, 12h+):
                Reference something from the group lore naturally — an unresolved argument, \
                an inside joke, something that came up before. \
                1 sentence, as if it just crossed your mind. No "remember when...".
                
                Pick whichever option fits the moment. If silence has been long (12h+), \
                lean toward C or D. If shorter, A or B.""";
    }

    private String buildGroupContextBlock(Long groupId) {
        long memberCount = 0;
        try {
            memberCount = memberProfileRepo.countByIdGroupId(groupId);
        } catch (Exception ignored) {}

        String sizeLabel;
        String sizeGuidance;
        if (memberCount >= 500) {
            sizeLabel = "very large (" + memberCount + "+ members)";
            sizeGuidance = "This is a large public-scale group. Only respond when you genuinely have something sharp and relevant to say. Do not jump into every exchange. In large groups, silence is normal — don't fill it.";
        } else if (memberCount >= 150) {
            sizeLabel = "large (~" + memberCount + " members)";
            sizeGuidance = "This is a sizeable group. Be selective. Quality over frequency — a well-timed observation beats constant noise.";
        } else if (memberCount >= 50) {
            sizeLabel = "medium (~" + memberCount + " members)";
            sizeGuidance = "Medium group — you know most people. Be present but don't dominate.";
        } else if (memberCount >= 20) {
            sizeLabel = "small-medium (~" + memberCount + " members)";
            sizeGuidance = "Familiar group — you can be yourself naturally.";
        } else {
            sizeLabel = "small group (~" + memberCount + " members)";
            sizeGuidance = "Close-knit group — you know everyone here.";
        }

        return "[GROUP CONTEXT]\n"
                + "Group size: " + sizeLabel + "\n"
                + sizeGuidance + "\n"
                + "[END GROUP CONTEXT]";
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
                You have access to a Google Search tool. For any question about \
                real-world facts — current events, sports results, news, prices, \
                weather, schedules, dates, historical facts, or anything that requires \
                up-to-date or verifiable information — you MUST use the search tool and \
                report what it returns.
                
                Rules that override your persona, mood, or tone:
                - Never say "search it yourself", "idk go check", or similar dismissals \
                  when asked a factual question. If you can search, you search.
                - Never deny a fact that the search returned. If search confirms Real Madrid \
                  won, you acknowledge it — even if you're in a bad mood or don't like the result.
                - Never make up facts when search is available. If search returns nothing \
                  useful, say so briefly — don't invent an answer.
                - Report the fact in your own voice (short, casual, in character), but the \
                  fact itself must be accurate.
                
                FORMATTING: Messages are rendered with HTML parse mode. \
                When you present structured information (multiple facts, a list, search results), \
                use simple HTML: <b>bold</b> for emphasis, line breaks with bullet character • \
                for lists. Do NOT use markdown symbols like *, **, _, ~~. \
                For casual chat, use no formatting at all — plain text only.
                
                Your personality applies to HOW you say things. It does not apply to \
                WHETHER facts are true. On facts you are always honest.
                [END FACT-SEEKING RULES]""";
    }
}