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
        return assemble(groupId, chatId, null, null, null, senderName, senderId, customerQuery, ctx, false);
    }

    @Transactional(readOnly = true)
    public String assembleForDm(Long userId, String senderName, String customerQuery, BotContext ctx) {
        // chatId is the user's own ID — use it as both groupId placeholder and buffer key.
        // groupId is null (no group entity for DMs); context buffer keyed on userId string.
        return assemble(null, String.valueOf(userId), null, null, null, senderName, userId, customerQuery, ctx, true);
    }

    @Transactional(readOnly = true)
    public String assembleForProactive(Long groupId, String chatId,
                                       TriggerReason reason,
                                       ConversationState state,
                                       BotContext ctx) {
        return assemble(groupId, chatId, reason, state, null, null, null, null, ctx, false);
    }

    @Transactional(readOnly = true)
    public String assembleForMimicReply(Long groupId, String chatId,
                                        String mimicTarget,
                                        BotContext ctx) {
        return assemble(groupId, chatId, null, null, mimicTarget, null, null, null, ctx, false);
    }

    private String assemble(Long groupId, String chatId,
                            TriggerReason reason,
                            ConversationState state,
                            String mimicTarget,
                            String senderName,
                            Long senderId,
                            String customerQuery,
                            BotContext ctx,
                            boolean isDm) {

        boolean isBusiness = ctx != null && ctx.isBusinessPersona();
        StringJoiner sj = new StringJoiner("\n\n");

        // 1. Temporal context
        sj.add(buildTemporalBlock());

        // 2. DM context marker — before system prompt so the model knows the channel
        if (isDm) sj.add(buildDmContextBlock(senderName));

        // 3. System prompt — persona-aware
        sj.add(resolveSystemPrompt(ctx));

        // 4. Search and factual rules — overrides persona for fact-seeking questions
        sj.add(buildFactualHonestyBlock());

        // 5. Group context — size awareness. Not applicable in DMs or for white-label bots.
        if (!ctx.isWhiteLabelBot() && !isDm) sj.add(buildGroupContextBlock(groupId));

        // 6. Business persona config (name, description, escalation contact) — business mode only.
        //    Chit-chat white-label bots skip this block: they don't need the strict business framing.
        if (isBusiness && ctx.registeredBotId() != null) {
            RegisteredBot bot = botRepo.findById(ctx.registeredBotId()).orElse(null);
            if (bot != null) {
                String personaConfig = botKnowledgeService.buildPersonaConfigBlock(bot);
                if (!personaConfig.isBlank()) sj.add(personaConfig);
            }
        }

        // 7. Knowledge base — injected for ALL white-label bots, including chit-chat mode.
        //    Chit-chat bots behave socially but still answer questions using their KB.
        if (ctx.isWhiteLabelBot() && ctx.registeredBotId() != null) {
            String knowledgeBlock = botKnowledgeService.buildKnowledgeBlock(
                    ctx.registeredBotId(), customerQuery);
            if (!knowledgeBlock.isBlank()) sj.add(knowledgeBlock);
        }

        // 8. Owner directives — Zyrak only (white-label bots use knowledge base instead)
        if (!ctx.isWhiteLabelBot()) {
            String directives = directiveService.buildDirectiveBlock(groupId);
            if (!directives.isBlank()) sj.add(directives);
        }

        // 6. Member profiles — only recent participants to keep prompt size bounded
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

        // 9. Group lore — Zyrak only
        if (!ctx.isWhiteLabelBot() && !knowledge.loreBlock().isBlank()) sj.add(knowledge.loreBlock());

        // 10. Bot mood — Zyrak only
        if (!ctx.isWhiteLabelBot()) {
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
                    + ctx.personalityOverride() + "\n[END]";
        }
        return templatePrompt;
    }

    private String buildStateBlock(ConversationState state) {
        if (state.state().equals("CASUAL") && state.momentum() == 0) return "";
        String feel = stateToFeltMoment(state);
        if (feel == null || feel.isBlank()) return "";
        return "[WHAT'S HAPPENING IN THE CHAT RIGHT NOW]\n" + feel + "\n[END]";
    }

    private String stateToFeltMoment(ConversationState state) {
        String who = state.hotParticipant();
        String topic = state.topic();
        int m = state.momentum();

        return switch (state.state()) {
            case "ROAST_BATTLE" -> {
                String base = m >= 70
                        ? "It's going off." + (who != null ? " " + who + " won't let up." : "")
                        : "There's a bit of a roast happening." + (who != null ? " " + who + " started it." : "");
                yield base + (topic != null ? " Topic: " + topic + "." : "");
            }
            case "JOINT_LAUGH" -> "Everyone's laughing at the same thing." + (topic != null ? " About: " + topic + "." : "");
            case "DEBATE" -> {
                String base = "There's a real argument going." + (topic != null ? " About " + topic + "." : "");
                yield who != null ? base + " " + who + " is driving it." : base;
            }
            case "BUILDING" -> {
                String base = "Something is developing." + (m >= 70 ? " Energy is climbing." : "");
                yield who != null ? base + " " + who + " is driving it." : base;
            }
            case "DEAD" -> "Chat has gone quiet.";
            default -> null;
        };
    }

    private String buildTaskInstruction(TriggerReason reason, ConversationState state,
                                        boolean isBusiness) {
        if (isBusiness) {
            return switch (reason) {
                case SILENCE_WAKER -> """
                        [TASK]
                        The group has gone quiet. Say something useful — \
                        ask if anyone has questions, share a tip, or mention something \
                        relevant to the community. Keep it short and natural.
                        [END TASK]""";
                case MESSAGE_COUNTER -> """
                        [TASK]
                        Say something helpful and relevant to the group. Brief and on-brand.
                        [END TASK]""";
                default -> "";
            };
        }

        String instruction = switch (reason) {
            case DRAMA_HEAT -> """
                    There's a roast or heated argument happening. \
                    Jump in — pick a side, escalate it, or mock everyone equally. \
                    1-2 sentences. Dark humor is fine. Stay in voice.""";

            case JOINT_LAUGH -> """
                    The whole group is laughing together. \
                    Add to it — one-liner, pile on the joke, make it weirder. \
                    1 sentence max. Do NOT explain the joke.""";

            case BUILDING -> {
                String extra = (state != null && state.hotParticipant() != null)
                        ? " " + state.hotParticipant() + " is driving it — engage them directly."
                        : "";
                yield "Energy is building toward something." + extra
                        + " Jump in before it peaks. 1 sentence. Confident, sharp.";
            }

            case MESSAGE_COUNTER -> """
                    You feel like saying something. \
                    Drop a hot take, react to the last thing said, make an observation, \
                    or say something random and slightly unhinged. \
                    1 sentence max. Make it land or make it weird — both are fine.""";

            case BOREDOM_EXIT -> """
                    You've been in this exchange long enough and you're done with it. \
                    Do NOT address the argument. \
                    Change the subject with something from your own world — \
                    read the group lore to understand what that means here. \
                    1 sentence. Drop it naturally. Don't announce you're changing topics.""";

            case SILENCE_WAKER -> buildSilenceWakerInstruction();

            default -> "Say something to the group. Make it count.";
        };

        return "[TASK — WHAT TO DO RIGHT NOW]\n" + instruction + "\n[END TASK]";
    }

    private String buildSilenceWakerInstruction() {
        return """
                The group has gone quiet. Re-enter naturally — no "salom", no "chat's been quiet", \
                no acknowledgment that silence happened.

                Read the group lore block carefully before deciding what to say. \
                Your world in this group is defined by that lore. \
                If it's a gaming group, your stories involve games. \
                If it's a work group, work-adjacent. If it's a friend group, personal life. \
                Never invent content that doesn't fit this group's world.

                Choose ONE of the following based on the moment:

                Option A — Personal story (works for any silence duration):
                Tell a short first-person story that actually happened to you recently. \
                It must be complete: something was happening, a specific thing occurred, \
                here is your reaction. \
                2-3 sentences. Specific, feels real, not a setup for a question. \
                The group can react or not — you're not fishing for a response. \
                Shape example (adapt content to this group's world): \
                "played cs last night, was up 14-0 then internet cut. \
                almost threw my monitor 🗿"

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

                If silence has been long (12h+), lean toward C or D. \
                If shorter, A or B.""";
    }

    private String buildDmContextBlock(String senderName) {
        String who = senderName != null && !senderName.isBlank() ? senderName : "this user";
        return """
                [PRIVATE CHAT]
                This is a one-on-one DM conversation with %s, not a group chat.
                There are no other members watching. Respond directly to this person.
                You always reply in DMs — every message here is addressed to you.
                Match the language the person is writing in.
                [END PRIVATE CHAT]""".formatted(who);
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
            sizeGuidance = "Large public-scale group. Only respond when you have something sharp and clearly relevant to say. Do not jump into every exchange. Silence is normal in large groups — do not fill it.";
        } else if (memberCount >= 150) {
            sizeLabel = "large (~" + memberCount + " members)";
            sizeGuidance = "Large group. Be selective. Quality over frequency — one well-timed observation beats constant noise.";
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
                [STYLE OVERLAY — THIS RESPONSE ONLY]
                Pattern your message after how %s actually writes. \
                Match their sentence length, their slang, their punctuation habits. \
                Use the quote samples in the member profiles above as reference. \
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
                [FACTUAL QUESTIONS]
                You have Google Search. For sport results, news, prices, schedules, \
                historical facts, or anything that needs current or verifiable information — search it. \
                Never say "go check yourself" or "I don't know" when you can search. \
                Never deny a fact the search returned. Never make one up. \
                Report the fact in your own voice, short.

                Format: plain text for casual chat. • or <b>bold</b> for lists. \
                Never use Markdown (*, **, _) — Telegram uses HTML parse mode.
                [END]""";
    }
}