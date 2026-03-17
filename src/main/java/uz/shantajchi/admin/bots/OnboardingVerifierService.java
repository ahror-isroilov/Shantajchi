package uz.shantajchi.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.GetMe;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatMember;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingVerifierService {

    public BotIdentity validateToken(TelegramClient client) {
        try {
            User me = client.execute(new GetMe());
            return new BotIdentity(me.getId(), me.getUserName(), me.getFirstName());
        } catch (Exception e) {
            log.warn("[Onboarding] Token validation failed: {}", e.getMessage());
            return null;
        }
    }

    public OnboardingResult verify(TelegramClient client, Long groupId, Long botUserId) {
        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String groupTitle = null;

        try {
            try {
                Chat chat = client.execute(GetChat.builder()
                        .chatId(groupId.toString())
                        .build());
                groupTitle = chat.getTitle();
            } catch (Exception ignored) {
            }

            ChatMember member = client.execute(GetChatMember.builder()
                    .chatId(groupId.toString())
                    .userId(botUserId)
                    .build());

            String status = member.getStatus();

            if ("left".equals(status) || "kicked".equals(status)) {
                blockers.add("Bot is not a member of this group. Add the bot to the group first.");
                return OnboardingResult.blocked(groupTitle, blockers);
            }

            boolean isAdmin = "administrator".equals(status) || "creator".equals(status);
            if (!isAdmin) {
                warnings.add(
                        "Bot is a group member but NOT an admin. " +
                                "If Group Privacy Mode is ON (the BotFather default), " +
                                "the bot will only receive commands — not regular messages. " +
                                "Fix option A: Make the bot an admin in this group. " +
                                "Fix option B: Message @BotFather → /mybots → Bot Settings → " +
                                "Group Privacy → Turn off — then remove and re-add the bot."
                );
            }

        } catch (Exception e) {
            log.warn("[Onboarding] Verification failed for group={} bot={}: {}",
                    groupId, botUserId, e.getMessage());
            blockers.add("Could not verify bot status: " + e.getMessage()
                    + ". Make sure the bot is in the group.");
        }

        if (!blockers.isEmpty()) return OnboardingResult.blocked(groupTitle, blockers);
        if (!warnings.isEmpty()) return OnboardingResult.warning(groupTitle, warnings);
        return OnboardingResult.healthy(groupTitle);
    }

    public record BotIdentity(Long userId, String username, String firstName) {
    }

    public record OnboardingResult(
            String status,
            String groupTitle,
            List<String> blockers,
            List<String> warnings
    ) {
        public static OnboardingResult healthy(String title) {
            return new OnboardingResult("healthy", title, List.of(), List.of());
        }

        public static OnboardingResult warning(String title, List<String> w) {
            return new OnboardingResult("warning", title, List.of(), w);
        }

        public static OnboardingResult blocked(String title, List<String> b) {
            return new OnboardingResult("blocked", title, b, List.of());
        }

        public String buildNotes() {
            List<String> all = new ArrayList<>(blockers);
            all.addAll(warnings);
            return all.isEmpty() ? null : String.join(" | ", all);
        }

        public boolean isHealthy() {
            return "healthy".equals(status);
        }
    }
}