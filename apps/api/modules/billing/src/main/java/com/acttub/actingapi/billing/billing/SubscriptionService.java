package com.acttub.actingapi.billing.billing;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.acttub.actingapi.billing.billing.BillingRepository.PaidEffect;
import com.acttub.actingapi.billing.billing.BillingRepository.Payment;
import com.acttub.actingapi.billing.billing.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.BillingRules.Status;
import com.acttub.actingapi.billing.billing.AppBillingGateway.GatewayException;
import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.platform.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 앱 ACTTUB Pro 정기결제의 승인과 장부, 해지(SOMA-818, billing.subscription). 카드 등록 창은 {@link CheckoutService}, Pro 판정과
 * 화면에 보일 상태는 {@link ProStatus} 가 맡고, 다음 달부터의 자동결제는 {@link RenewalWorker} 가 여기의 {@link #renew} 를 부른다.
 *
 * <p><b>두 번 결제되지 않는다</b>: 결제 하나는 주문 ID 하나이고 그 주문 ID 가 토스 멱등 키다. 같은 주문 ID 의 기록이
 * 이미 있으면 새 주문을 만들지 않고 그 주문의 결과를 다시 묻는다. 결과를 모르면(시간 초과 등) 실패로 단정하지 않는다. 한 사람의
 * 첫 결제는 창이 여럿이어도 하나만 연다(SOMA-1281). 승인된 결제의 done 과 구독 열기·기간 넘기기는 한 트랜잭션이고, 구독 기간이 되지
 * 못한 결제는 환불 대상으로 알린다(SOMA-1284).
 *
 * <p>빌링키는 로그·예외·응답 어디에도 싣지 않는다.
 */
@Service
class SubscriptionService {
    private final BillingSettings settings;
    private final BillingRepository repository;
    private final AppBillingGateway gateway;
    private final AccountSecrets secrets;
    private final Clock clock;
    private final BillingMailer mailer;
    private final RefundNotifier refunds;

    SubscriptionService(
            BillingSettings settings,
            BillingRepository repository,
            AppBillingGateway gateway,
            AccountSecrets secrets,
            Clock clock,
            BillingMailer mailer,
            RefundNotifier refunds) {
        this.settings = settings;
        this.repository = repository;
        this.gateway = gateway;
        this.secrets = secrets;
        this.clock = clock;
        this.mailer = mailer;
        this.refunds = refunds;
    }

    private static final Logger LOG = LoggerFactory.getLogger(SubscriptionService.class);
    /** 장부에 그대로 적어도 되는 토스 오류 코드의 모양. */
    static final Pattern GATEWAY_CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    /** 토스 결제 상태 중 돈이 나가지 않고 끝난 것 — 승인 실패(ABORTED)와 유효 시간 만료(EXPIRED). */
    private static final java.util.Set<String> TOSS_NOT_APPROVED = java.util.Set.of("ABORTED", "EXPIRED");
    /** 토스 결제 상태 중 환불한 것 — 전액(CANCELED)과 일부(PARTIAL_CANCELED). */
    private static final java.util.Set<String> TOSS_REFUNDED = java.util.Set.of("CANCELED", "PARTIAL_CANCELED");

    static final Duration RENEWAL_LEASE = Duration.ofMinutes(5);

    /** 웹 토스 결제가 열려 있는가(BILLING_WEB_ENABLED 와 설정이 모두 맞을 때). */
    boolean webOpen() {
        return settings.webUsable();
    }

    // ── 해지 ──────────────────────────────────────────────

    /** 자동결제만 해지한다 — 이번 결제기간이 끝날 때까지 Pro 다. 이미 해지했으면 아무것도 하지 않는다. */
    public void cancel(UUID userId) {
        refuseIf(!settings.usable(), 404, "billing_unavailable");
        Subscription sub = repository.find(userId).orElseThrow(() -> new ApiException(409, "no_subscription"));
        if (!sub.toss()) {
            // 스토어 구독은 스토어에서 해지한다 — 서버가 상태를 바꾸지 않는다.
            throw new ApiException(409, "managed_by_store");
        }
        refuseIf(sub.status() == Status.EXPIRED, 409, "no_subscription");
        // 쓰기는 읽어 둔 상태일 때만 된다. 읽은 뒤 스케줄러가 상태를 바꿨으면(재시도 성공·실패) 0행이므로 다시 읽어 지금 상태대로
        // 해지한다 — 해지 요청은 잃지 않고, 그 사이 결제된 기간도 지우지 않는다(SOMA-1283).
        while (!cancelAsRead(sub)) {
            sub = repository.findById(sub.id()).orElseThrow();
        }
    }

    /** 읽어 둔 상태대로 해지한다. 그 상태가 그대로여서 썼거나 더 쓸 것이 없으면 true. */
    private boolean cancelAsRead(Subscription sub) {
        if (!sub.toss()) {
            // 다시 읽는 사이 끝난 토스 줄이 스토어 구독으로 바뀌었다. 스토어 구독은 서버가 해지하지 않는다.
            return true;
        }
        return switch (sub.status()) {
            case ACTIVE -> repository.cancel(sub.id(), clock.instant());
            // 자동결제가 실패해 있는 구독은 더 시도하지 않고 바로 끝낸다(결제한 기간이 이미 지났다).
            case PAST_DUE -> repository.expire(sub, clock.instant());
            // 이미 해지했거나, 다시 읽어 보니 재시도를 다 써서 끝났다.
            case CANCELED, EXPIRED -> true;
        };
    }

    // ── 결제(콜백과 스케줄러가 함께 쓴다) ──────────────────────────────────

    /**
     * 다음 기간을 결제한다. 이 기간의 앞선 시도가 이미 성공했으면 결제 없이 기간만 넘기고, 결과를 모르는 시도가 있으면
     * 새로 결제하지 않는다(그 시도는 {@link RenewalWorker} 가 다시 묻는다). 새로 결제하기 직전에 구독 줄을 다시 읽어 그 사이
     * 해지·탈퇴·만료됐거나 기간·시도 횟수·요금제가 바뀌었으면 승인을 요청하지 않고 FAILED 다. 이때는 결제 기록도 구독도 바꾸지 않는다.
     *
     * <p>환불은 사람이 토스 관리자에서 하고 서버에는 알려지지 않는다. 그래서 새로 결제하기 전에 구독 기간이 된 마지막 결제를 토스에서
     * 조회해, 환불했으면 결제하지 않고 구독을 끝낸다(FAILED). 조회하지 못하면 결제를 미룬다(DEFERRED). 조회가 오래 걸릴 수 있어 구독 줄을
     * 다시 읽는 것보다 먼저 한다.
     */
    Charge renew(Subscription sub, Instant now) {
        Instant start = sub.periodEnd();
        if (start == null || !sub.toss()) {
            return Charge.FAILED;
        }
        Instant end = sub.plan().nextPeriodEnd(start);
        Optional<Payment> last = repository.lastPayment(sub.id(), start);
        if (last.isPresent() && "done".equals(last.get().status())) {
            return serveRecorded(last.get(), now);
        }
        if (last.isPresent() && !"failed".equals(last.get().status())) {
            // done 이 아니고 failed 도 아니면 결과를 모른다.
            return Charge.UNKNOWN;
        }
        try {
            if (repository.lastServedPayment(sub.id()).filter(this::refundedAtToss).isPresent()) {
                if (repository.expire(sub, now)) {
                    LOG.info("billing subscription expired after refund subscription={}", sub.id());
                }
                return Charge.FAILED;
            }
        } catch (GatewayException e) {
            LOG.warn("billing renewal deferred: last payment lookup failed subscription={} code={}", sub.id(), e.code());
            return Charge.DEFERRED;
        }
        Subscription current = repository.findById(sub.id()).orElse(null);
        if (current == null || !current.toss()
                || (current.status() != Status.ACTIVE && current.status() != Status.PAST_DUE)
                || !start.equals(current.periodEnd()) || current.retryCount() != sub.retryCount()
                || current.plan() != sub.plan()) {
            // 해지 직후에는 빌링키가 남는다. 이미 끝났거나 새 기간으로 넘어간 구독에는 승인하지 않는다. 구독은 그대로인데 빌링키만 없는
            // 줄은 여기서 돌려보내지 않는다 — ask 가 failed 로 적어 past_due 로 넘겨야 스케줄러가 같은 구독을 끝없이 다시 집지 않는다.
            return Charge.FAILED;
        }
        int attempt = last.map(payment -> payment.attempt() + 1).orElse(1);
        Charge charge = charge(current, BillingRules.renewalOrderId(sub.id(), start, attempt), start, end, attempt);
        applyRenewal(current, charge, now);
        return charge;
    }

    /**
     * 토스에서 환불한 결제인가. 일부만 환불한 것도 이용을 그만두는 환불이라 같게 본다. 토스가 그 주문을 모르면(결제할 때와 다른 키를 쓰는 서버) 환불했다는 근거가 없으므로 아니라고 본다.
     *
     * @throws GatewayException 조회하지 못해 알 수 없다
     */
    private boolean refundedAtToss(Payment paid) {
        try {
            String status = gateway.lookup(paid.orderId()).status();
            return status != null && TOSS_REFUNDED.contains(status);
        } catch (GatewayException e) {
            if (!AppBillingGateway.ORDER_NOT_FOUND.equals(e.code())) {
                throw e;
            }
            LOG.warn("billing payment not found at toss before renewal order={}", paid.orderId());
            return false;
        }
    }

    /**
     * 이미 done 으로 적힌 자동결제의 기간을 넘긴다. done 과 기간 넘기기를 따로 적던 옛 서버가 그 사이에 멈춘 결제다(지금은
     * {@link BillingRepository#finishRenewal} 이 한 트랜잭션에서 적는다). 넘기지 못했고 이미 그 기간도 아니면 환불 대상으로 알린다.
     */
    private Charge serveRecorded(Payment payment, Instant now) {
        boolean served = repository.advance(payment.subscriptionId(), payment.periodStart(), payment.periodEnd(), now)
                || repository.findById(payment.subscriptionId())
                        .filter(sub -> payment.periodStart().equals(sub.periodStart()) && payment.periodEnd().equals(sub.periodEnd()))
                        .isPresent();
        return served ? Charge.DONE : alertRefund(payment);
    }

    /**
     * 자동결제의 실패를 구독에 반영한다. 승인은 {@link #ask} 가 done 을 적으며 이미 기간을 넘겼다. {@code sub} 는 결제 전에 읽어 둔
     * 구독이고, 실패의 반영(past_due·expired)은 그 구독이 그대로일 때만 된다 — 그 사이 다른 시도가 이 기간을 결제했으면 아무것도 바꾸지
     * 않는다(SOMA-1283).
     */
    void applyRenewal(Subscription sub, Charge charge, Instant now) {
        switch (charge) {
            case FAILED -> {
                int failures = sub.retryCount() + 1;
                if (failures > BillingRules.MAX_RETRIES) {
                    if (repository.expire(sub, now)) {
                        LOG.info("billing subscription expired after retries subscription={}", sub.id());
                    }
                } else {
                    Instant retryAt = now.plus(BillingRules.RETRY_DELAY);
                    // 첫 실패에만 알린다. 실제로 past_due 로 바꾼 쪽만 보내므로 한 기간에 한 통이다.
                    if (repository.markPastDue(sub, failures, retryAt, now) && failures == 1) {
                        mailFailed(sub, retryAt);
                    }
                }
            }
            case DONE, REFUND, UNKNOWN, DEFERRED -> { }
        }
    }

    /**
     * 자동결제 주문 하나를 승인한다. 주문 ID 의 기록을 결과 모름(unknown)으로 먼저 남기고(이미 있으면 그 기록의 결과를 따른다) 그
     * 주문 ID 를 멱등 키로 승인한다. 승인을 기다리다 서버가 멈춰도 기록은 unknown 으로 남아 {@link RenewalWorker} 가 다시
     * 묻는다. 첫 결제는 {@link BillingRepository#openFirstPayment} 로 연다.
     */
    Charge charge(Subscription sub, String orderId, Instant start, Instant end, int attempt) {
        Instant now = clock.instant();
        Payment payment = new Payment(UUID.randomUUID(), sub.id(), sub.userId(), orderId, "renewal", sub.amount(), "unknown",
                start, end, attempt);
        if (!repository.insertPayment(payment)) {
            payment = repository.findPayment(orderId).orElseThrow();
            if ("done".equals(payment.status())) {
                return Charge.DONE;
            }
            if ("failed".equals(payment.status())) {
                return Charge.FAILED;
            }
            // 결과 모름: 이미 토스에 닿았을 수 있는 주문이다.
            return recheck(sub, payment, now);
        }
        return ask(sub, payment, now);
    }

    /**
     * 결과를 모르는 주문을 다시 묻는다(SOMA-1282). 그 주문의 승인 요청은 이미 토스에 닿았을 수 있으므로 토스의 답 없이 failed 로
     * 적지 않는다. 늘 주문 ID 로 토스의 결제를 먼저 조회한다. 승인 주소에 빌링키가 들어가, 카드가 바뀐 뒤 다시 보낸 승인은 토스가 같은
     * 요청으로 보지 않기 때문이다. 토스가 그런 주문이 없다고 할 때만 지금 빌링키로 승인을 다시 요청한다. 탈퇴·해지·만료·다른 창의 첫
     * 결제 거절·스토어 구독 전환으로 키가 지워졌거나 {@link BillingRules#APPROVAL_RETRY_WINDOW} 가 지났으면 조회만 한다.
     */
    Charge recheck(Subscription sub, Payment payment, Instant now) {
        String orderId = payment.orderId();
        AppBillingGateway.Approval found;
        try {
            found = gateway.lookup(orderId);
        } catch (GatewayException e) {
            if (AppBillingGateway.ORDER_NOT_FOUND.equals(e.code()) && sub.sealedBillingKey() != null
                    && now.isBefore(payment.periodStart().plus(BillingRules.APPROVAL_RETRY_WINDOW))) {
                return ask(sub, payment, now);
            }
            // 다시 승인할 수 없으면 주문 없음도 여기다. 조회에 늦게 보이는 것일 수 있어 실패로 단정하지 않는다.
            String code = e.code() != null && GATEWAY_CODE.matcher(e.code()).matches() ? e.code() : "gateway_error";
            repository.finishPayment(orderId, "unknown", null, code, now);
            return Charge.UNKNOWN;
        }
        if (found != null && orderId.equals(found.orderId()) && found.amount() == payment.amount()) {
            if ("DONE".equals(found.status())) {
                return recordDone(sub, payment, found.approvedAt(), now);
            }
            if (found.status() != null && TOSS_NOT_APPROVED.contains(found.status())) {
                repository.finishPayment(orderId, "failed", null, found.status(), now);
                return Charge.FAILED;
            }
        }
        // 다른 주문·다른 금액·취소된 결제·진행 중 상태는 장부가 정할 수 없다. 운영자 몫으로 결과 모름에 남긴다.
        repository.finishPayment(orderId, "unknown", null, "verification_mismatch", now);
        return Charge.UNKNOWN;
    }

    /** 결제내역 메일 주소. 못 읽어도 결제는 막지 않는다. */
    private String receiptEmail(UUID userId) {
        try {
            return repository.email(userId).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("billing_receipt_email_lookup_failed");
            return null;
        }
    }

    /**
     * 같은 주문 ID(=멱등 키)로 승인을 요청하고 결과를 기록한다. 빌링키가 없으면 토스에 묻지 않고 failed 다 — 방금 넣어 아직 승인을
     * 보낸 적 없는 주문만 이 길로 온다. 결과를 모르는 주문은 {@link #recheck} 로 묻는다.
     */
    Charge ask(Subscription sub, Payment payment, Instant now) {
        String orderId = payment.orderId();
        if (sub.sealedBillingKey() == null) {
            repository.finishPayment(orderId, "failed", null, "billing_key_missing", now);
            return Charge.FAILED;
        }
        AppBillingGateway.Approval approval;
        try {
            approval = gateway.approve(secrets.decrypt(sub.sealedBillingKey()), sub.customerKey(), orderId, payment.amount(),
                    planOf(sub, payment).orderName(), receiptEmail(sub.userId()), orderId);
        } catch (GatewayException e) {
            String code = e.code() != null && GATEWAY_CODE.matcher(e.code()).matches() ? e.code() : "gateway_error";
            if (e.outcome() == GatewayException.Outcome.UNKNOWN) {
                repository.finishPayment(orderId, "unknown", null, code, now);
                return Charge.UNKNOWN;
            }
            repository.finishPayment(orderId, "failed", null, code, now);
            return Charge.FAILED;
        }
        if (approval == null || !"DONE".equals(approval.status()) || !orderId.equals(approval.orderId())
                || approval.amount() != payment.amount()) {
            repository.finishPayment(orderId, "unknown", null, "verification_mismatch", now);
            return Charge.UNKNOWN;
        }
        return recordDone(sub, payment, approval.approvedAt(), now);
    }

    /**
     * 승인된 결제를 done 으로 적고 같은 트랜잭션에서 구독 기간으로 만든다. 첫 결제는 구독을 열고 자동결제는 다음 기간으로 넘긴다. 구독
     * 메일은 기간이 됐을 때만 보낸다. 기간이 되지 못했으면(승인을 기다리는 사이 탈퇴·해지·만료됐거나 다른 길로 이미 구독 중) 돈은 이미
     * 나갔다 — 메일 없이 환불 대상으로 알린다(SOMA-1284).
     */
    private Charge recordDone(Subscription sub, Payment payment, String approvedAt, Instant now) {
        PaidEffect effect = "first".equals(payment.kind())
                ? repository.finishFirstPayment(payment, approvedAt, now)
                : repository.finishRenewal(payment, approvedAt, now);
        return switch (effect) {
            case SERVED -> {
                mailPaid(sub, payment, approvedAt, now);
                yield Charge.DONE;
            }
            case UNSERVED -> alertRefund(payment);
            // 먼저 적은 쪽이 메일이나 환불 알림까지 맡았다.
            case ALREADY_DONE -> Charge.DONE;
        };
    }

    /**
     * 돈은 나갔는데 구독 기간이 되지 못한 결제를 사람이 토스 관리자에서 환불하도록 알리고, 알렸다고 적는다. 알리기 전이나 적기 전에
     * 서버가 멈추면 {@link RenewalWorker} 가 다시 집어 여기로 온다. 그래서 같은 주문의 알림이 드물게 한 번 더 갈 수 있다 — 알림을 잃는
     * 것보다 낫다.
     */
    Charge alertRefund(Payment payment) {
        LOG.error("billing payment approved but not served order={} kind={}", payment.orderId(), payment.kind());
        refunds.refundNeeded(new RefundNotifier.Refund(payment.orderId(), payment.amount()));
        repository.markRefundAlerted(payment.orderId(), clock.instant());
        return Charge.REFUND;
    }

    /** 여러 번 물어도 결과를 모르는 결제를 사람이 토스 관리자에서 확인하도록 알린다. 알린 뒤에도 {@link RenewalWorker} 는 계속 묻는다. */
    void alertUnknown(Payment payment) {
        LOG.error("billing payment result still unknown order={} kind={}", payment.orderId(), payment.kind());
        refunds.resultUnknown(new RefundNotifier.Refund(payment.orderId(), payment.amount()));
    }

    /** 결제한 요금제. 결과를 모르는 사이에 구독 줄의 요금제와 금액이 바뀔 수 있어 결제 기록의 금액을 따른다. */
    private static BillingRules.Plan planOf(Subscription sub, Payment payment) {
        return BillingRules.Plan.ofAmount(payment.amount(), sub.plan());
    }

    /**
     * 구독 기간이 된 결제의 구독 메일을 보낸다(SOMA-961). done 을 적은 요청만 부르므로 같은 주문은 여기를 한 번만 지난다. 메일 주소가
     * 없거나 무엇이 실패해도 결제 결과는 그대로다.
     */
    private void mailPaid(Subscription sub, Payment paid, String approvedAt, Instant now) {
        try {
            Optional<String> email = repository.email(sub.userId());
            if (email.isEmpty() || email.get().isBlank()) {
                return;
            }
            Instant paidAt = now;
            if (approvedAt != null) {
                try {
                    paidAt = java.time.OffsetDateTime.parse(approvedAt).toInstant();
                } catch (java.time.format.DateTimeParseException ignored) {
                    // 토스 시각 모양이 다르면 서버 시각을 쓴다.
                }
            }
            mailer.paymentDone(new BillingMailer.PaidMail(email.get().strip(), repository.displayName(sub.userId()).orElse(null),
                    "first".equals(paid.kind()), paid.orderId(), paid.amount(), sub.cardCompany(), sub.cardNumber(), paidAt,
                    paid.periodStart(), paid.periodEnd(), planOf(sub, paid)));
        } catch (RuntimeException e) {
            LOG.warn("billing_mail_prepare_failed order={}", paid.orderId());
        }
    }

    /** 자동결제가 처음 거절됐다고 알린다. 메일 주소가 없거나 무엇이 실패해도 재시도는 그대로 한다. */
    private void mailFailed(Subscription sub, Instant retryAt) {
        try {
            Optional<String> email = repository.email(sub.userId());
            if (email.isEmpty() || email.get().isBlank()) {
                return;
            }
            mailer.paymentFailed(new BillingMailer.FailedMail(email.get().strip(), repository.displayName(sub.userId()).orElse(null),
                    BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1), sub.amount(), sub.cardCompany(), sub.cardNumber(),
                    retryAt, sub.plan()));
        } catch (RuntimeException e) {
            LOG.warn("billing_mail_prepare_failed subscription={}", sub.id());
        }
    }

    enum Charge {
        DONE,
        /** 승인됐지만 구독 기간이 되지 못해 환불 대상으로 알렸다. */
        REFUND,
        FAILED,
        UNKNOWN,
        /** 앞선 결제를 환불했는지 확인하지 못해 결제하지 않았다. 결제 기록도 구독도 그대로다({@link #renew}). */
        DEFERRED
    }
}
