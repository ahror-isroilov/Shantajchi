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
import uz.shantajchi.bot.service.ContextAssemblyService;
import uz.shantajchi.service.DecisionEngine.TriggerReason;

import java.util.List;

@Slf4j
@Service
public class GeminiService {

    private final Client                  geminiClient;
    private final ConversationHistoryService historyService;
    private final ContextAssemblyService contextAssembly;
    private final String                  modelId;

    @Getter
    private volatile ImmutableList<Content> lastProactiveHistory = ImmutableList.of();

    public GeminiService(
            Client geminiClient,
            ConversationHistoryService historyService,
            ContextAssemblyService contextAssembly,
            @Value("${bot.gemini.api-key}") String apiKey,
            @Value("${bot.gemini.model-id:gemini-2.0-flash}") String modelId
    ) {
        this.historyService  = historyService;
        this.contextAssembly = contextAssembly;
        this.modelId         = modelId;
        this.geminiClient    = geminiClient;
        log.info("[Gemini] Client initialised with model={}", modelId);
    }

    public String generateWithContext(Long groupId, String chatId, int threadRootId,
                                      String senderName, String userMessage) {

        List<Content> history = historyService.loadHistory(chatId, threadRootId);

        log.info("[Gemini] Reply. group={} thread={} historyTurns={} sender={}",
                groupId, threadRootId, history.size(), senderName);

        Chat chat = geminiClient.chats.create(modelId, buildConfig(
                contextAssembly.assembleForReply(groupId)));

        for (int i = 0; i < history.size() - 1; i += 2) {
            String userText = extractText(history.get(i));
            if (!userText.isEmpty()) {
                chat.sendMessage(userText);
            }
        }

        GenerateContentResponse response = chat.sendMessage(
                "[" + senderName + "]: " + userMessage);
        String botReply = response.text();

        historyService.saveHistory(chatId, threadRootId, chat.getHistory(true));

        return botReply;
    }

    public String generateProactive(Long groupId, String chatId,
                                    List<String> recentContext, TriggerReason reason) {

        log.info("[Gemini] Proactive. group={} reason={} contextLines={}",
                groupId, reason, recentContext.size());

        String fullContext = contextAssembly.assembleForProactive(
                groupId, recentContext, reason);

        Chat chat = geminiClient.chats.create(modelId, buildConfig(fullContext));

        GenerateContentResponse response = chat.sendMessage(
                "Respond now based on the task in your instructions.");
        String botReply = response.text();

        this.lastProactiveHistory = chat.getHistory(true);

        return botReply;
    }

    private GenerateContentConfig buildConfig(String fullSystemPrompt) {
        Content systemContent = Content.builder()
                .role("system")
                .parts(ImmutableList.of(Part.fromText(fullSystemPrompt)))
                .build();

        return GenerateContentConfig.builder()
                .systemInstruction(systemContent)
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
}
