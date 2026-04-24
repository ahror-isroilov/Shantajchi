package uz.zyrak.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GoogleSearch;
import com.google.genai.types.Part;
import com.google.genai.types.Tool;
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
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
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
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(systemPrompt)), executor);
    }

    /**
     * Variant of generateReply that passes a YouTube video URL as a native video part.
     * Only called when the user has explicitly asked about the video — never blindly.
     */
    public CompletableFuture<String> generateReplyWithVideo(Long groupId, String chatId,
                                                            String senderName, Long senderId,
                                                            String userMessage, String youtubeUrl,
                                                            BotContext ctx) {
        log.info("[Gemini] Reply+video. group={} sender={} url={}", groupId, senderName, youtubeUrl);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(
                        Part.fromUri(youtubeUrl, "video/mp4"),
                        Part.fromText("[" + senderName + "]: " + userMessage)
                ))
                .build());
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(systemPrompt)), executor);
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
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(systemPrompt)), executor);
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
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(fullPrompt)), executor);
    }

    /**
     * Generates a one-shot cutoff notice for a white-label bot telling a specific user that
     * their off-topic engagement will not be answered for 15 minutes. Comes out in the bot's
     * configured voice (business name, escalation contact, style) via the normal assembly pipeline.
     */
    public CompletableFuture<String> generateCutoffNotice(Long groupId, String chatId,
                                                          String senderName, Long senderId,
                                                          String userMessage, BotContext ctx) {
        log.info("[Gemini] Cutoff notice. group={} sender={} user_id={}", groupId, senderName, senderId);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);

        String cutoffTask = """
                
                [TASK — what to do right now]
                This user has been sending off-topic messages repeatedly. You must now politely \
                but firmly let them know that you only help with business-related matters, and \
                that you will NOT respond to their messages for the next 15 minutes. \
                Address them by their first name once. \
                If the business has an escalation contact, mention it as the place for non-business \
                matters. Keep it short (1-2 sentences), polite, in your configured voice. \
                Do NOT include any date, time, or apology. Do NOT argue with them.
                [END TASK]""";

        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());

        String fullPrompt = systemPrompt + cutoffTask;
        return CompletableFuture.supplyAsync(() -> callGemini(modelId, contents, buildConfig(fullPrompt)), executor);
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

    private GenerateContentConfig buildConfig(String systemPrompt) {
        return GenerateContentConfig.builder()
                .temperature(1.2f)
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                        .build())
                .tools(List.of(Tool.builder().googleSearch(GoogleSearch.builder().build()).build()))
                .build();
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