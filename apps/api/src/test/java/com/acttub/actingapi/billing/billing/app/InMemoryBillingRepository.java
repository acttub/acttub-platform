package com.acttub.actingapi.billing.billing.app;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Status;
import com.acttub.actingapi.billing.billing.domain.StoreState;

/** 단위 테스트용 장부. 저장소 SQL 의 조건부 갱신을 같은 조건으로 흉내 낸다. */
class InMemoryBillingRepository implements BillingRepository {
    final Map<UUID, Subscription> subscriptions = new LinkedHashMap<>();
    final Map<String, Checkout> checkouts = new LinkedHashMap<>();
    final Map<String, String> checkoutStatus = new LinkedHashMap<>();
    final Map<String, Payment> payments = new LinkedHashMap<>();
    final Map<UUID, Instant> leases = new LinkedHashMap<>();
    final Map<UUID, java.util.List<Instant[]>> grants = new LinkedHashMap<>();

    @Override
    public Optional<Subscription> find(UUID userId) {
        return subscriptions.values().stream().filter(s -> s.userId().equals(userId)).findFirst();
    }

    @Override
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

    @Override
    public Optional<Instant> grantEnd(UUID userId, Instant now) {
        return grants.getOrDefault(userId, java.util.List.of()).stream()
                .filter(g -> !g[0].isAfter(now) && g[1].isAfter(now)).map(g -> g[1]).max(Instant::compareTo);
    }

    final Map<UUID, Instant> signups = new LinkedHashMap<>();
    final Map<UUID, String> emails = new LinkedHashMap<>();
    final Map<UUID, String> nicknames = new LinkedHashMap<>();
    int signupReads;
    Instant termsV2;
    int termsReads;

    @Override
    public Optional<Instant> termsV2PublishedAt() {
        termsReads++;
        return Optional.ofNullable(termsV2);
    }

    @Override
    public Optional<String> displayName(UUID userId) {
        return Optional.ofNullable(nicknames.get(userId));
    }

    @Override
    public Optional<String> email(UUID userId) {
        return Optional.ofNullable(emails.get(userId));
    }

    @Override
    public Optional<Instant> signedUpAt(UUID userId) {
        signupReads++;
        return Optional.ofNullable(signups.get(userId));
    }

    @Override
    public void openCheckout(Checkout checkout) {
        checkouts.put(checkout.stateHash(), checkout);
        checkoutStatus.put(checkout.stateHash(), "open");
    }

    @Override
    public Optional<Checkout> claimCheckout(String stateHash, Instant now) {
        Optional<Checkout> open = findOpenCheckout(stateHash, now);
        open.ifPresent(c -> checkoutStatus.put(stateHash, "processing"));
        return open;
    }

    @Override
    public Optional<Checkout> findOpenCheckout(String stateHash, Instant now) {
        Checkout checkout = checkouts.get(stateHash);
        if (checkout == null || !"open".equals(checkoutStatus.get(stateHash)) || !checkout.expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(checkout);
    }

    @Override
    public void finishCheckout(UUID checkoutId, String status, String resultCode, Instant now) {
        checkouts.values().stream().filter(c -> c.id().equals(checkoutId)).findFirst()
                .ifPresent(c -> checkoutStatus.put(c.stateHash(), status));
    }

    @Override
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
        put(new Subscription(s.id(), userId, s.status(), customerKey, sealedBillingKey, cardCompany, cardNumber,
                s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), s.nextRetryAt(), s.provider(), s.plan()));
        return s.id();
    }

    @Override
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

    @Override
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

    @Override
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

    @Override
    public boolean advance(UUID id, Instant periodStart, Instant periodEnd, Instant now) {
        Subscription s = subscriptions.get(id);
        if (s.status() == Status.EXPIRED || !periodStart.equals(s.periodEnd())) {
            return false;
        }
        Status next = s.status() == Status.CANCELED ? Status.CANCELED : Status.ACTIVE;
        put(new Subscription(id, s.userId(), next, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), periodStart, periodEnd, s.canceledAt(), 0, null, s.provider(), s.plan()));
        return true;
    }

    @Override
    public boolean markPastDue(Subscription read, int retryCount, Instant nextRetryAt, Instant now) {
        Subscription s = subscriptions.get(read.id());
        if ((s.status() != Status.ACTIVE && s.status() != Status.PAST_DUE) || !sameAsRead(s, read)) {
            return false;
        }
        put(new Subscription(s.id(), s.userId(), Status.PAST_DUE, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), retryCount, nextRetryAt, s.provider(), s.plan()));
        return true;
    }

    @Override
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

    @Override
    public void dropUnpaidKey(UUID id, Instant now) {
        Subscription s = subscriptions.get(id);
        if (s == null || s.status() != Status.EXPIRED) {
            return;
        }
        put(new Subscription(id, s.userId(), s.status(), s.customerKey(), null, s.cardCompany(), s.cardNumber(),
                s.amount(), s.periodStart(), s.periodEnd(), s.canceledAt(), s.retryCount(), s.nextRetryAt(), s.provider(), s.plan()));
    }

    @Override
    public boolean cancel(UUID id, Instant now) {
        Subscription s = subscriptions.get(id);
        if (s.status() != Status.ACTIVE) {
            return false;
        }
        put(new Subscription(id, s.userId(), Status.CANCELED, s.customerKey(), s.sealedBillingKey(), s.cardCompany(),
                s.cardNumber(), s.amount(), s.periodStart(), s.periodEnd(), now, s.retryCount(), s.nextRetryAt(), s.provider(), s.plan()));
        return true;
    }

    @Override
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

    @Override
    public boolean claim(UUID id, Instant now, Duration lease) {
        if (leases.get(id) != null && !leases.get(id).isBefore(now)) {
            return false;
        }
        leases.put(id, now.plus(lease));
        return true;
    }

    @Override
    public void release(UUID id) {
        leases.remove(id);
    }

    @Override
    public boolean insertPayment(Payment payment) {
        if (payments.containsKey(payment.orderId())) {
            return false;
        }
        payments.put(payment.orderId(), payment);
        return true;
    }

    @Override
    public Optional<Payment> findPayment(String orderId) {
        return Optional.ofNullable(payments.get(orderId));
    }

    @Override
    public boolean hasUnresolvedPayment(UUID userId) {
        return payments.values().stream()
                .anyMatch(p -> p.userId().equals(userId) && unresolved(p));
    }

    /** 저장소 SQL 의 {@code status NOT IN ('done','failed')} 와 같다. */
    private static boolean unresolved(Payment payment) {
        return !"done".equals(payment.status()) && !"failed".equals(payment.status());
    }

    @Override
    public Optional<Payment> lastPayment(UUID subscriptionId, Instant periodStart) {
        return payments.values().stream()
                .filter(p -> p.subscriptionId().equals(subscriptionId) && p.periodStart().equals(periodStart))
                .max(Comparator.comparingInt(Payment::attempt));
    }

    @Override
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

    @Override
    public Optional<Payment> claimUnknownPayment(Instant now, Duration quietFor, int maxChecks) {
        List<Payment> unknown = new ArrayList<>(payments.values().stream()
                .filter(InMemoryBillingRepository::unresolved).toList());
        return unknown.isEmpty() ? Optional.empty() : Optional.of(unknown.get(0));
    }

    /** 결제 기록의 effect 칸(SOMA-1284) — done 으로 적힌 결제만 있다. */
    final Map<String, String> effects = new LinkedHashMap<>();
    /** 결제 기록의 updated_at. */
    final Map<String, Instant> touched = new LinkedHashMap<>();

    @Override
    public void markRefundAlerted(String orderId, Instant now) {
        if ("pending".equals(effects.get(orderId))) {
            effects.put(orderId, "refund");
            touched.put(orderId, now);
        }
    }

    @Override
    public Optional<Payment> claimUnsettledPayment(Instant now, Duration quietFor) {
        Optional<Payment> found = payments.values().stream()
                .filter(p -> "pending".equals(effects.get(p.orderId())) && touched.get(p.orderId()).isBefore(now.minus(quietFor)))
                .findFirst();
        found.ifPresent(p -> touched.put(p.orderId(), now));
        return found;
    }

    // ── 스토어 구독 ────────────────────────────────────────────────
    /** 스토어 거래 ID 기록(유일하지 않음)과 마지막으로 쓴 시각 — 멱등 확인용. */
    final Map<UUID, String> storeTransactions = new LinkedHashMap<>();
    final Map<UUID, Instant> storeUpdatedAt = new LinkedHashMap<>();
    /** 탈퇴처럼 활성 사용자가 아닌 사람. 이 사람에게는 스토어 줄을 쓰지 않는다. */
    final java.util.Set<UUID> inactiveUsers = new java.util.HashSet<>();
    int storeWrites;

    /** 사람별 RevenueCat 조회 순번: [매긴 순번, 반영한 순번](billing_store_reads). */
    final Map<UUID, long[]> storeReads = new LinkedHashMap<>();

    @Override
    public java.util.OptionalLong issueStoreRead(UUID userId) {
        if (inactiveUsers.contains(userId)) {
            return java.util.OptionalLong.empty();
        }
        return java.util.OptionalLong.of(++storeReads.computeIfAbsent(userId, k -> new long[2])[0]);
    }

    @Override
    public boolean settleStoreRead(UUID userId, long ticket) {
        long[] read = storeReads.get(userId);
        if (inactiveUsers.contains(userId) || read == null || read[1] >= ticket || ticket > read[0]) {
            return false;
        }
        read[1] = ticket;
        return true;
    }

    @Override
    public StoreSave saveStore(UUID userId, StoreState state, Instant now, long ticket) {
        if (inactiveUsers.contains(userId)) {
            return StoreSave.BLOCKED;
        }
        if (!settleStoreRead(userId, ticket)) {
            return StoreSave.STALE;
        }
        Optional<Subscription> existing = find(userId);
        if (existing.isPresent() && existing.get().toss() && existing.get().status() != Status.EXPIRED) {
            return StoreSave.BLOCKED;
        }
        if (existing.isEmpty() && state.status() == Status.EXPIRED) {
            return StoreSave.BLOCKED;
        }
        UUID id = existing.map(Subscription::id).orElseGet(UUID::randomUUID);
        put(new Subscription(id, userId, state.status(), null, null, null, null, BillingRules.storeAmount(state.productId()),
                state.periodStart(), state.periodEnd(), state.canceledAt(), 0, null, state.provider(),
                BillingRules.Plan.ofStoreProduct(state.productId())));
        storeTransactions.put(id, state.storeTransactionId());
        storeUpdatedAt.put(id, now);
        storeWrites++;
        return StoreSave.SAVED;
    }

    @Override
    public boolean expireStore(UUID userId, Instant now, long ticket) {
        if (!settleStoreRead(userId, ticket)) {
            return false;
        }
        Optional<Subscription> existing = find(userId);
        if (existing.isEmpty() || existing.get().toss() || existing.get().status() == Status.EXPIRED) {
            return false;
        }
        Subscription s = existing.get();
        put(new Subscription(s.id(), s.userId(), Status.EXPIRED, null, null, null, null, s.amount(), s.periodStart(),
                s.periodEnd(), null, 0, null, s.provider(), s.plan()));
        storeUpdatedAt.put(s.id(), now);
        return true;
    }

    private void put(Subscription s) {
        subscriptions.put(s.id(), s);
    }
}
