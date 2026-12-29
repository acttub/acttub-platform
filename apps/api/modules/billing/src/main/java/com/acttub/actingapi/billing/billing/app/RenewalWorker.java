package com.acttub.actingapi.billing.billing.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.app.BillingRepository.Payment;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.app.BillingRepository.UnknownPayment;
import com.acttub.actingapi.billing.billing.app.SubscriptionService.Charge;
import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 자동결제(SOMA-818). 구독의 요금제 주기(월 구독은 매월, 연 구독은 매년, SOMA-1068)와 장부 금액으로 청구한다. 스케줄러가 {@link #runOnce()} 를 할 일이 없을 때까지 부른다. 한 번에 구독 하나를
 * {@code FOR UPDATE SKIP LOCKED} 로 점유하므로 서버가 둘 떠 있어도(무중단 배포) 같은 구독을 함께 결제하지 않고,
 * 점유가 풀리지 않은 채 죽어도 {@link SubscriptionService#RENEWAL_LEASE} 뒤에 다시 집힌다. 그때도 주문 ID 가 같아 두 번 결제되지 않는다.
 *
 * <ul>
 *   <li>active·기간 끝남 → 다음 기간 결제. 성공하면 기간을 넘기고, 거절되면 past_due(재시도 1회째)다. 앞선 결제를 토스에서
 *   환불했으면 결제하지 않고 expired 다.</li>
 *   <li>past_due·재시도 시각 → 다시 결제. {@link BillingRules#MAX_RETRIES} 번 더 실패하면 expired.</li>
 *   <li>canceled·기간 끝남 → expired(빌링키 삭제). 결제하지 않는다.</li>
 *   <li>결과를 모르는 결제 → 그 구독을 같은 점유로 집고 주문 ID 로 토스의 결제를 조회한다(토스에 없는 주문일 때만 지금 빌링키로
 *   승인을 다시 요청한다). 성공이면 그 결제의 효과(첫 결제면 active, 자동결제면 다음 기간)를 낸다.</li>
 *   <li>승인됐지만 구독 기간이 되지 못했는데 환불 알림을 적지 않은 결제(알리기 전에 서버가 멈춤) → 환불 대상으로 알린다(SOMA-1284).</li>
 * </ul>
 */
public class RenewalWorker {
    private static final Logger LOG = LoggerFactory.getLogger(RenewalWorker.class);
    /** 결과를 모르는 결제는 마지막으로 물은 뒤 이만큼 지나서 다시 묻는다. */
    static final Duration UNKNOWN_QUIET = Duration.ofMinutes(10);
    /** {@link BillingRules#MAX_UNKNOWN_CHECKS} 번 물어도 결과를 모르는 결제는 이만큼 지날 때마다 다시 묻는다. */
    static final Duration STUCK_QUIET = Duration.ofDays(1);
    /**
     * 구독 기간이 되지 못한 승인 결제는 마지막으로 고친 뒤 이만큼 지나서 집는다(SOMA-1284). 살아 있는 서버는 done 을 적은 바로 뒤에
     * 환불 대상으로 알리므로 그때까지 남은 결제는 알리기 전에 멈춘 서버의 것이다.
     */
    static final Duration UNSETTLED_QUIET = Duration.ofMinutes(10);

    private final SubscriptionService service;
    private final BillingRepository repository;
    private final Clock clock;

    public RenewalWorker(SubscriptionService service, BillingRepository repository, Clock clock) {
        this.service = service;
        this.repository = repository;
        this.clock = clock;
    }

    /** 일 하나를 했으면 true. 결제 기능이 닫혀 있으면 아무것도 하지 않는다. */
    public boolean runOnce() {
        if (!service.webOpen()) {
            // 토스 자동결제는 웹 결제가 열려 있을 때만 돈다. 닫혀 있으면 결제 요청이 나가지 않는다.
            return false;
        }
        Instant now = clock.instant();
        Optional<UUID> due = repository.claimDue(now, SubscriptionService.RENEWAL_LEASE);
        if (due.isPresent()) {
            boolean deferred = false;
            try {
                deferred = process(due.get(), now) == Charge.DEFERRED;
            } finally {
                if (!deferred) {
                    repository.release(due.get());
                }
            }
            // 미룬 구독은 점유를 남긴다. 풀면 이번 주기에 같은 구독을 되풀이해 집는다. 점유가 지난 다음 주기에 다시 집힌다.
            return true;
        }
        Optional<UnknownPayment> unknown =
                repository.claimUnknownPayment(now, UNKNOWN_QUIET, BillingRules.MAX_UNKNOWN_CHECKS, STUCK_QUIET);
        if (unknown.isPresent()) {
            Payment payment = unknown.get().payment();
            Charge charge = reconcile(payment, now);
            if (charge == Charge.UNKNOWN && unknown.get().checks() == BillingRules.MAX_UNKNOWN_CHECKS) {
                service.alertUnknown(payment);
            }
            return true;
        }
        Optional<Payment> unsettled = repository.claimUnsettledPayment(now, UNSETTLED_QUIET);
        if (unsettled.isPresent()) {
            service.alertRefund(unsettled.get());
            return true;
        }
        return false;
    }

    /** @return 결제를 시도한 결과. 결제할 일이 없었으면 null */
    Charge process(UUID subscriptionId, Instant now) {
        Subscription sub = repository.findById(subscriptionId).orElse(null);
        if (sub == null || !sub.toss()) {
            // 스토어 구독은 스토어 알림이 갱신한다 — 스케줄러가 건드리지 않는다.
            return null;
        }
        switch (sub.status()) {
            case CANCELED -> {
                if (sub.periodEnd() == null || !now.isBefore(sub.periodEnd())) {
                    repository.expire(sub, now);
                }
            }
            case ACTIVE -> {
                if (sub.periodEnd() != null && !now.isBefore(sub.periodEnd())) {
                    Charge charge = service.renew(sub, now);
                    LOG.info("billing renewal subscription={} result={}", sub.id(), charge);
                    return charge;
                }
            }
            case PAST_DUE -> {
                if (sub.nextRetryAt() == null || !now.isBefore(sub.nextRetryAt())) {
                    Charge charge = service.renew(sub, now);
                    LOG.info("billing retry subscription={} attempt={} result={}", sub.id(), sub.retryCount() + 1, charge);
                    return charge;
                }
            }
            case EXPIRED -> { }
        }
        return null;
    }

    /**
     * 결과를 모르는 결제를 다시 묻고 그 효과를 낸다. 자동결제와 카드 바꾸기의 즉시 재시도와 같은 점유를 잡는다 — 묻고 반영하는
     * 사이에 다른 시도가 같은 구독을 결제하지 않게 한다(SOMA-1283). 다른 쪽이 쥐고 있으면 이번에는 묻지 않고,
     * 집을 때 미룬 시각({@link #UNKNOWN_QUIET}) 뒤에 다시 집는다(이때도 결과는 UNKNOWN 이다).
     */
    Charge reconcile(Payment payment, Instant now) {
        if (!repository.claim(payment.subscriptionId(), now, SubscriptionService.RENEWAL_LEASE)) {
            return Charge.UNKNOWN;
        }
        try {
            return reconcileClaimed(payment, now);
        } finally {
            repository.release(payment.subscriptionId());
        }
    }

    private Charge reconcileClaimed(Payment payment, Instant now) {
        Subscription sub = repository.findById(payment.subscriptionId()).orElseThrow();
        Charge charge = service.recheck(sub, payment, now);
        LOG.info("billing unknown payment rechecked order={} result={}", payment.orderId(), charge);
        if ("first".equals(payment.kind())) {
            // 승인이면 ask 가 done 을 적으며 구독을 열었다(열 수 없으면 환불 알림).
            if (charge == Charge.FAILED && sub.status() == Status.EXPIRED) {
                repository.dropUnpaidKey(sub.id(), now);
            }
            return charge;
        }
        // 자동결제의 실패는 이 결제가 지금 기간의 다음 기간 것일 때만 반영한다. 승인은 ask 가 done 을 적으며 이미 반영했다.
        if (payment.periodStart().equals(sub.periodEnd())) {
            service.applyRenewal(sub, charge, now);
        }
        return charge;
    }
}
