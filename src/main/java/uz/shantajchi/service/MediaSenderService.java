package uz.shantajchi.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendAnimation;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendSticker;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts [ST:*] and [GIF:*] tags from AI responses,
 * strips them from the text, and sends the matching media separately.
 */
@Slf4j
@Service
public class MediaSenderService {

    private final AbsSender telegramSender;

    public MediaSenderService(@Lazy AbsSender telegramSender) {
        this.telegramSender = telegramSender;
    }

    // Regex matches any [ST:TAG] or [GIF:TAG] token anywhere in the text
    private static final Pattern MEDIA_TAG_PATTERN =
            Pattern.compile("\\[(ST|GIF):([A-Z0-9_]+)]");

    private static final Map<String, String> MEDIA_FILE_IDS = Map.ofEntries(
            //Stickers
            Map.entry("[ST:SAD_CAT]", "CAACAgIAAxkBAAEC6oppsWecJdZdiENrFMmquTP6RvAQ9wACiAADyBxfFaBOJQUfFU8tOgQ"),
            Map.entry("[ST:OBAMA_AWARD]", "CAACAgUAAxkBAAEC6o5psWfJrR7-wgbtCNApPm5y5OU-DQACcwEAAk58sFTOgjpr1fimzToE"),
            Map.entry("[ST:LEGEND]", "CAACAgUAAxkBAAEC6pJpsWfSciynOsjc_Xm4--8YL1s1PAACagIAArmbsVR8qQINlhcFqDoE"),
            Map.entry("[ST:UGLY_CAT_LEAVE]", "CAACAgUAAxkBAAEC6pZpsWfi5LzG5f3qBQABUrWAyFt8dfAAAk4CAAJaRrFUii32UPb6NKY6BA"),
            Map.entry("[ST:GENIALNO]", "CAACAgUAAxkBAAEC6pppsWfn6bnVHf6PMvpo112o-T2RSwACKwIAAjaouVQzn66F_PY92ToE"),
            Map.entry("[ST:AURA_CAT]", "CAACAgUAAxkBAAEC6p5psWfrO93pbr63b93eSiwD4SFpmwACBAIAAq7UuVRtCcD5nwsXYToE"),
            Map.entry("[ST:MALADES]", "CAACAgIAAxkBAAEC6q5psWhMrJlN5l4PdMenajEi4szQdwACaFYAApGB8UkloBK6_92ejDoE"),
            Map.entry("[ST:PSHNH]", "CAACAgIAAxkBAAEC6rJpsWhODJBJWAVJzl0tjDKtYQb1MgACwjcAAkcXyUq6-pxYkf7TsDoE"),
            Map.entry("[ST:MUTALIB_HITLER]", "CAACAgIAAxkBAAEC6rZpsWhVr2I_XufcRyY4j9tNn1LREQAC1I8AAmkRCUgdeogG74syyjoE"),
            Map.entry("[ST:AWKWARD_TOAST]", "CAACAgQAAxkBAAEC6sppsdA_jXGP1tmcw_-j75YJL-0vQwACHBIAAkM4-FKTphrmy4fERjoE"),
            Map.entry("[ST:WHAT_THOUGHT]", "CAACAgUAAxkBAAEC6s5psdDSSdHKk1SrfqQ2qKpjW9nSawACmQEAArj4uVSF29Y5iFK__DoE"),
            Map.entry("[ST:WILD_LAUGH]", "CAACAgUAAxkBAAEC6tJpsdEeuTyDYK8-MRw7NsnoggtwYQACBAIAAhzWsVSRMYPolFratzoE"),
            Map.entry("[ST:PRAYING_CAP]", "CAACAgIAAxkBAAEC6tZpsdFqa1cgM_ZNtwIlu6ayPfyHEwACtj8AAuxd4UjuHpMRIrrcuToE"),
            Map.entry("[ST:NO_WAY]", "CAACAgIAAxkBAAEC6tppsdG6IagAAXHamKCZ0HHfjCy8EOQAAreBAAKmxflJ4rQ6ASVZYOw6BA"),
            Map.entry("[ST:HARSH_REACTION]", "CAACAgIAAxkBAAEC6t5psdHd548x-5bASYVg7zvsVe-6mgACHIEAAqV3mUgdbnWcUh0nizoE"),
            Map.entry("[ST:RUDE_18PLUS]", "CAACAgQAAxkBAAEC6uJpsdIMtpNj_zlwHghjGaolj2avDwACPRgAAqbxcR4rMdfdRxI9ODoE"),

            //GIFs
            Map.entry("[GIF:AWKWARD]", "CgACAgIAAxkBAAEC6qJpsWf9oCxnosobo2ksenisjxn6owACHRQAArExwErBsTA4GB40dzoE"),
            Map.entry("[GIF:WTF]", "CgACAgQAAxkBAAEC6qZpsWgipKKnS0R7_hRkmsYFKmJFlgACggMAAmy0EVDUvwnU09mlkzoE"),
            Map.entry("[GIF:MIRZIYOYEV]", "CgACAgIAAxkBAAEC6qppsWgtBNKRQWvAzHDrcprW6Bb1MAAC6hIAAt9PSEsg1vre-Mgi4DoE"),
            Map.entry("[GIF:TUF_TUF]", "CgACAgIAAxkBAAEC6uZpsdIn1Uj1bi4lYquYU_IML-EWlwACBwEAApvtkUtVJonjCmD1IjoE"),
            Map.entry("[GIF:IMPATIENT_STRANGE]", "CgACAgIAAxkBAAEC6uppsdKGOXFyJpUR-Zzxr3PRahWMtwACsxgAAqSOYEuH5WovzQEpAAE6BA"),
            Map.entry("[GIF:GENTLE_AGREE]", "CgACAgQAAxkBAAEC6u5psdLD8B3JKw5lGiYYm1XWp7oSUwACTQMAAn8CBFPzOLzzq1qulDoE"),
            Map.entry("[GIF:BROTHER_EWW]", "CgACAgQAAxkBAAEC6vJpsdLiRtYtDaqOT-O2CtdX3D6SKQACYgUAAiiDjVAY1vm2hfJd0zoE"),
            Map.entry("[GIF:CRITICIZE_WORK]", "CgACAgIAAxkBAAEC6vZpsdMjMWBrnXM-m_oUgUWS6cRfsQACuyAAAgQleEofkp6IdeawXjoE")
    );

    // ─────────────────────────────────────────────────────────────────────────
    // PUBLIC API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Strips all media tags from the AI response text and returns clean text.
     * Call this BEFORE sending the text message.
     *
     * @param rawText full AI response possibly containing [ST:*] or [GIF:*] tags
     * @return text with all media tags removed and whitespace cleaned up
     */
    public String extractCleanText(String rawText) {
        return MEDIA_TAG_PATTERN.matcher(rawText)
                .replaceAll("")
                .strip();
    }

    /**
     * Finds the first [ST:*] or [GIF:*] tag in the AI response and sends
     * the matching sticker or GIF to the chat. Only the FIRST tag is sent —
     * the system prompt instructs the AI to include at most one.
     * <p>
     * Call this AFTER sending the text message so media appears below the text.
     *
     * @param chatId  Telegram chat ID
     * @param rawText full AI response possibly containing media tags
     */
    public void sendMediaIfPresent(String chatId, String rawText) {
        Matcher matcher = MEDIA_TAG_PATTERN.matcher(rawText);

        if (!matcher.find()) return; // no tag found — nothing to send

        String fullTag = "[" + matcher.group(1) + ":" + matcher.group(2) + "]";
        String fileId = MEDIA_FILE_IDS.get(fullTag);

        if (fileId == null) {
            log.warn("[Media] Unknown tag '{}' in AI response — skipping", fullTag);
            return;
        }

        boolean isGif = matcher.group(1).equals("GIF");

        if (isGif) {
            sendAnimation(chatId, fileId, fullTag);
        } else {
            sendSticker(chatId, fileId, fullTag);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PRIVATE SENDERS
    // ─────────────────────────────────────────────────────────────────────────

    private void sendSticker(String chatId, String fileId, String tag) {
        try {
            SendSticker method = SendSticker.builder()
                    .chatId(String.valueOf(chatId))
                    .sticker(new InputFile(fileId))
                    .build();
            telegramSender.execute(method);
            log.debug("[Media] Sent sticker {} to chatId={}", tag, chatId);
        } catch (Exception e) {
            log.error("[Media] Failed to send sticker {} to chatId={}", tag, chatId, e);
        }
    }

    private void sendAnimation(String chatId, String fileId, String tag) {
        try {
            SendAnimation method = SendAnimation.builder()
                    .chatId(String.valueOf(chatId))
                    .animation(new InputFile(fileId))
                    .build();
            telegramSender.execute(method);
            log.debug("[Media] Sent GIF {} to chatId={}", tag, chatId);
        } catch (Exception e) {
            log.error("[Media] Failed to send GIF {} to chatId={}", tag, chatId, e);
        }
    }
}