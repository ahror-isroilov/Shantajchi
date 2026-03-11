package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Chat;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.shantajchi.service.BotTriggerService.TriggerReason;

import java.util.List;

@Slf4j
@Service
public class GeminiService {

    private final Client geminiClient;
    private final ConversationHistoryService historyService;
    private final String systemPrompt;
    private final String modelId;

    /**
     * -- GETTER --
     * Returns the Chat history snapshot from the last generateProactive() call.
     * BotResponseService calls this immediately after getting the real message ID
     * from Telegram and uses it to call historyService.saveHistory().
     */
    // Stores the last proactive Chat history snapshot so BotResponseService
    // can persist it under the correct real Telegram message ID
    @Getter
    private volatile ImmutableList<Content> lastProactiveHistory = ImmutableList.of();

    public GeminiService(
            ConversationHistoryService historyService,
            String systemPrompt,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-3.0-flash}") String modelId
    ) {
        this.historyService = historyService;
        this.systemPrompt = systemPrompt;
        this.modelId = modelId;
        this.geminiClient = Client.builder().apiKey(apiKey).build();
        log.info("[Gemini] Client initialised with model={}", modelId);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PATH 1: Context-aware reply (user replied to bot or continued a thread)
    // ─────────────────────────────────────────────────────────────────────────

    public String generateWithContext(String chatId, int threadRootId,
                                      String senderName, String userMessage) {

        List<Content> history = historyService.loadHistory(chatId, threadRootId);

        log.info("[Gemini] Context reply. thread={}, historyTurns={}, sender={}",
                threadRootId, history.size(), senderName);

        Content systemContent = buildSystemContent();

        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(systemContent)
                .build();

        Chat chat = geminiClient.chats.create(modelId, config);

        // Replay prior turns into the fresh Chat session.
        // History is stored as alternating user/model pairs.
        // We only send user turns — the Chat internally tracks model responses.
        for (int i = 0; i < history.size() - 1; i += 2) {
            String userText = extractText(history.get(i));
            if (!userText.isEmpty()) {
                chat.sendMessage(userText);
            }
        }

        // Send the actual new message
        String formattedMessage = "[" + senderName + "]: " + userMessage;
        GenerateContentResponse response = chat.sendMessage(formattedMessage);
        String botReply = response.text();

        // Save full updated history snapshot — GeminiService owns this for context path
        historyService.saveHistory(chatId, threadRootId, chat.getHistory(true));

        return botReply;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PATH 2: Proactive message (smart trigger fired — no existing reply chain)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Generates a proactive message. Does NOT save history to Redis —
     * that is done by BotResponseService after it receives the real
     * Telegram message ID. Use getLastProactiveHistory() to retrieve the snapshot.
     */
    public String generateProactive(String chatId, List<String> recentContext,
                                    TriggerReason reason) {

        log.info("[Gemini] Proactive message. reason={}, contextLines={}",
                reason, recentContext.size());

        String prompt = buildProactivePrompt(recentContext, reason);

        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(buildSystemContent())
                .build();

        Chat chat = geminiClient.chats.create(modelId, config);
        GenerateContentResponse response = chat.sendMessage(prompt);
        String botReply = response.text();

        // Store snapshot for BotResponseService to persist under the real msg ID.
        // History is NOT saved to Redis here — we don't know the real ID yet.
        this.lastProactiveHistory = chat.getHistory(true);

        return botReply;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private Content buildSystemContent() {
        return Content.builder()
                .role("system")
                .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                .build();
    }

    private String extractText(Content content) {
        if (content.parts().isEmpty()) return "";
        return content.parts().get().stream()
                .filter(p -> p.text().isPresent())
                .map(p -> p.text().get())
                .findFirst()
                .orElse("");
    }

    private String buildProactivePrompt(List<String> recentContext, TriggerReason reason) {
        StringBuilder sb = new StringBuilder();

        if (!recentContext.isEmpty()) {
            sb.append("=== Recent group messages (for context only) ===\n");
            recentContext.forEach(line -> sb.append(line).append("\n"));
            sb.append("\n");
        }

        sb.append("=== Your task ===\n");
        switch (reason) {
            case DRAMA_HEAT -> sb.append(
                    "A roast or argument is heating up in the group. You are jumping in voluntarily "
                            + "to add fuel to the fire. Pick a side or mock everyone involved. "
                            + "Keep it to 1-2 short punchy sentences. "
                            + "IMPORTANT: Respond entirely in Uzbek street slang — "
                            + "use broken shortcuts, mixed Latin/Cyrillic, and Russian filler words "
                            + "exactly as the group members do."
            );
            case MESSAGE_COUNTER -> sb.append(
                    "You decided on your own to say something into the group chat. "
                            + "React to one of the recent messages, or drop a random unprompted hot take. "
                            + "Very short — 1 sentence max. "
                            + "IMPORTANT: Respond entirely in Uzbek street slang — "
                            + "use broken shortcuts, mixed Latin/Cyrillic, and Russian filler words "
                            + "exactly as the group members do."
            );
            case SILENCE_WAKER -> sb.append(
                    "The group has gone completely silent. You are coming back after a long absence. "
                            + "Do NOT say hello or any greeting. Jump straight into a random topic — "
                            + "ask about CS2 ranks, complain about the apartment rent, call someone out by name, "
                            + "or ask who wants somsa. Short and unexpected. "
                            + "IMPORTANT: Respond entirely in Uzbek street slang — "
                            + "use broken shortcuts, mixed Latin/Cyrillic, and Russian filler words "
                            + "exactly as the group members do."
            );
            default -> sb.append(
                    "Say something to the group. "
                            + "IMPORTANT: Respond entirely in Uzbek street slang — "
                            + "use broken shortcuts, mixed Latin/Cyrillic, and Russian filler words."
            );
        }

        return sb.toString();
    }
}