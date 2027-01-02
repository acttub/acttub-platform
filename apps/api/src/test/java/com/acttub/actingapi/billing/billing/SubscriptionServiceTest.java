package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.BillingDtos.BillingCheckout;
import com.acttub.actingapi.billing.billing.BillingDtos.BillingMe;
import com.acttub.actingapi.billing.billing.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.BillingRules.Status;
import com.acttub.actingapi.billing.billing.CheckoutService.Result;
import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubscriptionServiceTest {
    static final String CLIENT = "test_ck_abcdefgh12345678";
    static final String SECRET = "test_sk_abcdefgh12345678";
    static final Instant T0 = Instant.parse("2026-10-23T01:00:00Z"); // 10월 23일 10시(KST)

    final MutableClock clock = new MutableClock(T0);
    final InMemoryBillingRepository repository = new InMemoryBillingRepository();
    final FakeGateway gateway = new FakeGateway();
    final AccountSecrets secrets = WebBilling.fakeSecrets(
            key -> "sealed:" + new StringBuilder(key).reverse(),
            sealed -> new StringBuilder(sealed.substring("sealed:".length())).reverse().toString());
    final UUID user = UUID.randomUUID();

    final java.util.List<BillingMailer.PaidMail> mails = new java.util.ArrayList<>();

    WebBilling service(boolean enabled, boolean limits) {
        return new WebBilling(new BillingSettings(enabled, false, limits, "https://dev.acttub.com", CLIENT, SECRET), repository.ledger, gateway, secrets, clock, mails::add, RefundNotifier.NONE);
    }

    final WebBilling service = service(true, false);
    final RenewalWorker worker = new RenewalWorker(service.payments, repository.ledger, clock);

    private String stateOf(BillingCheckout started) {
        return started.checkoutUrl().substring(started.checkoutUrl().lastIndexOf('/') + 1);
    }

    private Subscription subscribe() {
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        String customerKey = service.page(state).orElseThrow().customerKey();
        assertThat(service.complete(state, customerKey, "auth_1")).isEqualTo(Result.DONE);
        return repository.find(user).orElseThrow();
    }

    @Test
    @DisplayName("꺼져 있으면 404 billing_unavailable 이고 아무도 Pro 가 아니며 무료 한도도 걸리지 않는다")
    void closedWhenDisabled() {
        WebBilling off = service(false, true);
        assertThatThrownBy(() -> off.view(user)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getMessage()).contains("billing_unavailable"));
        assertThat(off.pro(user)).isFalse();
        assertThat(off.status.freeLimited(user)).isFalse();
    }

    @Test
    @DisplayName("라이브 키도 받는다 — 단 두 키의 종류가 같아야 하고 비밀 값은 문자열에 싣지 않는다")
    void liveKeysOpenOnlyWhenPaired() {
        BillingSettings live = new BillingSettings(true, false, false, "https://acttub.com", "live_ck_abcdefgh12345678", "live_sk_abcdefgh12345678");
        assertThat(live.webUsable()).isTrue();
        assertThat(live.toString()).doesNotContain("live_sk", "live_ck");
        BillingSettings mixed = new BillingSettings(true, false, false, "https://acttub.com", "test_ck_abcdefgh12345678", "live_sk_abcdefgh12345678");
        assertThat(mixed.invalidReason()).isEqualTo("key_mode_mismatch");
    }

    @Test
    @DisplayName("토스 콜백과 결과 화면의 주소는 SITE_URL 에서 만들고, https 공개 주소가 아니면 웹 결제를 닫는다")
    void addressesFollowTheSiteUrl() {
        for (String site : List.of("https://acttub.com", "https://acttub.com/", " https://acttub.com ")) {
            BillingSettings settings = new BillingSettings(true, false, false, site, CLIENT, SECRET);
            assertThat(settings.webUsable()).as(site).isTrue();
            assertThat(settings.origin()).as(site).isEqualTo("https://acttub.com");
            assertThat(settings.returnUrl()).as(site).isEqualTo("https://acttub.com/pricing/result");
        }
        for (String site : List.of("", "http://acttub.com", "https://acttub.com/app", "actingapp://billing")) {
            assertThat(new BillingSettings(true, false, false, site, CLIENT, SECRET).invalidReason())
                    .as(site).isEqualTo("origin_invalid");
        }
    }

    @Test
    @DisplayName("웹 결제 플래그가 꺼져 있으면 카드 등록 창·콜백·재시도·자동결제가 모두 막혀 토스 호출이 한 번도 나가지 않는다")
    void webFlagOffBlocksEveryCharge() {
        WebBilling off = new WebBilling(new BillingSettings(false, true, true, "https://dev.acttub.com", CLIENT, SECRET), repository.ledger, gateway, secrets, clock, BillingMailer.NONE, RefundNotifier.NONE);
        assertThat(off.status.available()).isTrue();
        assertThatThrownBy(() -> off.startCheckout(user, false, "subscribe", null)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getMessage()).contains("billing_unavailable"));
        assertThat(off.page("x".repeat(43))).isEmpty();
        assertThat(off.complete("x".repeat(43), "c", "a")).isEqualTo(Result.INVALID);
        assertThat(new RenewalWorker(off.payments, repository.ledger, clock).runOnce()).isFalse();
        assertThat(gateway.approvedOrders).isEmpty();
    }

    @Test
    @DisplayName("Pro 판정은 구독 출처와 상관없다 — 스토어 구독이 기간 안이면 Pro, 지나면 아니다")
    void proAcrossProviders() {
        UUID apple = UUID.randomUUID();
        UUID google = UUID.randomUUID();
        UUID lapsed = UUID.randomUUID();
        repository.storeSubscription(apple, "apple", Status.ACTIVE, clock.instant().plusSeconds(86400));
        repository.storeSubscription(google, "google", Status.CANCELED, clock.instant().plusSeconds(86400));
        repository.storeSubscription(lapsed, "google", Status.CANCELED, clock.instant().minusSeconds(60));
        assertThat(service.pro(apple)).isTrue();
        assertThat(service.pro(google)).isTrue();
        assertThat(service.pro(lapsed)).isFalse();
        assertThat(service.view(apple).provider()).isEqualTo("apple");
    }

    @Test
    @DisplayName("Pro 기간 부여(grant) — 기간 안이면 카드 없이 Pro, 기간 밖이면 아니다")
    void proGrant() {
        UUID granted = UUID.randomUUID();
        UUID future = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        repository.grant(granted, clock.instant().minusSeconds(60), clock.instant().plusSeconds(86400));
        repository.grant(future, clock.instant().plusSeconds(60), clock.instant().plusSeconds(86400));
        repository.grant(expired, clock.instant().minusSeconds(86400), clock.instant().minusSeconds(60));
        assertThat(service.pro(granted)).isTrue();
        assertThat(service.pro(future)).isFalse();
        assertThat(service.pro(expired)).isFalse();
        BillingMe view = service.view(granted);
        assertThat(view.status()).isEqualTo("none");
        assertThat(view.pro()).isTrue();
        assertThat(view.grantEndsAt()).isEqualTo(clock.instant().plusSeconds(86400));
    }

    @Test
    @DisplayName("스케줄러는 toss 구독만 결제한다 — 기간이 지난 apple·google 행은 건드리지 않는다")
    void schedulerProcessesOnlyToss() {
        UUID apple = UUID.randomUUID();
        UUID google = UUID.randomUUID();
        UUID appleSub = repository.storeSubscription(apple, "apple", Status.ACTIVE, clock.instant().minusSeconds(3600));
        UUID googleSub = repository.storeSubscription(google, "google", Status.CANCELED, clock.instant().minusSeconds(3600));

        assertThat(worker.runOnce()).isFalse();
        worker.process(appleSub, clock.instant());
        worker.process(googleSub, clock.instant());

        assertThat(gateway.approvedOrders).isEmpty();
        assertThat(repository.findById(appleSub).orElseThrow().status()).isEqualTo(Status.ACTIVE);
        assertThat(repository.findById(googleSub).orElseThrow().status()).isEqualTo(Status.CANCELED);
    }

    @Test
    @DisplayName("스토어 구독은 서버에서 해지·재결제·웹 새 구독을 하지 않는다")
    void storeSubscriptionsAreManagedByTheStore() {
        repository.storeSubscription(user, "apple", Status.ACTIVE, clock.instant().plusSeconds(86400));
        assertThatThrownBy(() -> service.cancel(user)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getMessage()).contains("managed_by_store"));
        assertThatThrownBy(() -> service.startCheckout(user, false, "subscribe", null)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getMessage()).contains("already_subscribed"));
    }

    @Test
    @DisplayName("결제 승인에 가입 메일을 넘겨 토스가 결제내역 메일을 보내게 한다")
    void passesSignupEmailForTheReceiptMail() {
        repository.emails.put(user, "actor@example.com");
        subscribe();
        assertThat(gateway.customerEmails).containsExactly("actor@example.com");
    }

    @Test
    @DisplayName("첫 결제가 승인되면 가입 메일로 구독 메일을 한 통 보낸다 — 금액·카드·이용 기간·다음 결제일을 싣는다")
    void mailsTheSubscriptionOnTheFirstPayment() {
        repository.emails.put(user, "actor@example.com");
        repository.nicknames.put(user, "QAtest");
        Subscription sub = subscribe();
        assertThat(mails).hasSize(1);
        BillingMailer.PaidMail mail = mails.get(0);
        assertThat(mail.to()).isEqualTo("actor@example.com");
        assertThat(mail.name()).isEqualTo("QAtest");
        assertThat(mail.first()).isTrue();
        assertThat(mail.amount()).isEqualTo(3900);
        assertThat(mail.cardCompany()).isEqualTo("신한");
        assertThat(mail.periodEnd()).isEqualTo(sub.periodEnd());
        assertThat(mail.orderId()).isEqualTo(gateway.approvedOrders.get(0));
        assertThat(mail.paidAt()).isEqualTo(Instant.parse("2026-10-23T01:00:00Z"));
    }

    @Test
    @DisplayName("매달 자동결제가 승인되면 갱신 메일을 보낸다. 결제가 거절되면 갱신 메일은 보내지 않는다")
    void mailsRenewalsButNotFailures() {
        repository.emails.put(user, "actor@example.com");
        Subscription sub = subscribe();
        clock.set(sub.periodEnd().plusSeconds(60));
        gateway.nextFailures.push(FakeGateway.rejected());
        worker.runOnce();
        assertThat(mails).hasSize(1);
        clock.advance(BillingRules.RETRY_DELAY);
        worker.runOnce();
        assertThat(mails).hasSize(2);
        assertThat(mails.get(1).first()).isFalse();
        assertThat(mails.get(1).periodStart()).isEqualTo(sub.periodEnd());
    }

    @Test
    @DisplayName("메일을 끈 동안 끝난 결제는 메일을 켠 뒤에도 보내지 않고, 그 뒤 결제부터 보낸다")
    void turningMailOnLaterDoesNotSendTheBacklog() {
        WebBilling silent = new WebBilling(new BillingSettings(true, false, false, "https://dev.acttub.com", CLIENT, SECRET),
                repository.ledger, gateway, secrets, clock, BillingMailer.NONE, RefundNotifier.NONE);
        RenewalWorker silentWorker = new RenewalWorker(silent.payments, repository.ledger, clock);
        repository.emails.put(user, "actor@example.com");
        String state = stateOf(silent.startCheckout(user, false, "subscribe", null));
        assertThat(silent.complete(state, silent.page(state).orElseThrow().customerKey(), "auth_1")).isEqualTo(Result.DONE);
        clock.set(repository.find(user).orElseThrow().periodEnd());
        assertThat(silentWorker.runOnce()).isTrue();

        for (int i = 0; i < 3; i++) {
            worker.runOnce();
            clock.advance(Duration.ofDays(1));
        }
        assertThat(mails).as("켜기 전에 끝난 결제 두 건").isEmpty();

        Instant next = repository.find(user).orElseThrow().periodEnd();
        clock.set(next);
        assertThat(worker.runOnce()).isTrue();
        assertThat(mails).singleElement().satisfies(mail -> assertThat(mail.periodStart()).isEqualTo(next));
    }

    /** 결제 실패 메일을 모으거나 터뜨리는 메일러를 끼운 재시도 작업. */
    private RenewalWorker workerMailing(java.util.function.Consumer<BillingMailer.FailedMail> onFailed) {
        WebBilling billing = new WebBilling(new BillingSettings(true, false, false, "https://dev.acttub.com", CLIENT, SECRET), repository.ledger, gateway, secrets, clock, new BillingMailer() {
            @Override
            public void paymentDone(PaidMail mail) {
            }

            @Override
            public void paymentFailed(FailedMail mail) {
                onFailed.accept(mail);
            }
        }, RefundNotifier.NONE);
        return new RenewalWorker(billing.payments, repository.ledger, clock);
    }

    @Test
    @DisplayName("자동결제가 처음 거절된 때만 결제 실패 메일을 보낸다 — 재시도 실패에는 안 보내고, 다음 기간에 또 거절되면 다시 보낸다")
    void mailsOnlyTheFirstFailureOfAPeriod() {
        java.util.List<BillingMailer.FailedMail> failed = new java.util.ArrayList<>();
        RenewalWorker mailing = workerMailing(failed::add);
        repository.emails.put(user, " actor@example.com ");
        repository.nicknames.put(user, "QAtest");
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        gateway.nextFailures.push(FakeGateway.rejected());

        mailing.runOnce();
        assertThat(failed).containsExactly(new BillingMailer.FailedMail("actor@example.com", "QAtest",
                BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1), 3900, sub.cardCompany(), sub.cardNumber(),
                sub.periodEnd().plus(BillingRules.RETRY_DELAY), BillingRules.Plan.MONTHLY));
        clock.advance(BillingRules.RETRY_DELAY);
        mailing.runOnce();
        assertThat(repository.find(user).orElseThrow().retryCount()).isEqualTo(2);
        assertThat(failed).as("재시도 실패").hasSize(1);
        clock.advance(BillingRules.RETRY_DELAY);
        mailing.runOnce();
        Subscription paid = repository.find(user).orElseThrow();
        assertThat(paid.status()).isEqualTo(Status.ACTIVE);

        clock.set(paid.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        mailing.runOnce();
        assertThat(failed).as("다음 기간의 첫 실패").hasSize(2);
        assertThat(failed.get(1).orderId()).isNotEqualTo(failed.get(0).orderId());
    }

    @Test
    @DisplayName("메일 주소가 없으면 결제 실패 메일을 건너뛰고, 메일 쪽이 터져도 재시도는 그대로 예약한다")
    void failedMailProblemsNeverBreakTheRetry() {
        java.util.List<BillingMailer.FailedMail> failed = new java.util.ArrayList<>();
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        workerMailing(failed::add).runOnce();
        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.PAST_DUE);
        assertThat(failed).isEmpty();

        clock.advance(BillingRules.RETRY_DELAY);
        worker.runOnce();
        Subscription paid = repository.find(user).orElseThrow();
        repository.emails.put(user, "actor@example.com");
        clock.set(paid.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        workerMailing(mail -> {
            throw new IllegalStateException("mail down");
        }).runOnce();
        assertThat(repository.find(user).orElseThrow().nextRetryAt()).isEqualTo(paid.periodEnd().plus(BillingRules.RETRY_DELAY));
    }

    @Test
    @DisplayName("토스 승인 시각을 못 읽으면 서버 시각을 결제 일시로 쓴다")
    void unreadableApprovalTimeFallsBackToTheServerClock() {
        repository.emails.put(user, "actor@example.com");
        gateway.approvedAt = "not-a-time";
        subscribe();
        assertThat(mails.get(0).paidAt()).isEqualTo(clock.instant());
    }

    @Test
    @DisplayName("메일 주소가 없으면 구독 메일은 건너뛰고, 메일 쪽이 터져도 결제는 끝난다")
    void mailProblemsNeverBreakThePayment() {
        assertThat(subscribe().status()).isEqualTo(Status.ACTIVE);
        assertThat(mails).isEmpty();

        UUID other = UUID.randomUUID();
        repository.emails.put(other, "other@example.com");
        WebBilling exploding = new WebBilling(new BillingSettings(true, false, false, "https://dev.acttub.com", CLIENT, SECRET), repository.ledger, gateway, secrets, clock, mail -> { throw new IllegalStateException("mail down"); }, RefundNotifier.NONE);
        String state = stateOf(exploding.startCheckout(other, false, "subscribe", null));
        String customerKey = exploding.page(state).orElseThrow().customerKey();
        assertThat(exploding.complete(state, customerKey, "auth_2")).isEqualTo(Result.DONE);
    }

    @Test
    @DisplayName("메일 주소가 없어도 결제는 그대로 된다")
    void chargesWithoutEmail() {
        assertThat(subscribe().status()).isEqualTo(Status.ACTIVE);
        assertThat(gateway.customerEmails).containsExactly((String) null);
    }

    @Test
    @DisplayName("카드 등록 → 빌링키(암호문) → 3,900원 첫 결제 → active, 다음 결제일은 한 달 뒤")
    void firstSubscription() {
        Subscription sub = subscribe();

        assertThat(sub.status()).isEqualTo(Status.ACTIVE);
        assertThat(sub.sealedBillingKey()).startsWith("sealed:").doesNotContain("bk_secret_1");
        assertThat(sub.periodEnd()).isEqualTo(Instant.parse("2026-11-23T01:00:00Z"));
        assertThat(gateway.approvedOrders).hasSize(1);
        assertThat(gateway.idempotencyKeys).containsExactlyElementsOf(gateway.approvedOrders);
        BillingMe view = service.view(user);
        assertThat(view.status()).isEqualTo("active");
        assertThat(view.pro()).isTrue();
        assertThat(view.cardLast4()).isEqualTo("123*");
        assertThat(view.nextBillingAt()).isEqualTo(sub.periodEnd());
    }

    @Test
    @DisplayName("같은 콜백이 두 번 와도 한 번만 결제한다 — 창은 한 번만 집힌다")
    void callbackIsSingleUse() {
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        String customerKey = service.page(state).orElseThrow().customerKey();

        assertThat(service.complete(state, customerKey, "auth_1")).isEqualTo(Result.DONE);
        assertThat(service.complete(state, customerKey, "auth_1")).isEqualTo(Result.INVALID);
        assertThat(service.page(state)).isEmpty();
        assertThat(gateway.approvedOrders).hasSize(1);
    }

    @Test
    @DisplayName("이미 Pro 이면 새 구독 창을 열지 않고, 게스트는 결제할 수 없다")
    void startGuards() {
        subscribe();
        assertThatThrownBy(() -> service.startCheckout(user, false, "subscribe", null))
                .hasMessageContaining("already_subscribed");
        assertThatThrownBy(() -> service.startCheckout(UUID.randomUUID(), true, "subscribe", null))
                .hasMessageContaining("billing_member_required");
        assertThatThrownBy(() -> service.startCheckout(UUID.randomUUID(), false, "change_card", null))
                .hasMessageContaining("no_subscription");
        assertThatThrownBy(() -> service.startCheckout(UUID.randomUUID(), false, "refund", null))
                .hasMessageContaining("invalid_purpose");
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID())).hasMessageContaining("no_subscription");
    }

    @Test
    @DisplayName("첫 결제가 거절되면 Pro 가 아니고 다시 창을 열 수 있다. 결과를 모르면 새 구독 결제를 막는다")
    void firstPaymentFailures() {
        gateway.nextFailures.push(FakeGateway.rejected());
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.complete(state, service.page(state).orElseThrow().customerKey(), "a")).isEqualTo(Result.FAILED);
        assertThat(service.pro(user)).isFalse();
        assertThat(service.view(user).status()).isEqualTo("none");

        gateway.nextFailures.push(FakeGateway.unknown());
        String second = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.complete(second, service.page(second).orElseThrow().customerKey(), "b")).isEqualTo(Result.UNKNOWN);
        assertThatThrownBy(() -> service.startCheckout(user, false, "subscribe", null)).hasMessageContaining("payment_pending");

        // 스케줄러가 같은 주문 ID 로 다시 물어 성공을 확인하면 그때 active 가 된다.
        clock.advance(Duration.ofMinutes(15));
        assertThat(worker.runOnce()).isTrue();
        assertThat(service.view(user).status()).isEqualTo("active");
        String firstOrder = repository.payments.values().stream().filter(p -> "done".equals(p.status())).findFirst()
                .orElseThrow().orderId();
        assertThat(gateway.idempotencyKeys).filteredOn(firstOrder::equals).hasSize(2);
        assertThat(gateway.approvedOrders).containsExactly(firstOrder);
    }

    @Test
    @DisplayName("카드 등록 자체가 실패하면 승인을 시도하지 않는다")
    void issueFailureNeverCharges() {
        gateway.issueFailure = FakeGateway.rejected();
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.complete(state, service.page(state).orElseThrow().customerKey(), "a")).isEqualTo(Result.FAILED);
        assertThat(gateway.idempotencyKeys).isEmpty();
        assertThat(repository.payments).isEmpty();
    }

    @Test
    @DisplayName("customerKey 가 창과 다르면 등록하지 않는다")
    void customerKeyMustMatch() {
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.complete(state, "someone_else", "a")).isEqualTo(Result.FAILED);
        assertThat(gateway.issued).isZero();
    }

    @Test
    @DisplayName("토스 실패 콜백 — 사용자가 닫으면 canceled, 그 밖은 failed")
    void failCallback() {
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.fail(state, "PAY_PROCESS_CANCELED")).isEqualTo(Result.CANCELED);
        assertThat(service.fail(state, "PAY_PROCESS_CANCELED")).isEqualTo(Result.INVALID);
        String other = stateOf(service.startCheckout(user, false, "subscribe", null));
        assertThat(service.fail(other, "<script>")).isEqualTo(Result.FAILED);
    }

    @Test
    @DisplayName("만료된 창은 열리지 않는다")
    void expiredCheckout() {
        String state = stateOf(service.startCheckout(user, false, "subscribe", null));
        clock.advance(BillingRules.CHECKOUT_TTL.plusSeconds(1));
        assertThat(service.page(state)).isEmpty();
        assertThat(service.complete(state, "x", "a")).isEqualTo(Result.INVALID);
    }

    @Test
    @DisplayName("자동결제 해지 — 이번 기간 끝까지 Pro, 기간이 끝나면 결제 없이 expired 이고 빌링키를 지운다")
    void cancelKeepsPeriod() {
        Subscription sub = subscribe();
        BillingMe canceled = service.cancel(user);
        assertThat(canceled.status()).isEqualTo("canceled");
        assertThat(canceled.pro()).isTrue();
        assertThat(canceled.nextBillingAt()).isNull();
        assertThat(service.cancel(user).status()).isEqualTo("canceled");

        clock.set(sub.periodEnd().minusSeconds(1));
        assertThat(worker.runOnce()).isFalse();
        assertThat(service.pro(user)).isTrue();

        clock.set(sub.periodEnd());
        assertThat(service.pro(user)).isFalse();
        assertThat(worker.runOnce()).isTrue();
        Subscription after = repository.find(user).orElseThrow();
        assertThat(after.status()).isEqualTo(Status.EXPIRED);
        assertThat(after.sealedBillingKey()).isNull();
        assertThat(gateway.approvedOrders).hasSize(1);
        assertThat(service.view(user).status()).isEqualTo("expired");
    }

    @Test
    @DisplayName("매월 자동결제 — 기간이 끝나면 3,900원을 결제하고 다음 기간으로 넘긴다")
    void monthlyRenewal() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd().plusSeconds(60));
        assertThat(worker.runOnce()).isTrue();
        Subscription renewed = repository.find(user).orElseThrow();
        assertThat(renewed.status()).isEqualTo(Status.ACTIVE);
        assertThat(renewed.periodStart()).isEqualTo(sub.periodEnd());
        assertThat(renewed.periodEnd()).isEqualTo(Instant.parse("2026-12-23T01:00:00Z"));
        assertThat(gateway.approvedOrders).hasSize(2);
        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    @DisplayName("자동결제 실패 — past_due 와 재시도 횟수, 하루 뒤 다시, 세 번 더 실패하면 expired")
    void renewalRetries() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        for (int i = 0; i < 4; i++) {
            gateway.nextFailures.push(FakeGateway.rejected());
        }

        assertThat(worker.runOnce()).isTrue();
        Subscription pastDue = repository.find(user).orElseThrow();
        assertThat(pastDue.status()).isEqualTo(Status.PAST_DUE);
        assertThat(pastDue.retryCount()).isEqualTo(1);
        assertThat(pastDue.nextRetryAt()).isEqualTo(sub.periodEnd().plus(BillingRules.RETRY_DELAY));
        assertThat(service.pro(user)).as("다시 시도하는 동안은 Pro 다").isTrue();
        assertThat(worker.runOnce()).isFalse(); // 재시도 시각 전

        for (int retry = 2; retry <= 3; retry++) {
            clock.advance(BillingRules.RETRY_DELAY);
            assertThat(worker.runOnce()).isTrue();
            assertThat(repository.find(user).orElseThrow().retryCount()).isEqualTo(retry);
        }
        clock.advance(BillingRules.RETRY_DELAY);
        assertThat(worker.runOnce()).isTrue();
        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.EXPIRED);
        assertThat(service.pro(user)).isFalse();
        // 시도마다 다른 주문 ID — 실패한 주문을 다시 쓰지 않는다.
        assertThat(repository.payments.values().stream().filter(p -> "renewal".equals(p.kind())).map(p -> p.orderId()).distinct())
                .hasSize(4);
    }

    @Test
    @DisplayName("같은 주문 ID 의 결제가 이미 성공했으면 다시 승인하지 않고 기간은 한 번만 넘어간다(멱등)")
    void renewalIdempotent() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        String orderId = BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1);
        assertThat(service.payments.charge(sub, orderId, sub.periodEnd(),
                BillingRules.nextPeriodEnd(sub.periodEnd()), 1)).isEqualTo(SubscriptionService.Charge.DONE);
        assertThat(service.payments.charge(sub, orderId, sub.periodEnd(),
                BillingRules.nextPeriodEnd(sub.periodEnd()), 1)).isEqualTo(SubscriptionService.Charge.DONE);
        assertThat(gateway.approvedOrders).filteredOn(orderId::equals).hasSize(1);

        // 승인 기록과 기간 넘기기는 한 번에 적히므로 스케줄러가 더 할 일이 없다.
        assertThat(repository.find(user).orElseThrow().periodStart()).isEqualTo(sub.periodEnd());
        assertThat(repository.effects.get(orderId)).isEqualTo("served");
        assertThat(worker.runOnce()).isFalse();
        assertThat(gateway.approvedOrders).hasSize(2);
    }

    @Test
    @DisplayName("자동결제 결과를 모르면 상태를 바꾸지 않고, 토스에 없는 주문이면 같은 키로 다시 승인한다")
    void renewalUnknown() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.unknown());
        assertThat(worker.runOnce()).isTrue();
        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.ACTIVE);
        assertThat(repository.find(user).orElseThrow().periodEnd()).isEqualTo(sub.periodEnd());

        clock.advance(Duration.ofMinutes(15));
        // 기간이 끝난 구독이지만 결과 모르는 시도가 있어 새로 결제하지 않고, 그 주문을 조회한 뒤 같은 키로 다시 승인한다.
        assertThat(worker.runOnce()).isTrue();
        Subscription after = repository.find(user).orElseThrow();
        assertThat(after.periodStart()).isEqualTo(sub.periodEnd());
        String orderId = BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1);
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(2);
        assertThat(gateway.approvedOrders).filteredOn(orderId::equals).hasSize(1);
    }

    @Test
    @DisplayName("토스에 없는 주문이라도 승인을 요청한 지 15일이 지났으면 다시 승인하지 않고 조회만 한다")
    void oldUnknownRenewalIsOnlyLookedUp() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.unknown());
        assertThat(worker.runOnce()).isTrue();
        String orderId = BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1);
        gateway.lookedUp.clear();

        clock.set(sub.periodEnd().plus(BillingRules.APPROVAL_RETRY_WINDOW));
        assertThat(worker.runOnce()).isTrue();

        assertThat(gateway.lookedUp).containsExactly(orderId);
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(1);
        assertThat(repository.payments.get(orderId).status()).isEqualTo("unknown");
    }

    /** 자동결제 승인 응답을 잃은 뒤 빌링키가 지워진 상태를 만들고 그 주문 ID 를 돌려준다(SOMA-1282). */
    private String unknownRenewalWithoutKey() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.unknown());
        assertThat(worker.runOnce()).isTrue();
        repository.expire(sub, clock.instant());
        assertThat(repository.find(user).orElseThrow().sealedBillingKey()).isNull();
        clock.advance(Duration.ofMinutes(15));
        gateway.lookedUp.clear();
        return BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1);
    }

    @Test
    @DisplayName("SOMA-1282 빌링키가 지워진 뒤 결과 모르는 결제는 승인하지 않고 주문 ID 로 조회해, 토스가 승인했으면 done 이다")
    void recheckWithoutKeyLooksUpTheOrder() {
        String orderId = unknownRenewalWithoutKey();
        long amount = repository.payments.get(orderId).amount();
        gateway.lookups.put(orderId, new AppBillingGateway.Approval("DONE", orderId, amount, "2026-11-23T10:00:00+09:00"));

        assertThat(worker.runOnce()).isTrue();

        assertThat(repository.payments.get(orderId).status()).isEqualTo("done");
        assertThat(repository.effects.get(orderId)).as("이미 끝난 구독이라 환불 대상이다").isEqualTo("refund");
        assertThat(mails).as("구독 기간이 되지 못한 결제에는 메일을 보내지 않는다").extracting(BillingMailer.PaidMail::orderId)
                .doesNotContain(orderId);
        assertThat(gateway.lookedUp).containsExactly(orderId);
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(1);
    }

    @Test
    @DisplayName("SOMA-1282 빌링키 없는 재확인에서 토스가 승인 실패(ABORTED)로 답하면 failed 다")
    void recheckWithoutKeyRecordsAbortedAsFailed() {
        String orderId = unknownRenewalWithoutKey();
        long amount = repository.payments.get(orderId).amount();
        gateway.lookups.put(orderId, new AppBillingGateway.Approval("ABORTED", orderId, amount, null));

        assertThat(worker.runOnce()).isTrue();

        assertThat(repository.payments.get(orderId).status()).isEqualTo("failed");
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(1);
    }

    @Test
    @DisplayName("SOMA-1282 빌링키 없는 재확인에서 주문이 없거나(404) 주문·금액이 다르거나 취소된 결제면 결과 모름에 남는다")
    void recheckWithoutKeyKeepsAmbiguousAnswersUnknown() {
        String orderId = unknownRenewalWithoutKey();
        long amount = repository.payments.get(orderId).amount();
        AppBillingGateway.Approval[] answers = {
                null,
                new AppBillingGateway.Approval("DONE", orderId, amount + 1, null),
                new AppBillingGateway.Approval("ABORTED", orderId, amount + 1, null),
                new AppBillingGateway.Approval(null, orderId, amount, null),
                new AppBillingGateway.Approval("DONE", "other-order", amount, null),
                new AppBillingGateway.Approval("CANCELED", orderId, amount, null),
                new AppBillingGateway.Approval("IN_PROGRESS", orderId, amount, null)};
        for (AppBillingGateway.Approval answer : answers) {
            if (answer == null) {
                gateway.lookups.remove(orderId);
            } else {
                gateway.lookups.put(orderId, answer);
            }
            assertThat(worker.runOnce()).isTrue();
            assertThat(repository.payments.get(orderId).status()).isEqualTo("unknown");
        }
        assertThat(gateway.lookedUp).hasSize(answers.length);
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(1);
    }

    @Test
    @DisplayName("SOMA-1282 결과 모르는 주문을 다시 결제하려 할 때도 빌링키가 지워졌으면 failed 로 적지 않고 조회한다")
    void chargeOfExistingUnknownOrderWithoutKeyLooksUp() {
        String orderId = unknownRenewalWithoutKey();
        Subscription sub = repository.find(user).orElseThrow();
        var payment = repository.payments.get(orderId);

        assertThat(service.payments.charge(sub, orderId, payment.periodStart(), payment.periodEnd(), 1))
                .isEqualTo(SubscriptionService.Charge.UNKNOWN);

        assertThat(repository.payments.get(orderId).status()).isEqualTo("unknown");
        assertThat(gateway.lookedUp).containsExactly(orderId);
        assertThat(gateway.idempotencyKeys).filteredOn(orderId::equals).hasSize(1);
    }

    @Test
    @DisplayName("결제 수단 바꾸기 — 결제 없이 카드만 바뀌고, past_due 였으면 새 카드로 바로 결제한다")
    void changeCard() {
        Subscription sub = subscribe();
        String state = stateOf(service.startCheckout(user, false, "change_card", null));
        assertThat(service.complete(state, sub.customerKey(), "auth_2")).isEqualTo(Result.DONE);
        assertThat(gateway.approvedOrders).hasSize(1);
        assertThat(repository.find(user).orElseThrow().sealedBillingKey()).isNotEqualTo(sub.sealedBillingKey());

        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        worker.runOnce();
        String again = stateOf(service.startCheckout(user, false, "change_card", null));
        assertThat(service.complete(again, sub.customerKey(), "auth_3")).isEqualTo(Result.DONE);
        assertThat(service.view(user).status()).isEqualTo("active");
        assertThat(gateway.approvedOrders).hasSize(2);
    }

    @Test
    @DisplayName("카드 바꾸기 창을 연 뒤 구독이 끝났으면 성공이라고 답하지 않고 새 카드의 키도 남기지 않는다")
    void changeCardOfAnEndedSubscriptionFails() {
        Subscription sub = subscribe();
        String state = stateOf(service.startCheckout(user, false, "change_card", null));
        repository.expire(sub, clock.instant());

        assertThat(service.complete(state, sub.customerKey(), "auth_2")).isEqualTo(Result.FAILED);

        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.EXPIRED);
        assertThat(repository.find(user).orElseThrow().sealedBillingKey()).isNull();
        assertThat(gateway.approvedOrders).hasSize(1);
    }

    @Test
    @DisplayName("past_due 의 카드를 바꾼 뒤 새 카드 결제의 결과를 모르면 실패가 아니라 모른다고 답한다")
    void changeCardWithAnUnknownRetryIsUnknown() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        worker.runOnce();
        String state = stateOf(service.startCheckout(user, false, "change_card", null));
        gateway.nextFailures.push(FakeGateway.unknown());

        assertThat(service.complete(state, sub.customerKey(), "auth_2")).isEqualTo(Result.UNKNOWN);

        assertThat(repository.hasUnresolvedPayment(user)).isTrue();
        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.PAST_DUE);
    }

    @Test
    @DisplayName("갱신 직전 해지하면 카드 키가 남아 있어도 결제하지 않는다")
    void renewalSkipsCanceledSubscriptionEvenWithKey() {
        Subscription sub = subscribe();
        service.cancel(user);
        clock.set(sub.periodEnd());
        assertThat(repository.find(user).orElseThrow().sealedBillingKey()).isNotNull();
        assertThat(service.payments.renew(sub, clock.instant())).isEqualTo(SubscriptionService.Charge.FAILED);
        assertThat(gateway.idempotencyKeys).hasSize(1);
        assertThat(repository.payments.values()).noneMatch(p -> "renewal".equals(p.kind()));
    }

    @Test
    @DisplayName("자동결제 직전에 구독 줄을 다시 읽어 구독이 끝났으면(탈퇴·만료) 승인을 요청하지 않고 기록도 남기지 않는다")
    void renewalSkipsAnEndedSubscription() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        repository.expire(sub, clock.instant());

        assertThat(service.payments.renew(sub, clock.instant())).isEqualTo(SubscriptionService.Charge.FAILED);

        assertThat(gateway.idempotencyKeys).hasSize(1);
        assertThat(repository.payments.values()).noneMatch(p -> "renewal".equals(p.kind()));
        assertThat(repository.find(user).orElseThrow().status()).isEqualTo(Status.EXPIRED);
    }

    @Test
    @DisplayName("승인된 자동결제가 기간을 넘기지 못하면(그사이 구독이 끝남) 환불 대상으로 한 번 알리고, 스케줄러가 다시 집지 않는다")
    void approvedRenewalOfAnEndedSubscriptionIsRefundedOnce() {
        java.util.List<RefundNotifier.Refund> refunds = new java.util.ArrayList<>();
        WebBilling alerting = new WebBilling(new BillingSettings(true, false, false, "https://dev.acttub.com", CLIENT, SECRET), repository.ledger, gateway, secrets, clock, mails::add, new RefundNotifier() {
            @Override
            public void refundNeeded(Refund refund) {
                refunds.add(refund);
            }

            @Override
            public void resultUnknown(Refund payment) {
            }
        });
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        String orderId = BillingRules.renewalOrderId(sub.id(), sub.periodEnd(), 1);
        repository.expire(sub, clock.instant());

        assertThat(alerting.payments.charge(sub, orderId, sub.periodEnd(), BillingRules.nextPeriodEnd(sub.periodEnd()), 1))
                .isEqualTo(SubscriptionService.Charge.REFUND);

        assertThat(refunds).containsExactly(new RefundNotifier.Refund(orderId, BillingRules.AMOUNT));
        assertThat(repository.effects.get(orderId)).isEqualTo("refund");
        assertThat(mails).extracting(BillingMailer.PaidMail::orderId).doesNotContain(orderId);
        clock.advance(Duration.ofMinutes(11));
        assertThat(new RenewalWorker(alerting.payments, repository.ledger, clock).runOnce()).isFalse();
        assertThat(refunds).hasSize(1);
    }

    @Test
    @DisplayName("past_due 를 해지하면 더 시도하지 않고 바로 끝난다")
    void cancelPastDue() {
        Subscription sub = subscribe();
        clock.set(sub.periodEnd());
        gateway.nextFailures.push(FakeGateway.rejected());
        worker.runOnce();
        assertThat(service.cancel(user).status()).isEqualTo("expired");
        clock.advance(Duration.ofDays(2));
        assertThat(worker.runOnce()).isFalse();
    }
}
