package com.acttub.actingapi.billing.billing;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.BillingRepository.Checkout;
import com.acttub.actingapi.billing.billing.BillingRepository.FirstPaymentOpening;
import com.acttub.actingapi.billing.billing.BillingRepository.PaidEffect;
import com.acttub.actingapi.billing.billing.BillingRepository.Payment;
import com.acttub.actingapi.billing.billing.BillingRepository.StoreSave;
import com.acttub.actingapi.billing.billing.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.BillingRepository.UnknownPayment;
import com.acttub.actingapi.billing.billing.BillingRules.Status;

/** 단위 테스트용 장부. 저장소 SQL 의 조건부 갱신을 같은 조건으로 흉내 낸다. */
class InMemoryBillingRepository {
    final BillingRepository ledger = mock(BillingRepository.class, delegatesTo(this));
    final Map<UUID, Subscription> subscriptions = new LinkedHashMap<>();
    final Map<String, Checkout> checkouts = new LinkedHashMap<>();
    final Map<String, String> checkoutStatus = new LinkedHashMap<>();
    final Map<String, Payment> payments = new LinkedHashMap<>();
    final Map<UUID, Instant> leases = new LinkedHashMap<>();
    final Map<UUID, java.util.List<Instant[]>> grants = new LinkedHashMap<>();

    public Optional<Subscription> find(UUID userId) {
        return subscriptions.values().stream().filter(s -> s.userId().equals(userId)).findFirst();
    }

    public Optional<Subscription> findById(UUID subscriptionId) {
        return Optional.ofNullable(subscriptions.get(subscriptionId));
    }

    /** 테스트용 스토어(apple·google) 구독 한 줄. */
    UUID storeSubscription(UUID userId, String provider, Status status, Instant periodEnd) {
        UUID id = UUID.randomUUID();
        subscriptions.put(id, new Subscription(id, userId, status, null, null, null, null, BillingRules.AMOUNT,
                periodEnd == null ? null : periodEnd.minusSeconds(86400L * 30), periodEnd, null, 0, null, provider, BillingRules.Plan.MONTHLY));
        return id;
    }

    /** 테스트용 Pro 기간 부여. */
    void grant(UUID userId, Instant from, Instant to) {
        grants.computeIfAbsent(userId, k -> new java.util.ArrayList<>()).add(new Instant[] {from, to});
    }

    public Optional<Instant> grantEnd(UUID userId, Instant now) {
        return grants.getOrDefault(userId, java.util.List.of()).stream()
                .filter(g -> !g[0].isAfter(now) && g[1].isAfter(now)).map(g -> g[1]).max(Instant::compareTo);
    }

    final Map<UUID, String> emails = new LinkedHashMap<>();
    final Map<UUID, String> nicknames = new LinkedHashMap<>();

    public Optional<String> displayName(UUID userId) {
        return Optional.ofNullable(nicknames.get(userId));
    }

    public Optional<String> email(UUID userId) {
        return Optional.ofNullable(emails.get(userId));
    }

    public void openCheckout(Checkout checkout) {
        checkouts.put(checkout.stateHash(), checkout);
        checkoutStatus.put(checkout.stateHash(), "open");
    }

    public Optional<Checkout> claimCheckout(String stateHash, Instant now) {
        Optional<Checkout> open = findOpenCheckout(stateHash, now);
        open.ifPresent(c -> checkoutStatus.put(stateHash, "processing"));
        return open;
    }

    public Optional<Checkout> findOpenCheckout(String stateHash, Instant now) {
        Checkout checkout = checkouts.get(stateHash);
        if (checkout == null || !"open".equals(checkoutStatus.get(stateHash)) || !checkout.expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(checkout);
    }

    public void finishCheckout(UUID checkoutId, String status, String resultCode, Instant now) {
        checkouts.values().stream().filter(c -> c.id().equals(checkoutId)).findFirst()
                .ifPresent(c -> checkoutStatus.put(c.stateHash(), status));
    }

    public UUID saveCard(UUID userId, String customerKey, String sealedBillingKey, String cardCompany, String cardNumber,
            Instant now) {
        Optional<Subscription> existing = find(userId);
        if (existing.isEmpty()) {
            UUID id = UUID.randomUUID();
            subscriptions.put(id, new Subscription(id, userId, Status.EXPIRED, customerKey, sealedBillingKey, cardCompany,
                    cardNumber, BillingRules.AMOUNT, null, null, null, 0, null, "toss", BillingRules.Plan.MONTHLY));
            return id;
        }
        Subscription s = existing.get();
        if (!s.toss() && s.status() != Status.EXPIRED) {
            return null;
        }
        put(new Subscription(s.id(), userId, s.status(), customerKey, sealedBillingKey, cardCompany, cardNumber,
                s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), s.nextRetryAt(), "toss", s.plan()));
        return s.id();
    }

    public FirstPaymentOpening openFirstPayment(Payment payment, BillingRules.Plan plan, Instant now) {
        if (inactiveUsers.contains(payment.userId())) {
            return FirstPaymentOpening.WITHDRAWN;
        }
        Subscription s = subscriptions.get(payment.subscriptionId());
        if (!s.toss() || s.status() != Status.EXPIRED) {
            return FirstPaymentOpening.SUBSCRIBED;
        }
        if (hasUnresolvedPayment(payment.userId())) {
            return FirstPaymentOpening.PENDING;
        }
        put(new Subscription(s.id(), s.userId(), s.status(), s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), plan.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), s.nextRetryAt(),
                s.provider(), plan));
        insertPayment(payment);
        return FirstPaymentOpening.OPENED;
    }

    public PaidEffect finishFirstPayment(Payment payment, String approvedAt, Instant now) {
        if ("done".equals(payments.get(payment.orderId()).status())) {
            return PaidEffect.ALREADY_DONE;
        }
        finishPayment(payment.orderId(), "done", approvedAt, null, now);
        Subscription s = subscriptions.get(payment.subscriptionId());
        if (inactiveUsers.contains(s.userId()) || !s.toss() || s.status() != Status.EXPIRED) {
            return PaidEffect.UNSERVED;
        }
        put(new Subscription(s.id(), s.userId(), Status.ACTIVE, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), payment.periodStart(), payment.periodEnd(), null, 0, null, s.provider(), s.plan()));
        effects.put(payment.orderId(), "served");
        return PaidEffect.SERVED;
    }

    public PaidEffect finishRenewal(Payment payment, String approvedAt, Instant now) {
        if ("done".equals(payments.get(payment.orderId()).status())) {
            return PaidEffect.ALREADY_DONE;
        }
        finishPayment(payment.orderId(), "done", approvedAt, null, now);
        if (!advance(payment.subscriptionId(), payment.periodStart(), payment.periodEnd(), now)) {
            return PaidEffect.UNSERVED;
        }
        effects.put(payment.orderId(), "served");
        return PaidEffect.SERVED;
    }

    public boolean advance(UUID id, Instant periodStart, Instant periodEnd, Instant now) {
        Subscription s = subscriptions.get(id);
        if (!s.toss() || s.status() == Status.EXPIRED || !periodStart.equals(s.periodEnd())) {
            return false;
        }
        Status next = s.status() == Status.CANCELED ? Status.CANCELED : Status.ACTIVE;
        put(new Subscription(id, s.userId(), next, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), periodStart, periodEnd, s.canceledAt(), 0, null, s.provider(), s.plan()));
        return true;
    }

    public boolean markPastDue(Subscription read, int retryCount, Instant nextRetryAt, Instant now) {
        Subscription s = subscriptions.get(read.id());
        if ((s.status() != Status.ACTIVE && s.status() != Status.PAST_DUE) || !sameAsRead(s, read)) {
            return false;
        }
        put(new Subscription(s.id(), s.userId(), Status.PAST_DUE, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), retryCount, nextRetryAt, s.provider(), s.plan()));
        return true;
    }

    public boolean expire(Subscription read, Instant now) {
        Subscription s = subscriptions.get(read.id());
        if (!sameAsRead(s, read)) {
            return false;
        }
        put(new Subscription(s.id(), s.userId(), Status.EXPIRED, s.customerKey(), null, s.cardCompany(), s.cardNumber(),
                s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), null, s.provider(), s.plan()));
        return true;
    }

    /** 저장소 SQL 의 읽어 둔 값 조건(상태·기간 끝·재시도 횟수)과 같다. */
    private static boolean sameAsRead(Subscription now, Subscription read) {
        return now.status() == read.status() && java.util.Objects.equals(now.periodEnd(), read.periodEnd())
                && now.retryCount() == read.retryCount();
    }

    public void dropUnpaidKey(UUID id, Instant now) {
        Subscription s = subscriptions.get(id);
        if (s == null || s.status() != Status.EXPIRED) {
            return;
        }
        put(new Subscription(id, s.userId(), s.status(), s.customerKey(), null, s.cardCompany(), s.cardNumber(),
                s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), s.nextRetryAt(), s.provider(), s.plan()));
    }

    public boolean cancel(UUID id, Instant now) {
        Subscription s = subscriptions.get(id);
        if (!s.toss() || s.status() != Status.ACTIVE) {
            return false;
        }
        put(new Subscription(id, s.userId(), Status.CANCELED, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), s.periodStart(), s.periodEnd(), now, s.retryCount(), s.nextRetryAt(), s.provider(), s.plan()));
        return true;
    }

    public Optional<UUID> claimDue(Instant now, Duration lease) {
        return subscriptions.values().stream()
                .filter(s -> s.toss() && (((s.status() == Status.ACTIVE || s.status() == Status.CANCELED)
                        && s.periodEnd() != null && !s.periodEnd().isAfter(now))
                        || (s.status() == Status.PAST_DUE && s.nextRetryAt() != null && !s.nextRetryAt().isAfter(now))))
                .filter(s -> leases.get(s.id()) == null || leases.get(s.id()).isBefore(now))
                .filter(s -> payments.values().stream().noneMatch(p -> p.subscriptionId().equals(s.id())
                        && unresolved(p)))
                .findFirst()
                .map(s -> {
                    leases.put(s.id(), now.plus(lease));
                    return s.id();
                });
    }

    public boolean claim(UUID id, Instant now, Duration lease) {
        if (leases.get(id) != null && !leases.get(id).isBefore(now)) {
            return false;
        }
        leases.put(id, now.plus(lease));
        return true;
    }

    public void release(UUID id) {
        leases.remove(id);
    }

    public boolean insertPayment(Payment payment) {
        if (payments.containsKey(payment.orderId())) {
            return false;
        }
        payments.put(payment.orderId(), payment);
        return true;
    }

    public Optional<Payment> findPayment(String orderId) {
        return Optional.ofNullable(payments.get(orderId));
    }

    public boolean hasUnresolvedPayment(UUID userId) {
        return payments.values().stream()
                .anyMatch(p -> p.userId().equals(userId) && unresolved(p));
    }

    /** 저장소 SQL 의 {@code status NOT IN ('done','failed')} 와 같다. */
    private static boolean unresolved(Payment payment) {
        return !"done".equals(payment.status()) && !"failed".equals(payment.status());
    }

    public Optional<Payment> lastPayment(UUID subscriptionId, Instant periodStart) {
        return payments.values().stream()
                .filter(p -> p.subscriptionId().equals(subscriptionId) && p.periodStart().equals(periodStart))
                .max(Comparator.comparingInt(Payment::attempt));
    }

    public Optional<Payment> lastServedPayment(UUID subscriptionId) {
        return payments.values().stream()
                .filter(p -> p.subscriptionId().equals(subscriptionId) && "done".equals(p.status())
                        && "served".equals(effects.getOrDefault(p.orderId(), "served")))
                .max(Comparator.comparing(Payment::periodStart).thenComparing(Payment::attempt));
    }

    public void finishPayment(String orderId, String status, String approvedAt, String failureCode, Instant now) {
        Payment p = payments.get(orderId);
        if (p == null || "done".equals(p.status())) {
            return;
        }
        payments.put(orderId, new Payment(p.id(), p.subscriptionId(), p.userId(), p.orderId(), p.kind(), p.amount(),
                status, p.periodStart(), p.periodEnd(), p.attempt()));
        if ("done".equals(status)) {
            effects.put(orderId, "pending");
        }
        touched.put(orderId, now);
    }

    final Map<String, Integer> checks = new LinkedHashMap<>();

    /** 기다리는 시간은 보지 않는다 — 결과를 모르는 결제가 있으면 늘 집는다. */
    public Optional<UnknownPayment> claimUnknownPayment(Instant now, Duration quietFor, int maxChecks, Duration stuckQuietFor) {
        return payments.values().stream().filter(InMemoryBillingRepository::unresolved).findFirst()
                .map(p -> new UnknownPayment(p, checks.merge(p.orderId(), 1, Integer::sum)));
    }

    /** 결제 기록의 effect 칸(SOMA-1284) — done 으로 적힌 결제만 있다. */
    final Map<String, String> effects = new LinkedHashMap<>();
    /** 결제 기록의 updated_at. */
    final Map<String, Instant> touched = new LinkedHashMap<>();

    public void markRefundAlerted(String orderId, Instant now) {
        if ("pending".equals(effects.get(orderId))) {
            effects.put(orderId, "refund");
            touched.put(orderId, now);
        }
    }

    public Optional<Payment> claimUnsettledPayment(Instant now, Duration quietFor) {
        Optional<Payment> found = payments.values().stream()
                .filter(p -> "pending".equals(effects.get(p.orderId())) && touched.get(p.orderId()).isBefore(now.minus(quietFor)))
                .findFirst();
        found.ifPresent(p -> touched.put(p.orderId(), now));
        return found;
    }

    // ── 스토어 구독 ────────────────────────────────────────────────
    /** 스토어 거래 ID 기록(유일하지 않음)과 마지막으로 쓴 상태를 읽기 시작한 시각. */
    final Map<UUID, String> storeTransactions = new LinkedHashMap<>();
    final Map<UUID, Instant> storeReadAt = new LinkedHashMap<>();
    /** 탈퇴처럼 활성 사용자가 아닌 사람. 이 사람에게는 스토어 줄을 쓰지 않는다. */
    final java.util.Set<UUID> inactiveUsers = new java.util.HashSet<>();
    int storeWrites;

    public StoreSave saveStore(UUID userId, StoreState state, Instant readAt) {
        if (inactiveUsers.contains(userId)) {
            return StoreSave.BLOCKED;
        }
        Optional<Subscription> existing = find(userId);
        boolean live = state.status() == Status.ACTIVE || state.status() == Status.CANCELED;
        if (existing.isPresent() && existing.get().toss() && existing.get().status() != Status.EXPIRED
                && !(existing.get().status() == Status.PAST_DUE && live)) {
            return StoreSave.BLOCKED;
        }
        if (existing.isPresent() && readLater(existing.get().id(), readAt)) {
            return StoreSave.BLOCKED;
        }
        UUID id = existing.map(Subscription::id).orElseGet(UUID::randomUUID);
        put(new Subscription(id, userId, state.status(), null, null, null, null, BillingRules.storeAmount(state.productId()),
                state.periodStart(), state.periodEnd(), state.canceledAt(), 0, null, state.provider(),
                BillingRules.Plan.ofStoreProduct(state.productId())));
        storeTransactions.put(id, state.storeTransactionId());
        storeReadAt.put(id, readAt);
        storeWrites++;
        return StoreSave.SAVED;
    }

    public boolean expireStore(UUID userId, Instant readAt) {
        Optional<Subscription> existing = find(userId);
        if (existing.isEmpty() || existing.get().toss() || existing.get().status() == Status.EXPIRED
                || readLater(existing.get().id(), readAt)) {
            return false;
        }
        Subscription s = existing.get();
        put(new Subscription(s.id(), s.userId(), Status.EXPIRED, null, null, null, null, s.amount(), s.periodStart(),
                s.periodEnd(), null, 0, null, s.provider(), s.plan()));
        storeReadAt.put(s.id(), readAt);
        return true;
    }

    private boolean readLater(UUID subscriptionId, Instant readAt) {
        Instant saved = storeReadAt.get(subscriptionId);
        return saved != null && saved.isAfter(readAt);
    }

    private void put(Subscription s) {
        subscriptions.put(s.id(), s);
    }
}
