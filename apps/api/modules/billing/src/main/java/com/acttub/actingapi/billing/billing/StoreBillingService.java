package com.acttub.actingapi.billing.billing;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.BillingDtos.BillingMe;
import com.acttub.actingapi.billing.billing.BillingRepository.StoreSave;
import com.acttub.actingapi.billing.billing.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.BillingRules.Status;
import com.acttub.actingapi.billing.billing.StoreGateways.RevenueCatGateway;
import com.acttub.actingapi.billing.billing.StoreGateways.StoreException;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 앱 스토어 구독(App Store·Google Play)을 RevenueCat 으로 받는다(SOMA-818 2단계, billing.store).
 *
 * <p>앱은 RevenueCat SDK 로 사고 {@code Purchases.logIn(우리 user id)} 로 구매자를 묶는다. 서버는 영수증을 직접 보지 않고, 앱의 동기화
 * 요청과 RevenueCat 웹훅이 올 때마다 RevenueCat REST API 로 그 사람의 entitlement 현재 상태를 <b>다시 읽어</b>
 * {@code billing_subscriptions} 한 줄을 덮어쓴다. 웹훅 본문의 상태 값은 믿지 않고 사람(app_user_id)만 고른다 — 그래서 같은 웹훅이
 * 여러 번 오거나 순서가 바뀌어 와도 결과가 같다(멱등). 두 요청이 겹치면 더 늦게 읽기 시작한 상태가 남는다.
 *
 * <p>구독은 사람당 한 줄이다. 토스로 이용 중인 줄은 스토어 상태로 덮지 않는다. 토스 자동결제가 실패해 있는(past_due) 줄만 유효한
 * 스토어 구독이 넘겨받는다. 넘겨받으면 빌링키가 지워져 토스는 더 결제하지 않는다. 출처(provider)는 RevenueCat 의 store 로 apple·google 을
 * 고른다. 같은 스토어 계정의 구매를 여러 우리 계정이 복원할 때 누구에게 줄지는 RevenueCat 의 복원 규칙(transfer)이 정하고, 옮겨지면
 * TRANSFER 웹훅으로 양쪽을 다시 읽는다.
 *
 * <p>샌드박스 구매도 Pro 로 인정할지 정하는 설정({@code BILLING_REVENUECAT_ALLOW_SANDBOX})
 */
@Service
class StoreBillingService {
    private final BillingSettings settings;
    private final BillingRepository repository;
    private final ProStatus proStatus;
    private final RevenueCatGateway revenueCat;
    private final Clock clock;
    private final boolean allowSandbox;

    StoreBillingService(
            BillingSettings settings,
            BillingRepository repository,
            ProStatus proStatus,
            RevenueCatGateway revenueCat,
            Clock clock,
            @Value("${BILLING_REVENUECAT_ALLOW_SANDBOX:false}") boolean allowSandbox) {
        this.settings = settings;
        this.repository = repository;
        this.proStatus = proStatus;
        this.revenueCat = revenueCat;
        this.clock = clock;
        this.allowSandbox = allowSandbox;
    }

    private static final Logger LOG = LoggerFactory.getLogger(StoreBillingService.class);
    /** 웹훅 하나가 다시 읽게 하는 사람 수의 상한(별칭·이전 대상 포함). */
    static final int MAX_USERS_PER_EVENT = 10;

    public enum NotificationResult { APPLIED, IGNORED }

    /** 한 사람을 다시 읽은 결과. BLOCKED 는 토스로 이용 중이라 스토어 구독을 쓰지 않은 경우다. */
    enum Outcome { APPLIED, UNCHANGED, BLOCKED }

    // ── 앱의 동기화 ────────────────────────────────────────────────

    /**
     * 앱이 구매·복원 뒤(그리고 앱을 켤 때) 부른다. RevenueCat 에서 이 사람의 상태를 읽어 반영하고 {@code GET /v2/billing/me} 와 같은
     * 모양을 돌려준다. 같은 요청을 여러 번 보내도 결과가 같다.
     *
     * @throws ApiException 404 {@code billing_unavailable}(앱 결제 꺼짐), 403 {@code billing_member_required}, 409
     *     {@code already_subscribed}(토스로 이용 중인데 스토어 구독도 유효), 503 {@code store_unavailable}, 502 {@code store_upstream_error}
     */
    public BillingMe sync(UUID userId, boolean guest) {
        refuseIf(!settings.appEnabled(), 404, "billing_unavailable");
        refuseIf(guest, 403, "billing_member_required");
        Outcome outcome;
        try {
            outcome = apply(userId);
        } catch (StoreException failure) {
            throw translate(failure);
        }
        refuseIf(outcome == Outcome.BLOCKED, 409, "already_subscribed");
        return proStatus.view(userId);
    }

    private static ApiException translate(StoreException failure) {
        return switch (failure.kind()) {
            case INVALID, UPSTREAM -> ApiException.external(502, "store_upstream_error", failure);
            case UNAVAILABLE -> ApiException.external(503, "store_unavailable", failure);
        };
    }

    // ── RevenueCat 웹훅 ────────────────────────────────────────────

    /**
     * 인증(Authorization 헤더)은 컨트롤러가 먼저 본다. 본문에서는 사람만 고르고(app_user_id·original_app_user_id·aliases·
     * transferred_from·transferred_to 중 우리 user id 꼴인 것) 각자를 RevenueCat 에서 다시 읽는다. 우리 사람이 없거나(익명 ID·TEST)
     * 기능이 꺼져 있으면 무시하고 성공으로 돌려준다. RevenueCat 조회가 실패하면 {@link StoreException}(UPSTREAM)이 나가고 컨트롤러가
     * 5xx 로 바꿔 RevenueCat 이 다시 보내게 한다.
     */
    public NotificationResult handleRevenueCatEvent(JsonNode body) {
        JsonNode event = body == null ? null : body.get("event");
        if (event == null || !event.isObject()) {
            throw new StoreException(StoreException.Kind.INVALID, "invalid_notification");
        }
        if (!settings.appEnabled() || !revenueCat.configured()) {
            return NotificationResult.IGNORED;
        }
        String type = LenientJson.asText(event.path("type"), "");
        if ("TEST".equals(type)) {
            return NotificationResult.IGNORED;
        }
        Set<UUID> users = users(event);
        if (users.isEmpty()) {
            return NotificationResult.IGNORED;
        }
        boolean applied = false;
        for (UUID user : users) {
            Outcome outcome = apply(user);
            if (outcome == Outcome.BLOCKED) {
                LOG.warn("revenuecat event skipped: user already pays on the web type={}", type);
            }
            applied |= outcome == Outcome.APPLIED;
        }
        return applied ? NotificationResult.APPLIED : NotificationResult.IGNORED;
    }

    /** 웹훅이 가리키는 우리 사람들(중복 없이, 최대 {@link #MAX_USERS_PER_EVENT}). user id 꼴(UUID)이 아닌 값은 버린다. */
    static Set<UUID> users(JsonNode event) {
        Set<UUID> users = new LinkedHashSet<>();
        for (String field : new String[] {"app_user_id", "original_app_user_id", "aliases", "transferred_from", "transferred_to"}) {
            JsonNode value = event.get(field);
            if (value == null) {
                continue;
            }
            if (value.isArray()) {
                value.forEach(item -> addUser(users, item));
            } else {
                addUser(users, value);
            }
        }
        return users;
    }

    private static void addUser(Set<UUID> users, JsonNode value) {
        if (!value.isString() || users.size() >= MAX_USERS_PER_EVENT) {
            return;
        }
        String text = LenientJson.asText(value);
        if (text.length() != 36) {
            return;
        }
        try {
            users.add(UUID.fromString(text));
        } catch (IllegalArgumentException notOurs) {
            // RevenueCat 익명 ID 등 — 우리 사람이 아니다.
        }
    }

    // ── 한 사람 다시 읽기(동기화·웹훅 공통) ─────────────────────────

    /** RevenueCat 의 현재 상태를 이 사람의 구독 줄에 쓴다. 같은 상태를 여러 번 써도 결과가 같다. */
    Outcome apply(UUID userId) {
        // 읽기 전에 잡는다. 이 읽기보다 뒤에 시작한 읽기가 먼저 쓰면 이 값은 옛 상태일 수 있어 쓰지 않는다.
        Instant now = clock.instant();
        Optional<StoreState> state = revenueCat.entitlement(userId.toString()).flatMap(sub -> StoreState.of(sub, now, allowSandbox));
        Optional<Subscription> existing = repository.find(userId);
        if (state.isEmpty()) {
            // RevenueCat 에 이 사람의 스토어 entitlement 가 없다(산 적 없음, 다른 계정으로 옮겨짐). 스토어 줄이 남아 있으면 끝낸다.
            if (existing.isPresent() && !existing.get().toss() && existing.get().status() != Status.EXPIRED) {
                return repository.expireStore(userId, now) ? Outcome.APPLIED : Outcome.UNCHANGED;
            }
            return Outcome.UNCHANGED;
        }
        StoreState next = state.get();
        boolean nextPro = BillingRules.pro(next.status(), next.periodEnd(), now, next.provider());
        if (existing.isPresent() && existing.get().toss() && existing.get().status() != Status.EXPIRED
                && !(nextPro && existing.get().status() == Status.PAST_DUE)) {
            // 토스로 이용 중인 줄은 덮지 않는다(사람당 한 줄).
            return nextPro ? Outcome.BLOCKED : Outcome.UNCHANGED;
        }
        if (existing.isEmpty() && next.status() == Status.EXPIRED) {
            // 끝난 옛 구매만 있다 — 빈 줄을 새로 만들지 않는다.
            return Outcome.UNCHANGED;
        }
        StoreSave saved = repository.saveStore(userId, next, now);
        if (saved == StoreSave.BLOCKED) {
            // 그사이 토스 결제가 들어왔거나, 더 늦게 읽은 상태가 먼저 적혔거나, 사람이 없다(탈퇴).
            return nextPro && repository.find(userId).filter(StoreBillingService::paidOnTheWeb).isPresent()
                    ? Outcome.BLOCKED : Outcome.UNCHANGED;
        }
        return Outcome.APPLIED;
    }

    private static boolean paidOnTheWeb(Subscription sub) {
        return sub.toss() && (sub.status() == Status.ACTIVE || sub.status() == Status.CANCELED);
    }
}
