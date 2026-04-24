package uz.zyrak.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.gemini.GeminiKeyPool;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects YouTube URLs in incoming messages and uses Gemini to determine
 * whether the user intends to discuss the video — rather than just sharing it.
 *
 * The URL is found via regex. The intent is classified by the lite Gemini model
 * using the full message text and conversation context, so it works regardless
 * of language, phrasing style, or cultural context.
 */
@Slf4j
@Component
public class YouTubeContextExtractor {

    private static final Pattern YT_PATTERN = Pattern.compile(
            "(?:https?://)?(?:www\\.)?" +
                    "(?:" +
                    "youtu\\.be(?:/([\\w-]+))?" +
                    "|youtube\\.com/(?:watch\\?v=|shorts/|embed/|live/)([\\w-]+)" +
                    "|youtube\\.com/watch[?&]v=([\\w-]+)" +
                    ")" +
                    "(?:[?&#][^\\s]*)?",
            Pattern.CASE_INSENSITIVE
    );

    private static final String CLASSIFIER_SYSTEM = """
            You are an intent classifier for a Telegram group chat message.
            A YouTube URL has been found in the message. Your job is to decide whether
            the sender WANTS the bot to analyze, explain, summarize, or discuss the video —
            or whether they are just sharing it without expecting video analysis.
            
            Return JSON with:
            - "wants_video_analysis": boolean — true if the sender clearly wants the video
              content to be understood and discussed. Examples of when this is true:
              asking what the video is about, asking to summarize or explain it,
              asking for an opinion on the video content, asking if the video is good,
              asking what was said in the video, or any question/request clearly directed
              at the video content itself.
              False if: bare link with no text, just saying "watch this", sharing without comment,
              or the message is clearly about something else that happens to include a URL.
            - "confidence": "high" | "medium" | "low"
            
            Use all available context — the message text, the reply context if present,
            and the recent conversation. Err on the side of false if unclear.
            """;

    private final GeminiKeyPool keyPool;
    private final ChatContextBuffer contextBuffer;
    private final ObjectMapper objectMapper;
    private final String liteModelId;

    public YouTubeContextExtractor(GeminiKeyPool keyPool,
                                   ChatContextBuffer contextBuffer,
                                   ObjectMapper objectMapper,
                                   @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModelId) {
        this.keyPool = keyPool;
        this.contextBuffer = contextBuffer;
        this.objectMapper = objectMapper;
        this.liteModelId = liteModelId;
    }

    /**
     * Returns the canonical YouTube URL if a video URL is present AND Gemini
     * determines the user wants the video to be analyzed. Returns null otherwise.
     *
     * Falls back to null on any classifier failure — safe default is no video context.
     */
    public String extractIfIntentional(Message msg) {
        if (msg == null) return null;

        String text = msg.getText();
        if (text == null || text.isBlank()) return null;

        String url = findYouTubeUrl(text);

        if (url == null && msg.getReplyToMessage() != null) {
            String replyText = msg.getReplyToMessage().getText();
            if (replyText != null) url = findYouTubeUrl(replyText);
        }

        if (url == null) return null;

        boolean wantsAnalysis = classifyIntent(msg, text, url);
        if (wantsAnalysis) {
            log.info("[YouTube] Intent confirmed by classifier: {}", url);
            return url;
        }

        log.debug("[YouTube] URL found but classifier said no intent: {}", url);
        return null;
    }

    private boolean classifyIntent(Message msg, String messageText, String youtubeUrl) {
        try {
            String chatId = String.valueOf(msg.getChatId());
            List<String> recent = contextBuffer.getRecentMessages(chatId, 10);

            StringBuilder prompt = new StringBuilder();
            if (!recent.isEmpty()) {
                prompt.append("Recent conversation:\n");
                recent.forEach(m -> prompt.append(m).append("\n"));
                prompt.append("\n");
            }

            if (msg.getReplyToMessage() != null && msg.getReplyToMessage().getText() != null) {
                prompt.append("Message being replied to: ")
                        .append(msg.getReplyToMessage().getText()).append("\n\n");
            }

            prompt.append("New message: ").append(messageText).append("\n");
            prompt.append("YouTube URL found: ").append(youtubeUrl).append("\n");
            prompt.append("\nDoes the sender want the bot to analyze or discuss this video?");

            GenerateContentConfig config = GenerateContentConfig.builder()
                    .systemInstruction(Content.builder()
                            .role("system")
                            .parts(ImmutableList.of(Part.fromText(CLASSIFIER_SYSTEM)))
                            .build())
                    .responseMimeType("application/json")
                    .responseSchema(Schema.builder()
                            .type("object")
                            .properties(Map.of(
                                    "wants_video_analysis", Schema.builder().type("boolean").build(),
                                    "confidence", Schema.builder().type("string")
                                            .enum_(List.of("high", "medium", "low")).build()
                            ))
                            .required(List.of("wants_video_analysis", "confidence"))
                            .build())
                    .build();

            com.google.genai.Client client = keyPool.acquire();
            try {
                var response = client.models.generateContent(liteModelId, prompt.toString(), config);
                if (response == null || response.text() == null) return false;

                JsonNode json = objectMapper.readTree(response.text().strip());
                boolean wants = json.path("wants_video_analysis").asBoolean(false);
                String confidence = json.path("confidence").asText("low");

                log.debug("[YouTube] Classifier: wants={} confidence={}", wants, confidence);

                // Accept high and medium confidence — reject low even if true
                return wants && !"low".equals(confidence);

            } catch (Exception e) {
                if (e.getMessage() != null && (e.getMessage().contains("429")
                        || e.getMessage().toLowerCase().contains("rate"))) {
                    keyPool.reportRateLimit(client);
                }
                throw e;
            } finally {
                keyPool.release(client);
            }

        } catch (Exception e) {
            log.warn("[YouTube] Intent classification failed, defaulting to no-video: {}", e.getMessage());
            return false;
        }
    }

    private String findYouTubeUrl(String text) {
        Matcher m = YT_PATTERN.matcher(text);
        if (!m.find()) return null;

        // Group 1: youtu.be/<id> (may be null if bare youtu.be with no path)
        // Group 2: youtube.com/shorts|embed|live/<id>
        // Group 3: youtube.com/watch?v=<id>
        String videoId = m.group(1) != null ? m.group(1)
                : m.group(2) != null ? m.group(2)
                  : m.group(3);

        if (videoId != null) {
            return "https://www.youtube.com/watch?v=" + videoId;
        }

        // Bare youtu.be with no video ID — return the matched URL as-is for context
        // The classifier can still detect intent even without a canonical video ID
        String matched = m.group(0);
        if (matched.toLowerCase().contains("youtu.be")) {
            String url = matched.startsWith("http") ? matched : "https://" + matched;
            return url;
        }

        return null;
    }
}