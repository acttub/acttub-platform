package com.acttub.actingapi.billing.billing.app;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.StoreState;

/**
 * 구독·카드 등록 창·결제 기록의 저장(SOMA-818). 구현은 {@code adapter.db} 의 native SQL 이다.
 *
 * <p>상태를 바꾸는 쓰기는 모두 <b>조건부 갱신</b>이다 — 사용자의 해지와 스케줄러의 자동결제가 겹쳐도 서로의 결과를
 * 덮어쓰지 않는다.
 */
public interface BillingRepository {

    Optional<Subscription> find(UUID userId);

    Optional<Subscription> findById(UUID subscriptionId);

    /** 회원(게스트 포함) 가입 시각 — users.created_at. 없는 사용자면 비어 있다. 기존 회원 무료 한도 유예 판정용. */
    Optional<Instant> signedUpAt(UUID userId);

    /** 결제내역 메일을 받을 주소(users.email). 없으면 비어 있다. */
    Optional<String> email(UUID userId);

    /** 메일 인사에 쓰는 이름(프로필 이름 user_profiles.name, 없으면 users.nickname). 없으면 비어 있다. */
    Optional<String> displayName(UUID userId);

    /** 약관 v2(type=terms, version=v2, locale=ko)의 발행 시각 — consent_documents.published_at. 아직 없으면 비어 있다. */
    Optional<Instant> termsV2PublishedAt();

    /**
     * 카드 없이 서버가 준 Pro 기간(billing_pro_grants) 중 지금 유효한 것의 가장 늦은 끝. 없으면 비어 있다. 부여는 SQL·관리
     * 경로로만 하고 이 저장소는 읽기만 한다.
     */
    Optional<Instant> grantEnd(UUID userId, Instant now);

    // ── 카드 등록 창 ────────────────────────────────────────────────

    void openCheckout(Checkout checkout);

    /** 열려 있고 만료되지 않은 창을 processing 으로 한 번만 집는다. 두 번째 호출은 비어 있다. */
    Optional<Checkout> claimCheckout(String stateHash, Instant now);

    /** 열려 있고 만료되지 않은 창을 읽기만 한다(결제 창 페이지). */
    Optional<Checkout> findOpenCheckout(String stateHash, Instant now);

    void finishCheckout(UUID checkoutId, String status, String resultCode, Instant now);

    // ── 구독 ───────────────────────────────────────────────────────

    /**
     * 새 빌링키(암호문)와 카드를 저장한다. 구독 줄이 없으면 expired 로 만든다(첫 결제가 끝나야 active).
     *
     * @return 구독 id. 탈퇴가 먼저 끝났으면 저장하지 않고 {@code null}
     */
    UUID saveCard(UUID userId, String customerKey, String sealedBillingKey, String cardCompany, String cardNumber,
            Instant now);

    /**
     * 첫 결제를 연다. 계정 행과 구독 줄을 차례로 잠그고, 계정이 활성이고 아직 구독 전(expired)인 토스 줄이고 결과를 모르는 결제가
     * 없을 때만 고른 요금제와 그 금액을 적고 결제({@code payment}, unknown)를 넣는다. 같은 사람의 다른 첫 결제는 잠금을 기다렸다가
     * 이 결제를 보고 열지 않는다 — 이용 중인 구독의 요금제도 바꾸지 않는다.
     */
    FirstPaymentOpening openFirstPayment(Payment payment, BillingRules.Plan plan, Instant now);

    /**
     * 승인된 첫 결제를 done 으로 적고 같은 트랜잭션에서 구독을 그 결제의 기간으로 연다(expired → active). 그래서 done 이 적힌 뒤
     * 구독이 열리기 전에 다른 첫 결제가 열리지 않는다.
     *
     * @return 계정이 활성이 아니거나(탈퇴) 구독이 이미 expired 가 아니면 열지 않고 {@link PaidEffect#UNSERVED} 다
     */
    PaidEffect finishFirstPayment(Payment payment, String approvedAt, Instant now);

    /**
     * 승인된 자동결제를 done 으로 적고 같은 트랜잭션에서 구독을 그 결제의 기간으로 넘긴다({@link #advance} 와 같은 조건). 그래서 done 만
     * 적히고 기간이 남은 채 서버가 멈추지 않는다(SOMA-1284).
     *
     * @return 그 사이 구독이 끝났거나(탈퇴·past_due 해지·만료) 기간이 이미 다르면 넘기지 않고 {@link PaidEffect#UNSERVED} 다
     */
    PaidEffect finishRenewal(Payment payment, String approvedAt, Instant now);

    /**
     * 자동결제 성공 — 다음 기간. canceled 는 canceled 로 남고, past_due 는 active 로 돌아간다. 그 기간 시작이 지금 기간의 끝인
     * active·canceled·past_due 줄만 바뀐다. 바뀌었으면 true.
     */
    boolean advance(UUID subscriptionId, Instant periodStart, Instant periodEnd, Instant now);

    /**
     * 자동결제 실패. 읽어 둔 구독({@code read})의 상태·기간 끝·재시도 횟수가 그대로이고 active·past_due 일 때만 바꾼다 — 읽은 뒤
     * 다른 시도가 결제해 기간을 넘겼으면 그 기간을 past_due 로 되돌리지 않는다(SOMA-1283). 바뀌었으면 true.
     */
    boolean markPastDue(Subscription read, int retryCount, Instant nextRetryAt, Instant now);

    /**
     * Pro 끝 — 빌링키를 지운다. 읽어 둔 구독({@code read})의 상태·기간 끝·재시도 횟수가 그대로일 때만이다 — 읽은 뒤 결제된 기간을
     * 지우지 않는다(SOMA-1283). 바뀌었으면 true.
     */
    boolean expire(Subscription read, Instant now);

    /**
     * 첫 결제가 거절된 카드 등록 줄의 빌링키를 지운다. 아직 expired 인 줄만 — 그 사이 다른 창으로 구독했으면 그 키는 쓰이므로
     * 그대로 둔다.
     */
    void dropUnpaidKey(UUID subscriptionId, Instant now);

    /** active 만 canceled 로. 바뀌었으면 true. */
    boolean cancel(UUID subscriptionId, Instant now);

    /**
     * 기간이 지났거나(active·canceled) 다시 시도할 때가 된(past_due) 구독 하나를 점유한다. 결과를 모르는 결제가 있는 구독은
     * 집지 않는다 — 그 결제를 같은 키로 다시 물어 결론이 날 때까지 새로 결제하지 않는다.
     */
    Optional<UUID> claimDue(Instant now, Duration lease);

    /**
     * 이 구독을 {@link #claimDue} 와 같은 점유로 집는다. 점유가 비었거나 지났을 때만 집고 true 다. 결과 모름 재확인과 카드 바꾸기의
     * 즉시 재시도가 쓴다 — 같은 구독의 결제 시도와 그 결과 반영은 한 번에 하나만 돈다(SOMA-1283).
     */
    boolean claim(UUID subscriptionId, Instant now, Duration lease);

    void release(UUID subscriptionId);

    // ── 결제 기록 ───────────────────────────────────────────────────

    /** 주문 ID 가 이미 있으면 아무것도 하지 않고 false. */
    boolean insertPayment(Payment payment);

    Optional<Payment> findPayment(String orderId);

    /**
     * 결과를 아직 모르는 결제가 있는가 — 있으면 새 구독 결제를 열지 않는다. 결제 기록의 상태는 unknown·done·failed 이고, 끝난 값(done·failed)이
     * 아니면 모두 결과를 모르는 것으로 읽는다. 승인 전 기록을 pending 으로 넣던 옛 서버가 배포 중에 멈춰 남긴 행도 그래서 다시 묻는다.
     */
    boolean hasUnresolvedPayment(UUID userId);

    /** 이 구독의 이 기간에 대한 가장 마지막 시도. */
    Optional<Payment> lastPayment(UUID subscriptionId, Instant periodStart);

    /** 결과 모름·실패를 적는다. done 이 된 결제는 바꾸지 않는다. 승인은 {@link #finishFirstPayment}·{@link #finishRenewal} 이 적는다. */
    void finishPayment(String orderId, String status, String approvedAt, String failureCode, Instant now);

    /** 결과를 모르는 결제 하나를 같은 키로 다시 물을 차례로 집는다(updated_at 을 now 로 미뤄 겹치지 않게). */
    Optional<Payment> claimUnknownPayment(Instant now, Duration quietFor, int maxChecks);

    /**
     * 구독 기간이 되지 못한 결제를 환불 대상으로 알렸다고 적는다(effect pending → refund). 효과가 아직 pending 인 done 결제만
     * 바뀐다(SOMA-1284).
     */
    void markRefundAlerted(String orderId, Instant now);

    /**
     * done 으로 적혔는데 효과가 아직 pending 인 결제 하나를 집는다 — 구독 기간이 되지 못했고 환불 알림을 적기 전에 서버가 멈춘 결제다.
     * 마지막으로 고친 뒤 {@code quietFor} 가 지난 것만 집고 updated_at 을 now 로 미뤄 겹치지 않게 한다(SOMA-1284).
     */
    Optional<Payment> claimUnsettledPayment(Instant now, Duration quietFor);

    // ── 스토어 구독(apple·google, 2단계, RevenueCat) ───────────────
    //
    // RevenueCat 조회는 사람마다 순번을 받고 시작한다(billing_store_reads, V127). 서버가 여럿이어도 DB 가 순번을 매기므로, 늦게
    // 시작한 조회의 결과가 먼저 반영됐으면 먼저 시작한 조회의 늦은 결과는 버린다. 결과를 반영하는 쓰기는 순번을 적는 갱신과 한
    // 트랜잭션이고 순번을 먼저 적는다(그 행 잠금이 한 사람의 쓰기를 줄 세운다). 실패한 조회는 순번을 적지 않으므로 앞서 시작한
    // 조회의 결과를 막지 않는다.

    /** 이 사람의 RevenueCat 조회에 순번을 하나 매겨 돌려준다. 활성 사용자가 아니면(탈퇴·없음) 매기지 않고 비어 있다. */
    OptionalLong issueStoreRead(UUID userId);

    /**
     * 순번 {@code ticket} 의 조회 결과가 쓸 것 없이 끝났다고 적는다(토스로 이용 중). 그 뒤에 시작한 조회의 결과가 이미 반영됐으면
     * 아무것도 바꾸지 않고 false 다 — 이 결과는 낡았다.
     */
    boolean settleStoreRead(UUID userId, long ticket);

    /**
     * 순번 {@code ticket} 의 조회 결과로 이 사람의 구독 줄을 RevenueCat 이 알려 준 스토어 구독 상태로 덮어쓴다(사람당 한 줄, 같은 값을
     * 다시 써도 결과가 같다). 토스로 이용 중인 줄(expired 가 아닌)은 덮지 않고, 활성 사용자가 아니면(탈퇴) 아무것도 쓰지 않으며, 끝난
     * 구매(expired)는 줄이 없으면 새로 만들지 않는다 — 셋 다 {@code BLOCKED}. 그 뒤에 시작한 조회의 결과가 이미 반영됐으면 아무것도
     * 쓰지 않고 {@code STALE} 이다.
     */
    StoreSave saveStore(UUID userId, StoreState state, Instant now, long ticket);

    /**
     * 순번 {@code ticket} 의 조회 결과(entitlement 없음)로 이 사람의 스토어 줄(apple·google)이 아직 expired 가 아니면 expired 로 바꾼다.
     * 바뀌었으면 true. 줄이 없어도 순번은 적는다. 그 뒤에 시작한 조회의 결과가 이미 반영됐으면 아무것도 바꾸지 않고 false 다.
     */
    boolean expireStore(UUID userId, Instant now, long ticket);

    enum StoreSave { SAVED, BLOCKED, STALE }

    /** 승인된 결제를 done 으로 적은 결과({@link #finishFirstPayment}·{@link #finishRenewal}). */
    enum PaidEffect {
        /** 구독 기간이 됐다(effect served). */
        SERVED,
        /** 돈은 나갔지만 구독 기간이 되지 못했다(effect pending). 부른 쪽이 환불 대상으로 알리고 {@link #markRefundAlerted} 로 적는다. */
        UNSERVED,
        /** 이미 done 이었다. 먼저 적은 쪽이 맡았으므로 아무것도 바꾸지 않았다. */
        ALREADY_DONE
    }

    /** {@link #openFirstPayment} 의 결과. */
    enum FirstPaymentOpening {
        /** 결제를 넣었다. 이 요청이 승인을 요청한다. */
        OPENED,
        /** 이미 구독 중이다(다른 창이 먼저 결제했다). */
        SUBSCRIBED,
        /** 다른 결제의 결과를 아직 모른다. */
        PENDING,
        /** 계정이 활성이 아니다(탈퇴가 먼저 끝났다). */
        WITHDRAWN
    }

    record Subscription(
            UUID id,
            UUID userId,
            BillingRules.Status status,
            String customerKey,
            String sealedBillingKey,
            String cardCompany,
            String cardNumber,
            long amount,
            Instant periodStart,
            Instant periodEnd,
            Instant canceledAt,
            int retryCount,
            Instant nextRetryAt,
            String provider,
            BillingRules.Plan plan) {
        public boolean toss() {
            return BillingRules.PROVIDER_TOSS.equals(provider);
        }
    }

    record Checkout(
            UUID id,
            UUID userId,
            String stateHash,
            BillingRules.Purpose purpose,
            String customerKey,
            String orderId,
            Instant expiresAt,
            BillingRules.Plan plan) {
    }

    record Payment(
            UUID id,
            UUID subscriptionId,
            UUID userId,
            String orderId,
            String kind,
            long amount,
            String status,
            Instant periodStart,
            Instant periodEnd,
            int attempt) {
    }
}
