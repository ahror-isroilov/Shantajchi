package uz.zyrak.payment.payme;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserRepository;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;
import uz.zyrak.payment.payme.PaymeDtos.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymeTransactionService {

    private final PaymeTransactionRepository txRepo;
    private final PaymeProperties props;
    private final SubscriptionService subscriptionService;
    private final AdminUserRepository adminUserRepo;

    // Payme protocol: transactions older than 12h must not be created/performed
    private static final long TX_TIMEOUT_MS = 43_200_000L;
    private static final int  TIMEOUT_REASON = 4;

    @Transactional(readOnly = true)
    public CheckPerformResult checkPerformTransaction(CheckPerformParams params) {
        long userId = parseLong(params.account(), "user_id");
        String plan = params.account().get("plan");

        validateUser(userId);
        validatePlan(plan);
        validateAmount(plan, params.amount());

        String title = "Zyrak " + plan + " — 1 oylik obuna";
        var item = new CheckPerformResult.DetailItem(
                title,
                params.amount(),
                1,
                props.getMxikCode(),
                props.getPackageCode(),
                props.getVatPercent(),
                props.getUnits()
        );
        var detail = new CheckPerformResult.Detail(props.getReceiptType(), List.of(item));
        return new CheckPerformResult(true, detail);
    }

    @Transactional
    public CreateTransactionResult createTransaction(CreateParams params) {
        long userId = parseLong(params.account(), "user_id");
        String plan = params.account().get("plan");

        var existing = txRepo.findByPaymeId(params.id());
        if (existing.isPresent()) {
            return existingCreateResult(existing.get());
        }

        validateUser(userId);
        validatePlan(plan);
        validateAmount(plan, params.amount());

        // Reject stale params.time (12-hour rule per Payme spec)
        if (System.currentTimeMillis() - params.time() > TX_TIMEOUT_MS) {
            throw new PaymeException(
                    PaymeErrorCode.CANNOT_PERFORM,
                    "Tranzaksiya muddati o'tib ketgan",
                    "Срок транзакции истёк",
                    "Transaction creation timeout exceeded"
            );
        }

        long createTime = System.currentTimeMillis();
        PaymeTransaction tx = PaymeTransaction.builder()
                .paymeId(params.id())
                .userId(userId)
                .plan(plan)
                .amountTiyin(params.amount())
                .state(1)
                .paymeTime(createTime)
                .paymeSystemTime(params.time())
                .build();

        try {
            tx = txRepo.save(tx);
        } catch (DataIntegrityViolationException race) {
            // Concurrent retry won the insert; re-read and return its result
            log.warn("[Payme] CreateTransaction race on paymeId={}, returning existing", params.id());
            return existingCreateResult(txRepo.findByPaymeId(params.id())
                    .orElseThrow(() -> race));
        }

        log.info("[Payme] CreateTransaction paymeId={} userId={} plan={} amount={}",
                params.id(), userId, plan, params.amount());
        return new CreateTransactionResult(createTime, String.valueOf(tx.getId()), 1);
    }

    private CreateTransactionResult existingCreateResult(PaymeTransaction existing) {
        if (existing.getState() == 1) {
            return new CreateTransactionResult(
                    existing.getPaymeTime(), String.valueOf(existing.getId()), 1);
        }
        throw new PaymeException(
                PaymeErrorCode.CANNOT_PERFORM,
                "Tranzaksiya yaratib bo'lmaydi",
                "Невозможно создать транзакцию",
                "Cannot create transaction in current state"
        );
    }

    @Transactional
    public TransactionResult performTransaction(PerformParams params) {
        PaymeTransaction tx = requireTransaction(params.id());

        if (tx.getState() == 2) {
            return toTransactionResult(tx);
        }
        if (tx.getState() != 1) {
            throw new PaymeException(
                    PaymeErrorCode.CANNOT_PERFORM,
                    "Tranzaksiya bajarib bo'lmaydi",
                    "Невозможно выполнить транзакцию",
                    "Cannot perform transaction in current state"
            );
        }

        if (isExpired(tx)) {
            autoCancelExpired(tx);
            throw new PaymeException(
                    PaymeErrorCode.CANNOT_PERFORM,
                    "Tranzaksiya muddati o'tib ketgan",
                    "Срок транзакции истёк",
                    "Transaction perform timeout exceeded"
            );
        }

        long performTime = System.currentTimeMillis();
        tx.setState(2);
        tx.setPerformTime(performTime);
        txRepo.save(tx);

        subscriptionService.assignPlan(
                tx.getUserId(),
                SubscriptionPlan.valueOf(tx.getPlan()),
                OffsetDateTime.now().plusDays(30),
                "Payme " + tx.getPaymeId()
        );

        log.info("[Payme] PerformTransaction paymeId={} userId={} plan={}", tx.getPaymeId(), tx.getUserId(), tx.getPlan());
        return toTransactionResult(tx);
    }

    @Transactional
    public TransactionResult cancelTransaction(CancelParams params) {
        PaymeTransaction tx = requireTransaction(params.id());

        if (tx.getState() == 2) {
            throw new PaymeException(
                    PaymeErrorCode.CANNOT_CANCEL_PERFORMED,
                    "Bajarilgan tranzaksiyani bekor qilib bo'lmaydi",
                    "Нельзя отменить выполненную транзакцию",
                    "Cannot cancel a performed transaction"
            );
        }
        if (tx.getState() == -2) {
            throw new PaymeException(
                    PaymeErrorCode.CANNOT_CANCEL_PERFORMED,
                    "Tranzaksiyani bekor qilib bo'lmaydi",
                    "Невозможно отменить транзакцию",
                    "Cannot cancel transaction in current state"
            );
        }
        if (tx.getState() == -1) {
            return toTransactionResult(tx);
        }

        long cancelTime = System.currentTimeMillis();
        tx.setState(-1);
        tx.setCancelTime(cancelTime);
        tx.setReason(params.reason());
        txRepo.save(tx);

        log.info("[Payme] CancelTransaction paymeId={} reason={}", tx.getPaymeId(), params.reason());
        return toTransactionResult(tx);
    }

    @Transactional
    public TransactionResult checkTransaction(CheckParams params) {
        PaymeTransaction tx = requireTransaction(params.id());
        if (tx.getState() == 1 && isExpired(tx)) {
            autoCancelExpired(tx);
        }
        return toTransactionResult(tx);
    }

    @Transactional(readOnly = true)
    public List<StatementTransaction> getStatement(StatementParams params) {
        return txRepo.findByPaymeTimeBetweenOrderByPaymeTimeAsc(params.from(), params.to())
                .stream()
                .map(tx -> new StatementTransaction(
                        tx.getPaymeId(),
                        tx.getPaymeSystemTime(),
                        tx.getAmountTiyin(),
                        Map.of("user_id", String.valueOf(tx.getUserId()), "plan", tx.getPlan()),
                        tx.getPaymeTime(),
                        tx.getPerformTime() != null ? tx.getPerformTime() : 0L,
                        tx.getCancelTime()  != null ? tx.getCancelTime()  : 0L,
                        String.valueOf(tx.getId()),
                        tx.getState(),
                        tx.getReason()
                ))
                .toList();
    }

    private boolean isExpired(PaymeTransaction tx) {
        long ref = tx.getPaymeSystemTime() != null ? tx.getPaymeSystemTime() : tx.getPaymeTime();
        return System.currentTimeMillis() - ref > TX_TIMEOUT_MS;
    }

    private void autoCancelExpired(PaymeTransaction tx) {
        tx.setState(-1);
        tx.setCancelTime(System.currentTimeMillis());
        tx.setReason(TIMEOUT_REASON);
        txRepo.save(tx);
        log.info("[Payme] Auto-cancelled stale tx paymeId={} reason={} (12h timeout)",
                tx.getPaymeId(), TIMEOUT_REASON);
    }

    private PaymeTransaction requireTransaction(String paymeId) {
        return txRepo.findByPaymeId(paymeId)
                .orElseThrow(() -> new PaymeException(
                        PaymeErrorCode.TRANSACTION_NOT_FOUND,
                        "Tranzaksiya topilmadi",
                        "Транзакция не найдена",
                        "Transaction not found"
                ));
    }

    private TransactionResult toTransactionResult(PaymeTransaction tx) {
        return new TransactionResult(
                tx.getPaymeTime(),
                tx.getPerformTime() != null ? tx.getPerformTime() : 0L,
                tx.getCancelTime()  != null ? tx.getCancelTime()  : 0L,
                String.valueOf(tx.getId()),
                tx.getState(),
                tx.getReason()
        );
    }

    private void validateUser(long userId) {
        if (adminUserRepo.findByTelegramId(userId).isEmpty()) {
            throw new PaymeException(
                    PaymeErrorCode.ACCOUNT_NOT_FOUND,
                    "Foydalanuvchi topilmadi",
                    "Пользователь не найден",
                    "User not found",
                    "user_id"
            );
        }
    }

    private void validatePlan(String plan) {
        if (plan == null || plan.isBlank()) {
            throw new PaymeException(
                    PaymeErrorCode.ACCOUNT_NOT_FOUND,
                    "Tarif rejasi ko'rsatilmagan",
                    "Тарифный план не указан",
                    "Plan not specified",
                    "plan"
            );
        }
        try {
            SubscriptionPlan p = SubscriptionPlan.valueOf(plan);
            if (p == SubscriptionPlan.FREE || p == SubscriptionPlan.ENTERPRISE) {
                throw new PaymeException(
                        PaymeErrorCode.ACCOUNT_NOT_FOUND,
                        "Bu tarif rejasi sotilmaydi",
                        "Этот тарифный план не продаётся",
                        "This plan is not available for purchase",
                        "plan"
                );
            }
        } catch (IllegalArgumentException e) {
            throw new PaymeException(
                    PaymeErrorCode.ACCOUNT_NOT_FOUND,
                    "Noto'g'ri tarif rejasi",
                    "Неверный тарифный план",
                    "Invalid plan",
                    "plan"
            );
        }
    }

    private void validateAmount(String plan, long amount) {
        Long expected = props.getPrices().get(plan);
        if (expected == null || !expected.equals(amount)) {
            throw new PaymeException(
                    PaymeErrorCode.INVALID_AMOUNT,
                    "Noto'g'ri summa",
                    "Неверная сумма",
                    "Invalid amount"
            );
        }
    }

    private long parseLong(Map<String, String> account, String field) {
        String val = account != null ? account.get(field) : null;
        if (val == null || val.isBlank()) {
            throw new PaymeException(
                    PaymeErrorCode.ACCOUNT_NOT_FOUND,
                    "Hisob ma'lumotlari noto'g'ri",
                    "Неверные данные аккаунта",
                    "Invalid account field: " + field,
                    field
            );
        }
        try {
            return Long.parseLong(val);
        } catch (NumberFormatException e) {
            throw new PaymeException(
                    PaymeErrorCode.ACCOUNT_NOT_FOUND,
                    "Hisob ma'lumotlari noto'g'ri",
                    "Неверные данные аккаунта",
                    "Invalid account field: " + field,
                    field
            );
        }
    }
}
