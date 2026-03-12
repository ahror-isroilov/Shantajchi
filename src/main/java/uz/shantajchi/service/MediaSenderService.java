package uz.shantajchi.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendAnimation;
import org.telegram.telegrambots.meta.api.methods.send.SendSticker;
import org.telegram.telegrambots.meta.api.methods.send.SendVideo;
import org.telegram.telegrambots.meta.api.methods.send.SendVoice;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.shantajchi.media.MediaGroup;
import uz.shantajchi.media.MediaStore;
import uz.shantajchi.media.MediaType;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handles all outgoing media.
 *
 * Two entry points:
 *
 *  1. sendMediaIfPresent(chatId, rawReply)
 *     — parses a [ST:group], [GIF:group], or [VOICE:group] tag from Gemini's
 *       raw text, resolves a random file ID from MediaStore, and sends it.
 *
 *  2. sendFileId(chatId, type, fileId, group)
 *     — sends a pre-resolved file ID directly, no tag parsing needed.
 *       Used by BotResponseService.sendMediaOnly().
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaSenderService {

    private final TelegramClient telegramClient;
    private final MediaStore     mediaStore;

    private static final Pattern TAG_PATTERN =
            Pattern.compile("\\[(ST|GIF|VOICE):([a-zA-Z0-9_]+)]");


    /** Strips any trailing media tag and returns clean text. Empty string if tag-only. */
    public String extractCleanText(String rawReply) {
        if (rawReply == null) return "";
        return TAG_PATTERN.matcher(rawReply).replaceAll("").strip();
    }


    /**
     * Scans rawReply for a media tag. Resolves a random file ID from MediaStore
     * and sends it. No-op if no tag or unrecognised group.
     */
    public void sendMediaIfPresent(String chatId, String rawReply) {
        if (rawReply == null) return;

        Matcher matcher = TAG_PATTERN.matcher(rawReply);
        if (!matcher.find()) return;

        MediaType  type  = parseType(matcher.group(1));
        MediaGroup group = parseGroup(matcher.group(2));

        if (type == null || group == null) {
            log.warn("[MediaSender] Unknown tag [{}:{}] — skipping",
                    matcher.group(1), matcher.group(2));
            return;
        }

        String fileId = mediaStore.randomFileId(type, group);
        if (fileId == null) {
            log.warn("[MediaSender] No active media for {}:{} — skipping", type, group);
            return;
        }

        dispatch(chatId, type, fileId, group);
    }


    /**
     * Sends a pre-resolved file ID. No tag parsing, no MediaStore lookup.
     * Called by BotResponseService.sendMediaOnly().
     */
    public void sendFileId(String chatId, MediaType type, String fileId, MediaGroup group) {
        if (fileId == null) return;
        dispatch(chatId, type, fileId, group);
    }


    private void dispatch(String chatId, MediaType type, String fileId, MediaGroup group) {
        switch (type) {
            case ST    -> sendSticker(chatId, fileId, group);
            case GIF   -> sendGif(chatId, fileId, group);
            case VOICE -> sendVoice(chatId, fileId, group);
        }
    }


    private void sendSticker(String chatId, String fileId, MediaGroup group) {
        try {
            telegramClient.execute(SendSticker.builder()
                    .chatId(chatId)
                    .sticker(new InputFile(fileId))
                    .build());
            log.debug("[MediaSender] Sticker [ST:{}] → {}", group, chatId);
        } catch (Exception e) {
            log.error("[MediaSender] Failed sticker [ST:{}]: {}", group, e.getMessage());
        }
    }

    private void sendGif(String chatId, String fileId, MediaGroup group) {
        try {
            telegramClient.execute(SendVideo.builder()
                    .chatId(chatId)
                    .video(new InputFile(fileId))
                    .build());
            log.debug("[MediaSender] GIF [GIF:{}] → {}", group, chatId);
        } catch (Exception e) {
            log.error("[MediaSender] Failed GIF [GIF:{}]: {}", group, e.getMessage());
        }
    }

    private void sendVoice(String chatId, String fileId, MediaGroup group) {
        try {
            telegramClient.execute(SendVoice.builder()
                    .chatId(chatId)
                    .voice(new InputFile(fileId))
                    .build());
            log.debug("[MediaSender] Voice [VOICE:{}] → {}", group, chatId);
        } catch (Exception e) {
            log.error("[MediaSender] Failed voice [VOICE:{}]: {}", group, e.getMessage());
        }
    }


    private MediaType parseType(String raw) {
        try   { return MediaType.valueOf(raw.toUpperCase()); }
        catch (IllegalArgumentException e) { return null; }
    }

    private MediaGroup parseGroup(String raw) {
        try   { return MediaGroup.valueOf(raw.toLowerCase()); }
        catch (IllegalArgumentException e) { return null; }
    }
}