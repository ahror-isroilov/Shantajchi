package uz.zyrak.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.bot.service.ContextAssemblyService;
import uz.zyrak.gemini.GeminiKeyPool;
import uz.zyrak.service.ConversationStateService.ConversationState;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@Slf4j
@Service
public class GeminiService {

    private final GeminiKeyPool keyPool;
    private final ContextAssemblyService contextAssembly;
    private final String modelId;
    private final Executor executor = Executors.newVirtualThreadPerTaskExecutor();

    public GeminiService(
            GeminiKeyPool keyPool,
            ContextAssemblyService contextAssembly,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.keyPool = keyPool;
        this.contextAssembly = contextAssembly;
        this.modelId = modelId;
        log.info("[Gemini] Service initialised with model={} keyCount={}", modelId, keyPool.size());
    }

    public CompletableFuture<String> generateReply(Long groupId, String chatId,
                                                   String senderName, Long senderId,
                                                   String userMessage, BotContext ctx) {
        log.info("[Gemini] Reply. group={} sender={} user_id={}", groupId, senderName, senderId);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());
        boolean withSearch = ctx == null || !ctx.isBusinessPersona();
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(systemPrompt, withSearch)), executor);
    }

    public CompletableFuture<String> generateProactive(Long groupId, String chatId,
                                                       TriggerReason reason,
                                                       ConversationState state,
                                                       BotContext ctx) {
        log.info("[Gemini] Proactive. group={} reason={}", groupId, reason);
        String systemPrompt = contextAssembly.assembleForProactive(groupId, chatId, reason, state, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("Respond now based on the task in your instructions.")))
                .build());
        boolean withSearch = ctx == null || !ctx.isBusinessPersona();
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(systemPrompt, withSearch)), executor);
    }

    public CompletableFuture<String> generateMimic(Long groupId, String chatId,
                                                   TriggerReason reason,
                                                   ConversationState state,
                                                   String mimicTarget,
                                                   BotContext ctx) {
        log.info("[Gemini] Mimic. group={} target={}", groupId, mimicTarget);

        String systemPrompt = contextAssembly.assembleForMimicReply(groupId, chatId, mimicTarget, ctx);

        String taskHint = reason != null
                ? " [TASK — what to do right now]"
                  + resolveShortTask(reason, state)
                  + " [END TASK]"
                : "";

        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("Respond now based on the task in your instructions.")))
                .build());

        String fullPrompt = systemPrompt + taskHint;
        boolean withSearch = ctx == null || !ctx.isBusinessPersona();
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(fullPrompt, withSearch)), executor);
    }

    private String callGemini(String model, List<Content> contents, GenerateContentConfig config) {
        Client client = keyPool.acquire();
        try {
            GenerateContentResponse response = client.models.generateContent(model, contents, config);
            return extractText(response);
        } catch (Exception e) {
            if (isRateLimitError(e)) {
                keyPool.reportRateLimit(client);
                log.warn("[Gemini] Rate limit hit on key, backing off: {}", e.getMessage());
            } else {
                log.error("[Gemini] Call failed: {}", e.getMessage());
            }
            throw e;
        } finally {
            keyPool.release(client);
        }
    }

    private GenerateContentConfig buildConfig(String systemPrompt, boolean withSearch) {
        GenerateContentConfig.Builder builder = GenerateContentConfig.builder()
                .temperature(1.2f)
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                        .build());
        if (withSearch) {
            builder.tools(List.of(Tool.builder().googleSearch(GoogleSearch.builder().build()).build()));
        }
        return builder.build();
    }

    private String extractText(GenerateContentResponse response) {
        if (response == null) return "";
        String text = response.text();
        return text != null ? text.trim() : "";
    }

    private boolean isRateLimitError(Exception e) {
        String msg = e.getMessage();
        return msg != null && (msg.contains("429") || msg.toLowerCase().contains("rate"));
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