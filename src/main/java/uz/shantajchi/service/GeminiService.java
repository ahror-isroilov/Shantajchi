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

    public String generateReply(Long groupId, String chatId,
                                String senderName, String userMessage) {
        log.info("[Gemini] Reply. group={} sender={}", groupId, senderName);

        List<Content> contents = List.of(
                Content.builder()
                        .role("user")
                        .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                        .build()
        );

        GenerateContentResponse response = geminiClient.models.generateContent(
                modelId, contents,
                buildConfig(contextAssembly.assembleForReply(groupId, chatId))
        );

        return extractText(response);
    }

    public String generateProactive(Long groupId, String chatId, TriggerReason reason) {
        log.info("[Gemini] Proactive. group={} reason={}", groupId, reason);

        List<Content> contents = List.of(
                Content.builder()
                        .role("user")
                        .parts(List.of(Part.fromText(
                                "Respond now based on the task in your instructions.")))
                        .build()
        );

        GenerateContentResponse response = geminiClient.models.generateContent(
                modelId, contents,
                buildConfig(contextAssembly.assembleForProactive(groupId, chatId, reason))
        );

        return extractText(response);
    }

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
}