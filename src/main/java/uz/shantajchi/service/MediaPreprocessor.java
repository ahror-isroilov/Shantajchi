package uz.shantajchi.service;

import uz.shantajchi.gemini.GeminiKeyPool;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.objects.Voice;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.admin.bots.BotContext;

import java.io.InputStream;
import java.net.URI;
import java.util.Comparator;
import java.util.List;

@Slf4j
@Service
public class MediaPreprocessor {

    private final GeminiKeyPool keyPool;
    private final TelegramClient mainTelegramClient;
    private final ChatContextBuffer contextBuffer;
    private final BotResponseService botResponseService;

    @Value("${bot.telegram.token}")
    private String botToken;

    private static final String LITE_MODEL = "gemini-2.5-flash-lite";
    private static final int MAX_BYTES = 19 * 1024 * 1024;

    public MediaPreprocessor(GeminiKeyPool keyPool,
                             TelegramClient telegramClient,
                             ChatContextBuffer contextBuffer,
                             BotResponseService botResponseService) {
        this.keyPool = keyPool;
        this.mainTelegramClient = telegramClient;
        this.contextBuffer = contextBuffer;
        this.botResponseService = botResponseService;
    }

    public String processVoiceSync(Message msg, String senderName, Long groupId) {
        return processVoiceSync(msg, senderName, groupId, null);
    }

    public String processVoiceSync(Message msg, String senderName, Long groupId, BotContext ctx) {
        Voice voice = msg.getVoice();
        if (voice == null) return null;

        String chatId = msg.getChatId().toString();
        String caption = msg.getCaption();

        try {
            byte[] audioBytes = downloadFile(voice.getFileId(), resolveClient(ctx));
            if (audioBytes == null) return null;

            log.debug("[Media] Transcribing voice from {} ({} bytes)", senderName, audioBytes.length);

            Content content = Content.fromParts(
                    Part.fromText(transcribePrompt(caption)),
                    Part.fromBytes(audioBytes, "audio/ogg")
            );

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(LITE_MODEL, content, null);
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }

            String transcription = response.text();
            if (transcription == null || transcription.isBlank()) return null;
            transcription = transcription.strip();

            String contextEntry = caption != null && !caption.isBlank()
                    ? "[voice + caption: \"" + caption + "\"] " + transcription
                    : "[voice] " + transcription;

            contextBuffer.push(chatId, senderName, contextEntry);
            log.info("[Media] Voice processed for {}: {}", senderName, truncate(transcription, 80));

            if (caption != null && !caption.isBlank()) {
                String userMessage = "\"" + caption + "\" [voice said: " + transcription + "]";
                botResponseService.handleDirectMediaReply(groupId, msg, senderName, userMessage, ctx);
            }

            return transcription;

        } catch (Exception e) {
            log.warn("[Media] Voice transcription failed for {}: {}", senderName, e.getMessage());
            return null;
        }
    }

    @Async("botBackgroundExecutor")
    public void processImageAsync(Message msg, String senderName, Long groupId) {
        processImageAsync(msg, senderName, groupId, null);
    }

    @Async("botBackgroundExecutor")
    public void processImageAsync(Message msg, String senderName, Long groupId, BotContext ctx) {
        List<org.telegram.telegrambots.meta.api.objects.photo.PhotoSize> photos = msg.getPhoto();
        if (photos == null || photos.isEmpty()) return;

        String chatId = msg.getChatId().toString();
        String caption = msg.getCaption();

        PhotoSize best = photos.stream()
                .max(Comparator.comparingInt(PhotoSize::getFileSize))
                .orElse(photos.getLast());

        try {
            byte[] imageBytes = downloadFile(best.getFileId(), resolveClient(ctx));
            if (imageBytes == null) return;

            log.debug("[Media] Describing image from {} ({} bytes)", senderName, imageBytes.length);

            Content content = Content.fromParts(
                    Part.fromText(describePrompt(caption)),
                    Part.fromBytes(imageBytes, "image/jpeg")
            );

            com.google.genai.Client _client = keyPool.acquire();
            GenerateContentResponse response;
            try {
                response = _client.models.generateContent(LITE_MODEL, content, null);
            } catch (Exception _e) {
                if (_e.getMessage() != null && (_e.getMessage().contains("429") || _e.getMessage().toLowerCase().contains("rate"))) keyPool.reportRateLimit(_client);
                throw _e;
            } finally {
                keyPool.release(_client);
            }

            String description = response.text();
            if (description == null || description.isBlank()) return;
            description = description.strip();

            String contextEntry = caption != null && !caption.isBlank()
                    ? "[photo + caption: \"" + caption + "\"] " + description
                    : "[photo] " + description;

            contextBuffer.push(chatId, senderName, contextEntry);
            log.info("[Media] Image processed for {}: {}", senderName, truncate(description, 80));

            if (caption != null && !caption.isBlank()) {
                String userMessage = "\"" + caption + "\" [photo shows: " + description + "]";
                botResponseService.handleDirectMediaReply(groupId, msg, senderName, userMessage, ctx);
            }

        } catch (Exception e) {
            log.warn("[Media] Image description failed for {}: {}", senderName, e.getMessage());
        }
    }

    private TelegramClient resolveClient(BotContext ctx) {
        return (ctx != null && ctx.client() != null) ? ctx.client() : mainTelegramClient;
    }

    private byte[] downloadFile(String fileId, TelegramClient client) {
        try {
            org.telegram.telegrambots.meta.api.objects.File tgFile =
                    client.execute(GetFile.builder().fileId(fileId).build());

            String url = "https://api.telegram.org/file/bot" + botToken
                    + "/" + tgFile.getFilePath();

            try (InputStream is = URI.create(url).toURL().openStream()) {
                byte[] bytes = is.readAllBytes();
                if (bytes.length > MAX_BYTES) {
                    log.warn("[Media] File too large ({} bytes), skipping", bytes.length);
                    return null;
                }
                return bytes;
            }
        } catch (Exception e) {
            log.warn("[Media] File download failed for fileId={}: {}", fileId, e.getMessage());
            return null;
        }
    }

    private String transcribePrompt(String caption) {
        if (caption != null && !caption.isBlank()) {
            return """
                    Transcribe this voice message exactly as spoken.
                    The language is likely Uzbek or Russian, possibly mixed.
                    The sender also wrote the caption: "%s"
                    Output only the transcription — no labels, no explanations.
                    If the audio is unclear or empty, output: [unclear]
                    """.formatted(caption);
        }
        return """
                Transcribe this voice message exactly as spoken.
                The language is likely Uzbek or Russian, possibly mixed.
                Output only the transcription — no labels, no explanations.
                If the audio is unclear or empty, output: [unclear]
                """;
    }

    private String describePrompt(String caption) {
        if (caption != null && !caption.isBlank()) {
            return """
                    Describe what is shown in this image in 1-2 sentences.
                    The sender captioned it: "%s"
                    Note if the caption matches or contradicts what you see.
                    Be factual and concise. Output only the description.
                    """.formatted(caption);
        }
        return """
                Describe what is shown in this image in 1-2 sentences.
                Be factual and concise — no opinions, no styling.
                Output only the description.
                """;
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}