package uz.shantajchi.service;

import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.objects.PhotoSize;
import org.telegram.telegrambots.meta.api.objects.Voice;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.InputStream;
import java.net.URI;
import java.util.Comparator;
import java.util.List;

/**
 * Preprocesses voice and image messages into text descriptions
 * before the DecisionEngine evaluates them.
 * <p>
 * Voice  -> sync  (blocks update handler — ensures context is ready for decision)
 * Images -> async (fire-and-forget virtual thread — context arrives shortly after)
 * <p>
 * Both push a formatted text entry into ChatContextBuffer so the rest of the
 * pipeline (DecisionEngine, GeminiService) stays completely unaware of media.
 * <p>
 * Model: gemini-2.5-flash-lite — cheapest multimodal model, sufficient for
 * transcription and brief image descriptions.
 */
@Slf4j
@Service
public class MediaPreprocessor {
    private final Client geminiClient;
    private final TelegramClient telegramClient;
    private final ChatContextBuffer contextBuffer;

    @Value("${bot.telegram.token}")
    private String botToken;

    private static final String LITE_MODEL = "gemini-2.5-flash-lite";
    private static final int MAX_BYTES = 19 * 1024 * 1024;

    public MediaPreprocessor(Client geminiClient, TelegramClient telegramClient, ChatContextBuffer contextBuffer) {
        this.geminiClient = geminiClient;
        this.telegramClient = telegramClient;
        this.contextBuffer = contextBuffer;
    }

    /**
     * Transcribes a Telegram voice message and pushes it to the context buffer.
     * SYNC — caller blocks until transcription is done or times out.
     *
     * @return transcribed text, or null on failure
     */
    public String processVoiceSync(Message msg, String senderName) {
        Voice voice = msg.getVoice();
        if (voice == null) return null;

        String chatId = msg.getChatId().toString();

        try {
            byte[] audioBytes = downloadFile(voice.getFileId());
            if (audioBytes == null) return null;

            log.debug("[Media] Transcribing voice from {} ({} bytes)", senderName, audioBytes.length);

            Content content = Content.fromParts(
                    Part.fromText(transcribePrompt()),
                    Part.fromBytes(audioBytes, "audio/ogg")
            );

            GenerateContentResponse response =
                    geminiClient.models.generateContent(LITE_MODEL, content, null);

            String transcription = response.text();
            if (transcription == null || transcription.isBlank()) return null;

            transcription = transcription.strip();
            contextBuffer.push(chatId, senderName, "[voice] " + transcription);
            log.info("[Media] Voice transcribed for {}: {}", senderName, truncate(transcription, 80));
            return transcription;

        } catch (Exception e) {
            log.warn("[Media] Voice transcription failed for {}: {}", senderName, e.getMessage());
            return null;
        }
    }

    /**
     * Describes a Telegram photo and pushes it to the context buffer.
     * ASYNC — runs on virtual thread, returns immediately to caller.
     */
    @Async("botBackgroundExecutor")
    public void processImageAsync(Message msg, String senderName) {
        List<PhotoSize> photos = msg.getPhoto();
        if (photos == null || photos.isEmpty()) return;

        String chatId = msg.getChatId().toString();

        // Telegram sends multiple resolutions — pick the largest for best description
        PhotoSize best = photos.stream()
                .max(Comparator.comparingInt(PhotoSize::getFileSize))
                .orElse(photos.get(photos.size() - 1));

        try {
            byte[] imageBytes = downloadFile(best.getFileId());
            if (imageBytes == null) return;

            log.debug("[Media] Describing image from {} ({} bytes)", senderName, imageBytes.length);

            Content content = Content.fromParts(
                    Part.fromText(describePrompt()),
                    Part.fromBytes(imageBytes, "image/jpeg")
            );

            GenerateContentResponse response =
                    geminiClient.models.generateContent(LITE_MODEL, content, null);

            String description = response.text();
            if (description == null || description.isBlank()) return;

            description = description.strip();
            contextBuffer.push(chatId, senderName, "[photo] " + description);
            log.info("[Media] Image described for {}: {}", senderName, truncate(description, 80));

        } catch (Exception e) {
            log.warn("[Media] Image description failed for {}: {}", senderName, e.getMessage());
        }
    }

    private byte[] downloadFile(String fileId) {
        try {
            // Step 1: resolve file path via Bot API
            org.telegram.telegrambots.meta.api.objects.File tgFile =
                    telegramClient.execute(GetFile.builder().fileId(fileId).build());

            String filePath = tgFile.getFilePath();
            String url = "https://api.telegram.org/file/bot" + botToken + "/" + filePath;

            // Step 2: download bytes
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

    private String transcribePrompt() {
        return """
                Transcribe this voice message exactly as spoken.
                The language is likely Uzbek or Russian, possibly mixed.
                Output only the transcription — no labels, no explanations.
                If the audio is unclear or empty, output: [unclear]
                """;
    }

    private String describePrompt() {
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
