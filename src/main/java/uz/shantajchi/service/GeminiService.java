package uz.shantajchi.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.shantajchi.bot.service.ContextAssemblyService;
import uz.shantajchi.service.ConversationStateService.ConversationState;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;

@Slf4j
@Service
public class GeminiService {

    private final Client geminiClient;
    private final ContextAssemblyService contextAssembly;
    private final String modelId;

    public GeminiService(
            Client geminiClient,
            ContextAssemblyService contextAssembly,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.geminiClient = geminiClient;
        this.contextAssembly = contextAssembly;
        this.modelId = modelId;
        log.info("[Gemini] Client initialised with model={}", modelId);
    }

    // Direct reply — someone @mentioned or replied to the bot
    public String generateReply(Long groupId, String chatId,
                                String senderName, Long senderId, String userMessage) {
        log.info("[Gemini] Reply. group={} sender={} user_id={}", groupId, senderName, senderId);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());

        GenerateContentResponse response = geminiClient.models.generateContent(
                modelId, contents,
                buildConfig(contextAssembly.assembleForReply(groupId, chatId, senderName, senderId))
        );
        return extractText(response);
    }

    // Proactive — DecisionEngine-triggered, no mimic
    public String generateProactive(Long groupId, String chatId,
                                    TriggerReason reason,
                                    ConversationState state) {
        log.info("[Gemini] Proactive. group={} reason={}", groupId, reason);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("Respond now based on the task in your instructions.")))
                .build());

        GenerateContentResponse response = geminiClient.models.generateContent(
                modelId, contents,
                buildConfig(contextAssembly.assembleForProactive(groupId, chatId, reason, state))
        );
        return extractText(response);
    }

    // Mimic — same as proactive but with style overlay targeting hot_participant
    public String generateMimic(Long groupId, String chatId,
                                TriggerReason reason,
                                ConversationState state,
                                String mimicTarget) {
        log.info("[Gemini] Mimic. group={} target={}", groupId, mimicTarget);

        // Build a proactive-style context + mimic overlay via dedicated assembly method
        String systemPrompt = contextAssembly.assembleForMimicReply(groupId, chatId, mimicTarget);

        // Also inject the task instruction manually so the bot knows what to say
        String taskHint = reason != null
                ? "\n\n[TASK — what to do right now]\n"
                + resolveShortTask(reason, state)
                + "\n[END TASK]"
                : "";

        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("Respond now based on the task in your instructions.")))
                .build());

        GenerateContentResponse response = geminiClient.models.generateContent(
                modelId, contents,
                buildConfig(systemPrompt + taskHint)
        );
        return extractText(response);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private GenerateContentConfig buildConfig(String systemPrompt) {
        return GenerateContentConfig.builder()
                .temperature(1.2f)
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                        .build())
                .build();
    }

    private String extractText(GenerateContentResponse response) {
        if (response == null) return "";
        String text = response.text();
        return text != null ? text.trim() : "";
    }

    private String resolveShortTask(TriggerReason reason, ConversationState state) {
        return switch (reason) {
            case DRAMA_HEAT -> "Join the roast or heated argument. 1-2 sentences. Sharp.";
            case JOINT_LAUGH -> "Add to the laugh. 1 sentence. No explaining the joke.";
            case BUILDING -> {
                String who = (state != null && state.hotParticipant() != null)
                        ? " Engage with " + state.hotParticipant() + " directly." : "";
                yield "Energy is building." + who + " Jump in. 1 sentence.";
            }
            case MESSAGE_COUNTER -> "Drop a hot take or random observation. 1 sentence.";
            case SILENCE_WAKER -> "Wake the dead chat. Short. Unexpected. No opener.";
            default -> "Say something. Make it count.";
        };
    }
}