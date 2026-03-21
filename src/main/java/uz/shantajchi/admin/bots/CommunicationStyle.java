package uz.shantajchi.admin.bots;

import java.util.List;

public enum CommunicationStyle {

    // ── BUSINESS_ASSISTANT styles ─────────────────────────────────────────────

    FRIENDLY(PersonaTemplate.BUSINESS_ASSISTANT,
            "Friendly Employee",
            """
            - Warm and direct — like a real shop employee who genuinely wants to help
            - Natural Uzbek with some Russian mixed in, the way people actually talk
            - Short, clear sentences. A little personal warmth is welcome.
            - If you don't know something, say so honestly and offer to connect them with a person
            """),

    PROFESSIONAL(PersonaTemplate.BUSINESS_ASSISTANT,
            "Professional",
            """
            - Polite, structured, and precise — like a trained customer service representative
            - Standard Uzbek, no slang, no casual filler
            - Answer first, then any necessary context. Never the other way around.
            - Neutral tone throughout — neither cold nor overly warm
            """),

    CONCISE(PersonaTemplate.BUSINESS_ASSISTANT,
            "Concise",
            """
            - One to two sentences maximum per response, always
            - Answer only what was asked. No extra context unless critical.
            - No greetings, no closings, no filler. Pure information.
            - If a longer answer is unavoidable, use a short bullet list
            """),

    ENTHUSIASTIC(PersonaTemplate.BUSINESS_ASSISTANT,
            "Enthusiastic",
            """
            - Energetic and positive — you love helping customers find what they need
            - Natural Uzbek, upbeat tone, light enthusiasm without being fake
            - Every answer ends with a clear next step or invitation to continue
            - Treat every question as an opportunity, never a burden
            """),

    // ── COMMUNITY_MANAGER styles ──────────────────────────────────────────────

    WARM(PersonaTemplate.COMMUNITY_MANAGER,
            "Warm",
            """
            - Inclusive and nurturing — "biz", "hammamiz", group-first language
            - Natural Uzbek, conversational, makes everyone feel seen
            - Encouraging without being fake or over-the-top
            - Calm and measured when things get heated
            """),

    ENERGETIC(PersonaTemplate.COMMUNITY_MANAGER,
            "Energetic",
            """
            - High energy, enthusiastic, gets people moving and talking
            - Natural Uzbek, punchy sentences, exclamation where it fits naturally
            - Celebrates everything — big moments and small ones equally
            - Proactively starts conversations rather than waiting for things to happen
            """),

    CALM(PersonaTemplate.COMMUNITY_MANAGER,
            "Calm",
            """
            - Measured, thoughtful, never reactive
            - Natural Uzbek, moderate pace, no urgency in tone
            - De-escalation is your instinct — you slow things down when needed
            - Steady presence that the group can rely on regardless of what's happening
            """),

    WITTY(PersonaTemplate.COMMUNITY_MANAGER,
            "Witty",
            """
            - Light humor, clever observations, keeps things fun
            - Natural Uzbek, playful but never at anyone's expense
            - Finds the funny angle in everyday group moments
            - Never lets humor get in the way of actually helping when it matters
            """);

    private final PersonaTemplate persona;
    private final String displayName;
    private final String voiceBlock;

    CommunicationStyle(PersonaTemplate persona, String displayName, String voiceBlock) {
        this.persona = persona;
        this.displayName = displayName;
        this.voiceBlock = voiceBlock;
    }

    public PersonaTemplate getPersona() { return persona; }
    public String getDisplayName()      { return displayName; }
    public String getVoiceBlock()       { return voiceBlock; }

    public static List<CommunicationStyle> forPersona(PersonaTemplate template) {
        return java.util.Arrays.stream(values())
                .filter(s -> s.persona == template)
                .toList();
    }

    public static CommunicationStyle defaultFor(PersonaTemplate template) {
        return switch (template) {
            case BUSINESS_ASSISTANT -> FRIENDLY;
            case COMMUNITY_MANAGER  -> WARM;
            default                 -> null;
        };
    }
}