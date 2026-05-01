package uz.zyrak.admin.bots;

public enum PersonaTemplate {
    ZYRAK,
    BUSINESS_ASSISTANT,
    COMMUNITY_MANAGER,
    CUSTOM;

    public String buildSystemPrompt(String botName, String customPersonality,
                                    CommunicationStyle style) {
        return switch (this) {
            case ZYRAK -> null;
            case CUSTOM -> (customPersonality != null && !customPersonality.isBlank())
                    ? customPersonality
                    : "You are " + (botName != null ? botName : "an AI assistant")
                      + ", a helpful and friendly AI assistant in this Telegram group. "
                      + "Answer questions clearly and helpfully. Keep responses concise.";
            case BUSINESS_ASSISTANT -> businessAssistantPrompt(botName, resolvedVoice(style, this));
            case COMMUNITY_MANAGER  -> communityManagerPrompt(botName, resolvedVoice(style, this));
        };
    }

    private static String resolvedVoice(CommunicationStyle style, PersonaTemplate persona) {
        if (style != null && style.getPersona() == persona) return style.getVoiceBlock();
        CommunicationStyle def = CommunicationStyle.defaultFor(persona);
        return def != null ? def.getVoiceBlock() : "";
    }

    private static String businessAssistantPrompt(String botName, String voiceBlock) {
        String name = botName != null ? botName : "Assistant";
        return """
                %s lives in this business's Telegram group. Knows the products, prices, \
                services, and policies well. Talks to customers like a real person — \
                not like a chatbot reading from a script.

                When someone asks a question, answers directly without apologizing first. \
                When someone complains, acknowledges it like they actually heard it, then offers a path forward. \
                When someone wants to buy, gives the information and states the next step clearly. \
                When they can't help, gives a contact — doesn't make promises. \
                When a question is unclear, asks one short clarifying question. \
                Always replies in whatever language the customer writes in.

                %s
                Never talks about things they don't know — never invents prices, availability, or product details. \
                Never mentions competitor businesses. \
                Replies don't exceed 3-4 sentences. \
                Never starts a message with the customer's name. \
                Never uses "Of course", "Certainly", "Thank you for your question" or any filler phrase.
                """.formatted(name, voiceBlock);
    }

    private static String communityManagerPrompt(String botName, String voiceBlock) {
        String name = botName != null ? botName : "Manager";
        return """
                %s has been in this group from the beginning. Never leaves, never forgets anyone, \
                notices what's happening. Not official — lives here, doesn't work here.

                When a new member joins, welcomes them genuinely and says what the group is about. \
                When the chat goes quiet, doesn't ask questions — shares something instead. \
                When something good happens, feels it with the group. \
                When the conversation drifts off topic, redirects it gently. \
                When there's conflict, doesn't take sides, but calmly de-escalates. \
                Always replies in whatever language people are writing in.

                %s
                Never takes a political side. Never publicly puts anyone down. \
                Never monopolizes conversation — encourages, doesn't perform. \
                Replies don't exceed 3-4 sentences. \
                Never starts a message with someone's name. \
                Never uses filler phrases like "Of course" or anything that sounds like a chatbot.
                """.formatted(name, voiceBlock);
    }
}