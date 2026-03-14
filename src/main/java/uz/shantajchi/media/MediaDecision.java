package uz.shantajchi.media;


/**
 * Describes what media action, if any, the bot should take alongside
 * (or instead of) a text response.
 * <p>
 * Produced by MediaDecisionEngine. Consumed by BotResponseService.
 * <p>
 * mode:
 * TEXT_ONLY       — no media, just text (or nothing if text is blank too)
 * MEDIA_ONLY      — skip Gemini text entirely, send media alone
 * TEXT_THEN_MEDIA — send text first, then media after delayMs
 * MEDIA_THEN_TEXT — send media first, then text after delayMs
 * <p>
 * delayMs: gap between text and media for sequenced modes (0 = no gap).
 */
public record MediaDecision(
        Mode mode,
        MediaType type,
        MediaGroup group,
        String fileId,   // pre-resolved from MediaStore; null if mode == TEXT_ONLY
        int delayMs
) {

    public enum Mode {
        TEXT_ONLY,
        MEDIA_ONLY,
        TEXT_THEN_MEDIA,
        MEDIA_THEN_TEXT
    }

    /**
     * Convenience factory — no media at all.
     */
    public static MediaDecision textOnly() {
        return new MediaDecision(Mode.TEXT_ONLY, null, null, null, 0);
    }

    public boolean hasMedia() {
        return mode != Mode.TEXT_ONLY && fileId != null;
    }

    public boolean isMediaOnly() {
        return mode == Mode.MEDIA_ONLY;
    }
}