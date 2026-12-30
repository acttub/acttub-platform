package com.acttub.actingapi.billing.billing.app;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.acttub.actingapi.billing.billing.app.BillingRepository.Checkout;
import com.acttub.actingapi.billing.billing.app.BillingRepository.FirstPaymentOpening;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Payment;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway.GatewayException;
import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Plan;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Purpose;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Status;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 카드 등록 창과 토스의 콜백(SOMA-818, billing.subscription).
 *
 * <p>흐름: 웹이 {@link #startCheckout} 으로 일회용 카드 등록 창을 받아 연다 → 토스 카드 등록이 끝나면 토스가 브라우저를 성공·실패
 * 콜백으로 보낸다 → {@link #complete} 가 빌링키를 받아 암호문으로 저장하고, 첫 구독이면 그 자리에서 승인한다. 카드 바꾸기면 카드만 바꾸고
 * 자동결제가 실패해 있던 구독만 한 번 더 결제한다. 승인과 장부는 {@link SubscriptionService} 가 맡는다.
 *
 * <p>빌링키·authKey 는 로그·예외·응답 어디에도 싣지 않는다.
 */
public class CheckoutService {
    private static final Logger LOG = LoggerFactory.getLogger(CheckoutService.class);
    private static final Pattern STATE = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final BillingSettings settings;
    private final BillingRepository repository;
    private final AppBillingGateway gateway;
    private final BillingKeyCipher cipher;
    private final Clock clock;
    private final SubscriptionService payments;
    private final SecureRandom random = new SecureRandom();

    public CheckoutService(BillingSettings settings, BillingRepository repository, AppBillingGateway gateway,
            BillingKeyCipher cipher, Clock clock, SubscriptionService payments) {
        this.settings = settings;
        this.repository = repository;
        this.gateway = gateway;
        this.cipher = cipher;
        this.clock = clock;
        this.payments = payments;
    }

    /** 콜백이 끝나면 브라우저를 돌려보낼 웹 주소. */
    public String returnUrl() {
        return settings.returnUrl();
    }

    /**
     * 일회용 카드 등록 창을 연다. state 원문은 돌려주는 주소에만 있고 DB 에는 해시만 남는다. 요금제(monthly·yearly, 생략하면
     * monthly)는 새 구독(subscribe)의 첫 결제에만 쓰고 카드 바꾸기에는 쓰지 않는다.
     *
     * @throws ApiException 403 {@code billing_member_required}(게스트), 409 {@code already_subscribed}(Pro 이용 중이거나
     *     자동결제 실패 중에 새 구독), 409 {@code no_subscription}(구독 없이 카드 바꾸기), 409
     *     {@code payment_pending}(앞선 결제의 결과를 아직 모름), 422 {@code invalid_purpose}, 422 {@code invalid_plan}(모르는
     *     요금제), 422 {@code plan_unavailable}(웹 연 구독 스위치 {@code BILLING_WEB_YEARLY_ENABLED} 가 꺼져 있는데 yearly)
     */
    public StartedCheckout startCheckout(UUID userId, boolean guest, String purposeValue, String planValue) {
        if (!settings.webUsable()) {
            throw new ApiException(404, "billing_unavailable");
        }
        if (guest) {
            throw new ApiException(403, "billing_member_required");
        }
        Purpose purpose = Purpose.of(purposeValue == null ? "subscribe" : purposeValue);
        if (purpose == null) {
            throw new ApiException(422, "invalid_purpose");
        }
        Plan plan = Plan.of(planValue == null ? Plan.MONTHLY.db() : planValue);
        if (plan == null) {
            throw new ApiException(422, "invalid_plan");
        }
        if (plan == Plan.YEARLY && !settings.webYearlyUsable()) {
            throw new ApiException(422, "plan_unavailable");
        }
        Optional<Subscription> existing = repository.find(userId);
        Status status = existing.map(Subscription::status).orElse(Status.EXPIRED);
        if (purpose == Purpose.SUBSCRIBE && status != Status.EXPIRED) {
            throw new ApiException(409, "already_subscribed");
        }
        if (existing.isPresent() && !existing.get().toss() && status != Status.EXPIRED) {
            // 스토어로 결제한 구독이다 — 웹에서 새로 결제하지 않고 카드도 바꾸지 않는다.
            throw new ApiException(409, "already_subscribed");
        }
        if (purpose == Purpose.CHANGE_CARD && status == Status.EXPIRED) {
            throw new ApiException(409, "no_subscription");
        }
        if (purpose == Purpose.SUBSCRIBE && repository.hasUnresolvedPayment(userId)) {
            // 앞선 결제의 결과를 아직 모른다. 새 주문을 만들면 두 번 결제될 수 있다.
            throw new ApiException(409, "payment_pending");
        }
        Instant now = clock.instant();
        String state = newState();
        UUID checkoutId = UUID.randomUUID();
        String customerKey = existing.map(Subscription::customerKey).orElseGet(CheckoutService::newCustomerKey);
        Instant expiresAt = now.plus(BillingRules.CHECKOUT_TTL);
        repository.openCheckout(new Checkout(checkoutId, userId, Hashing.sha256Hex(state), purpose, customerKey,
                BillingRules.firstOrderId(checkoutId), expiresAt, plan));
        return new StartedCheckout(settings.origin() + "/v2/billing/web/checkout/" + state, settings.returnUrl(),
                expiresAt);
    }

    /** 결제 창 페이지가 쓸 값. 열린 창이 아니면 비어 있다. */
    public Optional<CheckoutPage> page(String state) {
        if (!settings.webUsable() || state == null || !STATE.matcher(state).matches()) {
            return Optional.empty();
        }
        return repository.findOpenCheckout(Hashing.sha256Hex(state), clock.instant())
                .map(checkout -> new CheckoutPage(
                        settings.clientKey(),
                        checkout.customerKey(),
                        checkout.purpose(),
                        pricedPlan(checkout),
                        settings.origin() + "/v2/billing/web/checkout/" + state + "/success",
                        settings.origin() + "/v2/billing/web/checkout/" + state + "/fail",
                        settings.returnUrl()));
    }

    /** 결제 창에 금액을 보일 요금제. 카드 바꾸기는 새로 고르지 않고 지금 구독의 요금제로 계속 결제한다. */
    private Plan pricedPlan(Checkout checkout) {
        return checkout.purpose() == Purpose.CHANGE_CARD
                ? repository.find(checkout.userId()).map(Subscription::plan).orElse(checkout.plan())
                : checkout.plan();
    }

    /**
     * 토스 성공 콜백. 예외를 던지지 않는다 — 부르는 쪽은 결과를 앱 주소에 실어 돌려보낸다. 창은 한 번만 집히므로
     * 같은 콜백이 두 번 와도 두 번째는 {@link Result#INVALID} 이고 결제는 한 번이다.
     */
    public Result complete(String state, String customerKey, String authKey) {
        if (!settings.webUsable() || state == null || !STATE.matcher(state).matches()) {
            return Result.INVALID;
        }
        Instant now = clock.instant();
        Optional<Checkout> claimed = repository.claimCheckout(Hashing.sha256Hex(state), now);
        if (claimed.isEmpty()) {
            return Result.INVALID;
        }
        Checkout checkout = claimed.get();
        Result result;
        try {
            result = register(checkout, customerKey, authKey, now);
        } catch (RuntimeException unexpected) {
            LOG.error("billing checkout failed unexpectedly checkout={} type={}", checkout.id(),
                    unexpected.getClass().getSimpleName());
            result = Result.UNKNOWN;
        }
        repository.finishCheckout(checkout.id(), result.db(), null, clock.instant());
        LOG.info("billing checkout finished checkout={} purpose={} result={}", checkout.id(), checkout.purpose().db(),
                result.db());
        return result;
    }

    /** 토스 실패 콜백(사용자 취소 포함). 창을 닫는다. */
    public Result fail(String state, String gatewayCode) {
        if (!settings.webUsable() || state == null || !STATE.matcher(state).matches()) {
            return Result.INVALID;
        }
        Optional<Checkout> claimed = repository.claimCheckout(Hashing.sha256Hex(state), clock.instant());
        if (claimed.isEmpty()) {
            return Result.INVALID;
        }
        String code = gatewayCode != null && SubscriptionService.GATEWAY_CODE.matcher(gatewayCode).matches() ? gatewayCode : "registration_failed";
        Result result = "PAY_PROCESS_CANCELED".equals(code) || "USER_CANCEL".equals(code) ? Result.CANCELED : Result.FAILED;
        repository.finishCheckout(claimed.get().id(), result.db(), code, clock.instant());
        return result;
    }

    private Result register(Checkout checkout, String customerKey, String authKey, Instant now) {
        if (authKey == null || authKey.isBlank() || authKey.length() > 300
                || !checkout.customerKey().equals(customerKey)) {
            return Result.FAILED;
        }
        if (checkout.purpose() == Purpose.SUBSCRIBE && checkout.plan() == Plan.YEARLY && !settings.webYearlyUsable()) {
            // 창을 연 뒤 연 구독 스위치가 꺼졌다. 카드도 등록하지 않고 결제하지 않는다.
            return Result.FAILED;
        }
        PgReviewGateway.IssuedKey issued;
        try {
            issued = gateway.issue(authKey, checkout.customerKey());
        } catch (GatewayException e) {
            // 빌링키를 못 받았으니 승인은 시도하지 않았다 — 돈이 움직일 수 없다. 코드만 남긴다(키·authKey 는 싣지 않는다).
            LOG.warn("billing key issue failed checkout={} code={}", checkout.id(), e.code());
            return Result.FAILED;
        }
        UUID subscriptionId = repository.saveCard(checkout.userId(), checkout.customerKey(),
                cipher.seal(issued.billingKey()), issued.cardCompany(), issued.cardNumber(), now);
        if (subscriptionId == null) {
            // 키를 받는 사이에 탈퇴가 끝났거나 스토어 구독이 시작됐다. 카드를 남기지 않고 결제하지 않는다.
            return Result.FAILED;
        }
        if (checkout.purpose() == Purpose.CHANGE_CARD) {
            // 카드만 바꾼다. 자동결제가 실패해 있던 구독이면 새 카드로 바로 한 번 더 시도한다.
            return switch (repository.findById(subscriptionId).orElseThrow().status()) {
                case ACTIVE, CANCELED -> Result.DONE;
                case PAST_DUE -> retryWithNewCard(subscriptionId, now);
                case EXPIRED -> {
                    // 창을 연 뒤 구독이 끝났다. 결제할 구독이 없으니 카드의 키를 남기지 않는다.
                    repository.dropUnpaidKey(subscriptionId, clock.instant());
                    yield Result.FAILED;
                }
            };
        }
        // 고른 요금제의 금액을 장부에 먼저 적는다 — 승인 금액·주문명과 이후 자동결제가 이 값을 따른다.
        Plan plan = checkout.plan();
        Payment payment = new Payment(UUID.randomUUID(), subscriptionId, checkout.userId(), checkout.orderId(), "first",
                plan.amount(), "unknown", now, plan.nextPeriodEnd(now), 1);
        FirstPaymentOpening opening = repository.openFirstPayment(payment, plan, now);
        if (opening == FirstPaymentOpening.SUBSCRIBED) {
            // 창을 연 뒤 다른 창으로 이미 구독했다. 카드만 새것으로 바뀌었고 결제는 하지 않는다.
            return Result.DONE;
        }
        if (opening == FirstPaymentOpening.PENDING) {
            // 다른 창의 첫 결제 결과를 아직 모른다. 결제하지 않는다 — 웹 결과 화면은 /me 로 서버 상태를 다시 읽는다.
            return Result.UNKNOWN;
        }
        if (opening == FirstPaymentOpening.WITHDRAWN) {
            // 카드를 저장한 뒤 탈퇴가 끝났다. 탈퇴가 키를 지웠고 결제하지 않는다.
            return Result.FAILED;
        }
        Subscription sub = repository.findById(subscriptionId).orElseThrow();
        return switch (payments.ask(sub, payment, now)) {
            case DONE -> Result.DONE;
            case REFUND -> Result.FAILED;
            case FAILED -> {
                // 쓰지 못한 카드의 키를 남기지 않는다. 다음 구독은 새 창에서 새 키를 받는다.
                repository.dropUnpaidKey(sub.id(), clock.instant());
                yield Result.FAILED;
            }
            // 토스에 닿지 않은 주문이면 이 키로 다시 승인해야 하므로 남긴다(RenewalWorker).
            case UNKNOWN, DEFERRED -> Result.UNKNOWN;
        };
    }

    /**
     * 카드를 바꾼 past_due 구독을 새 카드로 바로 한 번 더 결제한다. 스케줄러·결과 모름 재확인과 같은 점유를 잡아 같은 구독의 결제
     * 시도와 결과 반영이 겹치지 않게 하고, 점유한 뒤 다시 읽은 구독으로 결제한다(SOMA-1283).
     */
    private Result retryWithNewCard(UUID subscriptionId, Instant now) {
        if (!repository.claim(subscriptionId, now, SubscriptionService.RENEWAL_LEASE)) {
            // 다른 서버가 이 구독을 결제하는 중이라 결과를 아직 모른다. 카드는 바뀌었고 그 시도가 실패하면 다음 재시도가 새 카드로 한다.
            return Result.UNKNOWN;
        }
        try {
            Subscription sub = repository.findById(subscriptionId).orElseThrow();
            return switch (sub.status()) {
                // 점유를 잡기 전에 다른 시도가 결제를 끝냈다. 카드만 바뀐다.
                case ACTIVE, CANCELED -> Result.DONE;
                // 점유를 잡기 전에 해지했거나 마지막 재시도까지 실패해 끝났다.
                case EXPIRED -> Result.FAILED;
                case PAST_DUE -> switch (payments.renew(sub, now)) {
                    case DONE -> Result.DONE;
                    // 결제를 미뤘으면 카드만 바뀌었고 다음 재시도가 새 카드로 한다.
                    case UNKNOWN, DEFERRED -> Result.UNKNOWN;
                    case FAILED, REFUND -> Result.FAILED;
                };
            };
        } finally {
            repository.release(subscriptionId);
        }
    }

    private String newState() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String newCustomerKey() {
        return "acttub_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** 콜백의 결과. 앱으로 돌아가는 주소의 {@code status} 값이기도 하다. */
    public enum Result {
        DONE("done"),
        FAILED("failed"),
        UNKNOWN("unknown"),
        CANCELED("canceled"),
        /** 없는·지난·이미 쓴 창. */
        INVALID("invalid");

        private final String db;

        Result(String db) {
            this.db = db;
        }

        public String db() {
            return db;
        }
    }

    public record StartedCheckout(String checkoutUrl, String returnUrl, Instant expiresAt) {
    }

    public record CheckoutPage(String clientKey, String customerKey, Purpose purpose, Plan plan, String successUrl,
            String failUrl, String returnUrl) {
        @Override
        public String toString() {
            return "CheckoutPage[purpose=" + purpose + ", redacted]";
        }
    }
}
