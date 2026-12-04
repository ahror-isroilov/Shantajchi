package uz.zyrak.admin.subscription;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import uz.zyrak.admin.AdminUser;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.payment.payme.PaymeProperties;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Daily job at 10:00 Asia/Tashkent: DMs each owner whose paid subscription expires
 * in roughly 3, 2, or 1 day(s). One reminder per bucket per subscription instance
 * (the columns reset when a renewal creates a new row).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionRenewalReminderService {

    private final SubscriptionRepository subscriptionRepo;
    private final AdminUserRepository adminUserRepo;
    private final PaymeProperties payme;
    private final TelegramClient mainTelegramClient;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Scheduled(cron = "0 0 10 * * *", zone = "Asia/Tashkent")
    @Transactional
    public void sendRenewalReminders() {
        // The reminder exists to deliver a checkout link; without Payme there is nothing to send.
        if (!payme.isEnabled()) return;
        OffsetDateTime now = OffsetDateTime.now();
        processBucket(3, now.plusHours(48), now.plusHours(72));
        processBucket(2, now.plusHours(24), now.plusHours(48));
        processBucket(1, now,               now.plusHours(24));
    }

    private void processBucket(int daysOut, OffsetDateTime from, OffsetDateTime to) {
        List<Subscription> due = subscriptionRepo.findPendingRenewalReminders(from, to, daysOut);
        if (due.isEmpty()) return;

        log.info("[RenewalReminder] bucket={}d found={}", daysOut, due.size());

        for (Subscription sub : due) {
            try {
                sendOne(sub, daysOut);
                stampSent(sub, daysOut);
                subscriptionRepo.save(sub);
            } catch (Exception e) {
                log.error("[RenewalReminder] subId={} ownerId={} bucket={}d failed: {}",
                        sub.getId(), sub.getOwnerId(), daysOut, e.getMessage());
            }
        }
    }

    private void sendOne(Subscription sub, int daysOut) throws TelegramApiException {
        AdminUser user = adminUserRepo.findByTelegramId(sub.getOwnerId()).orElse(null);
        if (user == null || user.getTelegramId() == null) {
            log.warn("[RenewalReminder] No Telegram-linked AdminUser for ownerId={}, skipping",
                    sub.getOwnerId());
            return;
        }

        Long tiyin = payme.getPrices().get(sub.getPlan().name());
        if (tiyin == null) {
            log.warn("[RenewalReminder] No price configured for plan={}, skipping",
                    sub.getPlan());
            return;
        }

        String locale = user.getLocale() != null ? user.getLocale().toLowerCase(Locale.ROOT) : "uz";
        String checkoutUrl = payme.buildCheckoutUrl(user.getTelegramId(), sub.getPlan().name(), tiyin);
        String expiresOn = sub.getExpiresAt().format(DATE_FMT);
        String text = buildMessage(locale, sub.getPlan().name(), daysOut, expiresOn, checkoutUrl);

        mainTelegramClient.execute(SendMessage.builder()
                .chatId(user.getTelegramId().toString())
                .text(text)
                .disableWebPagePreview(true)
                .build());

        log.info("[RenewalReminder] sent bucket={}d ownerId={} plan={} expires={}",
                daysOut, user.getTelegramId(), sub.getPlan(), expiresOn);
    }

    private void stampSent(Subscription sub, int daysOut) {
        OffsetDateTime now = OffsetDateTime.now();
        switch (daysOut) {
            case 3 -> sub.setReminder3dSentAt(now);
            case 2 -> sub.setReminder2dSentAt(now);
            case 1 -> sub.setReminder1dSentAt(now);
            default -> throw new IllegalArgumentException("bucket must be 1, 2, or 3: " + daysOut);
        }
    }

    private String buildMessage(String locale, String plan, int daysOut,
                                String expiresOn, String checkoutUrl) {
        boolean ru = "ru".equals(locale);
        String dayWord = ru ? daysOutWordRu(daysOut) : daysOutWordUz(daysOut);
        if (ru) {
            return """
                    Напоминание: ваша подписка Zyrak %s истекает через %s — %s.

                    Чтобы не потерять доступ, продлите подписку по ссылке:
                    %s""".formatted(plan, dayWord, expiresOn, checkoutUrl);
        }
        return """
                Eslatma: sizning Zyrak %s obunangiz %s — %s kuni tugaydi.

                Kirishni yo'qotmaslik uchun obunani yangilang:
                %s""".formatted(plan, dayWord, expiresOn, checkoutUrl);
    }

    private String daysOutWordUz(int daysOut) {
        return switch (daysOut) {
            case 3 -> "3 kundan keyin";
            case 2 -> "2 kundan keyin";
            case 1 -> "ertaga";
            default -> daysOut + " kundan keyin";
        };
    }

    private String daysOutWordRu(int daysOut) {
        return switch (daysOut) {
            case 3 -> "3 дня";
            case 2 -> "2 дня";
            case 1 -> "1 день";
            default -> daysOut + " дн.";
        };
    }
}
