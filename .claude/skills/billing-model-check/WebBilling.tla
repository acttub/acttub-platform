----------------------------- MODULE WebBilling -----------------------------
(***************************************************************************)
(* 웹 토스 결제·구독(docs/specs/billing/subscription.md)의 동시 실행 모델.   *)
(*                                                                         *)
(* 한 사람의 구독 줄 하나(billing_subscriptions)를 두고 카드 등록 창 콜백,  *)
(* 자동결제 스케줄러 서버, 해지 요청, 탈퇴, 스토어 구독, 사람이 한 환불,    *)
(* 서버 멈춤이 서로 끼어드는 모든 순서를 본다.                             *)
(*                                                                         *)
(* 한 걸음 = 코드의 트랜잭션 하나(저장소 메서드 하나) 또는 토스 호출 하나.  *)
(* 각 걸음 위 주석이 그 걸음의 코드 자리다. 경로는                          *)
(* apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/     *)
(* billing/ 아래이고, 줄 번호 없이 메서드 이름으로 가리킨다.                *)
(***************************************************************************)
EXTENDS Integers, FiniteSets

CONSTANTS
    SubscribeCheckouts, \* purpose subscribe 인 카드 등록 창들(문자열)
    CardCheckouts,      \* purpose change_card 인 카드 등록 창들(문자열)
    Workers,            \* RenewalWorker 를 돌리는 서버들(문자열)
    CanCancel,          \* 사용자가 POST /v2/billing/subscription/cancel 을 부를 수 있나
    CanWithdraw,        \* 탈퇴가 끼어들 수 있나
    CanStore,           \* 스토어(App Store·Play) 구독이 시작되고 끝날 수 있나
    CanRefund,          \* 사람이 토스 관리자에서 결제를 환불할 수 있나
    MaxCrashes,         \* 요청 중간에 서버가 멈추는 횟수의 상한
    InitShape,          \* 처음 구독 줄: "none" | "active" | "past_due" | "paid"(이번 기간의 결제 기록이 있는 active)
    MaxTime,            \* 시계의 끝(정수 눈금)
    Period,             \* 결제 기간 한 번의 길이(눈금)
    RetryDelay,         \* BillingRules.RETRY_DELAY(눈금)
    MaxRetries,         \* BillingRules.MAX_RETRIES
    MaxChecks           \* BillingRules.MAX_UNKNOWN_CHECKS. 다 물으면 눈금(하루)마다 한 번 더 묻는다(RenewalWorker.STUCK_QUIET)

Checkouts == SubscribeCheckouts \cup CardCheckouts
Purpose(c) == IF c \in SubscribeCheckouts THEN "subscribe" ELSE "change_card"
User == "user"
Procs == Checkouts \cup Workers \cup {User}

NoTime == -1
\* 모델이 다루는 수의 범위. 넘으면 TLC 가 "not in the domain" 오류로 멈춘다(모델의 범위가 작다는 뜻이지 결과가 아니다).
\* 자동결제 기간 시작은 시계 끝보다 두 기간까지 앞설 수 있다(늦은 실패 기록이 이미 넘긴 기간을 past_due 로 되돌린 경우).
\* 시도 번호는 재시도 한도보다 커질 수 있다(멈춘 서버, 카드 바꾸기의 즉시 재시도, 낡은 재시도 횟수로 적은 markPastDue).
MaxStart == MaxTime + 2 * Period
Times == {NoTime} \cup 0..(MaxStart + Period)
Attempts == 1..(MaxRetries + 2 + MaxCrashes + 2 * Cardinality(CardCheckouts) + MaxTime)

\* 주문 ID. 첫 결제는 창마다 하나(BillingRules.firstOrderId),
\* 자동결제는 (기간 시작, 시도 번호)마다 하나(BillingRules.renewalOrderId).
FirstOrders == {<<"first", c>> : c \in Checkouts}
RenewalOrders == {<<"renewal", s, a>> : s \in 0..MaxStart, a \in Attempts}
Orders == FirstOrders \cup RenewalOrders
NoOrder == <<"none">>

\* 빌링키. 창마다 토스에서 새 키를 받고, 처음부터 있던 구독의 키는 k0 다. 지워졌으면 NoKey.
NoKey == "nokey"
Keys == Checkouts \cup {"k0", NoKey}
IsFirst(o) == o[1] = "first"
Attempt(o) == IF IsFirst(o) THEN 1 ELSE o[3]

NoRow == [exists |-> FALSE, prov |-> "toss", status |-> "expired", key |-> NoKey, end |-> NoTime,
          retry |-> 0, next |-> NoTime, lease |-> "free"]
Blank == [t0 |-> 0, snap |-> NoRow, order |-> NoOrder, start |-> NoTime,
          end |-> NoTime, charge |-> "none", result |-> "none", resp |-> "none"]

VARIABLES
    now,        \* 시계
    userActive, \* users.status 가 active 인가
    row,        \* billing_subscriptions 의 이 사람 줄
    chk,        \* billing_checkouts.status, 창마다
    pay,        \* billing_payments, 주문마다 [st, eff, start, checks]. eff 는 effect 열: none(NULL) | pending(승인됐지만
                \* 구독 기간이 되지 못해 환불 알림이 남음) | served | refund(알림이 나감)
    toss,       \* 토스 쪽 결제 결과, 주문마다: none | charged | declined | refunded(사람이 토스 관리자에서 환불했다)
    asked,      \* 토스가 그 주문의 결과를 정한 승인 요청의 빌링키. 멱등 키는 승인 주소와 함께 보고 주소에 빌링키가 들어간다
    served,     \* (기록용) 구독 기간이 된 주문들
    alerted,    \* (기록용) 환불 알림(RefundNotifier)이 나간 주문들
    pc,         \* 프로세스마다 다음 걸음
    loc,        \* 프로세스마다 지역 변수(읽어 둔 줄, 주문, 결과)
    crashes     \* 지금까지 멈춘 횟수

vars == <<now, userActive, row, chk, pay, toss, asked, served, alerted, pc, loc, crashes>>

IdlePcs == {"unopened", "waiting", "gone", "idle"}
Quiescent == \A p \in Procs : pc[p] \in IdlePcs
End(o) == pay[o].start + Period
Overlap(o1, o2) == pay[o1].start < End(o2) /\ pay[o2].start < End(o1)

\* 메모리의 줄(snap)을 읽은 뒤 토스에 묻는 중이거나 막 물은 주문
InFlight(o) == \E p \in Procs :
    loc[p].order = o /\ pc[p] \in {"f_read", "f_send", "f_record", "r_existing", "r_send", "r_recheck", "r_ask", "r_record",
                                   "u_claim", "u_find", "u_send", "u_ask", "u_record"}

----------------------------------------------------------------------------
(* 처음 상태 *)

InitRow ==
    CASE InitShape = "none" -> NoRow
      [] InitShape = "active" ->
            [NoRow EXCEPT !.exists = TRUE, !.status = "active", !.key = "k0", !.end = 0]
      [] InitShape = "paid" ->
            [NoRow EXCEPT !.exists = TRUE, !.status = "active", !.key = "k0", !.end = Period]
      [] InitShape = "past_due" ->
            [NoRow EXCEPT !.exists = TRUE, !.status = "past_due", !.key = "k0", !.end = 0,
                          !.retry = 1, !.next = 0]

InitPay ==
    [o \in Orders |->
        IF InitShape = "past_due" /\ o = <<"renewal", 0, 1>>
        THEN [st |-> "failed", eff |-> "none", start |-> 0, checks |-> 0]
        ELSE IF InitShape = "paid" /\ o = <<"renewal", 0, 1>>
        THEN [st |-> "done", eff |-> "served", start |-> 0, checks |-> 0]
        ELSE [st |-> "absent", eff |-> "none", start |-> IF IsFirst(o) THEN NoTime ELSE o[2], checks |-> 0]]

Init ==
    /\ now = 0
    /\ userActive = TRUE
    /\ row = InitRow
    /\ chk = [c \in Checkouts |-> "none"]
    /\ pay = InitPay
    /\ toss = [o \in Orders |->
                 IF o # <<"renewal", 0, 1>> THEN "none"
                 ELSE CASE InitShape = "past_due" -> "declined"
                        [] InitShape = "paid" -> "charged"
                        [] OTHER -> "none"]
    /\ asked = [o \in Orders |-> IF InitShape \in {"past_due", "paid"} /\ o = <<"renewal", 0, 1>> THEN "k0" ELSE NoKey]
    /\ served = IF InitShape = "paid" THEN {<<"renewal", 0, 1>>} ELSE {}
    /\ alerted = {}
    /\ pc = [p \in Procs |-> IF p \in Checkouts THEN "unopened" ELSE "idle"]
    /\ loc = [p \in Procs |-> Blank]
    /\ crashes = 0

----------------------------------------------------------------------------
(* 저장소 문장. 조건은 SQL 의 WHERE 그대로다(billing/billing/PostgresBillingStatusTransitions). *)

\* PostgresBillingStatusTransitions.advance: provider = toss and status in (active, canceled, past_due) and current_period_end = :start
Advanced(start) == row.exists /\ row.prov = "toss" /\ row.status \in {"active", "canceled", "past_due"} /\ row.end = start
AdvanceRow(start, end) ==
    IF Advanced(start)
    THEN [row EXCEPT !.status = IF row.status = "canceled" THEN "canceled" ELSE "active",
                     !.end = end, !.retry = 0, !.next = NoTime]
    ELSE row

\* PostgresBillingStatusTransitions.expireForWithdrawal: where userId = :userId (상태 조건 없음)
ExpireRow == IF row.exists THEN [row EXCEPT !.status = "expired", !.key = NoKey, !.next = NoTime] ELSE row

\* 읽어 둔 줄(snap)과 상태·기간 끝·재시도 횟수가 같다: status = :readStatus and retry_count = :readRetry
\* and current_period_end = :readPeriodEnd (기간이 없으면 is null)
SameAsRead(snap) == row.exists /\ row.status = snap.status /\ row.end = snap.end /\ row.retry = snap.retry

\* PostgresBillingStatusTransitions.expire: 읽어 둔 그대로일 때만
ExpireIfSameRow(snap) == IF SameAsRead(snap) THEN [row EXCEPT !.status = "expired", !.key = NoKey, !.next = NoTime] ELSE row

\* PostgresBillingStatusTransitions.markPastDue: status in (active, past_due) 이고 읽어 둔 그대로일 때만
MarkPastDueRow(snap, retry, next) ==
    IF SameAsRead(snap) /\ row.status \in {"active", "past_due"}
    THEN [row EXCEPT !.status = "past_due", !.retry = retry, !.next = next]
    ELSE row

\* BillingSubscriptionJpaRepository.dropUnpaidKey: status = expired and billing_key is not null
DropUnpaidKeyRow == IF row.exists /\ row.status = "expired" THEN [row EXCEPT !.key = NoKey] ELSE row

\* BillingPaymentJpaRepository.finish: status <> 'done'. 거절·결과 모름만 이 걸음으로 적는다(승인은 FinishPaid).
Finish(o, st) == IF pay[o].st # "done" THEN [pay EXCEPT ![o].st = st] ELSE pay

\* BillingRepository.finishPaid — 한 트랜잭션에서 done(effect pending)을 적고, 구독 기간이 됐으면(ok) effect 를 served 로 바꾼다.
\* 이미 done 이면 0행이라 아무것도 하지 않는다(PaidEffect.ALREADY_DONE).
FinishPaid(o, ok) ==
    IF pay[o].st = "done" THEN pay
    ELSE [pay EXCEPT ![o].st = "done", ![o].eff = IF ok THEN "served" ELSE "pending"]

\* BillingSubscriptionJpaRepository.saveStore 의 WHERE: provider <> toss or status = expired or
\* (status = past_due and 새 상태 in (active, canceled)). 모델의 스토어 구독은 늘 active 로 시작한다.
StoreCanTake == ~row.exists \/ row.prov = "store" \/ row.status \in {"expired", "past_due"}

\* 다른 서버가 done 을 적은 뒤 환불 대상으로 알리는 중인 주문
Settling(o) == \E p \in Procs : loc[p].order = o /\ pc[p] \in {"alerting", "marking"}

\* BillingSubscriptionJpaRepository.claim: lease_until is null or lease_until < :now (점유가 비었거나 지났다)
Claimable == row.exists /\ row.lease \in {"free", "stale"}

RespToSt(r) == CASE r = "charged" -> "done" [] r = "declined" -> "failed" [] r = "lost" -> "unknown"
RespToCharge(r) == CASE r = "charged" -> "DONE" [] r = "declined" -> "FAILED" [] r = "lost" -> "UNKNOWN"

----------------------------------------------------------------------------
(* 토스 승인 요청(TossBillingGateway.approve, Idempotency-Key = 주문 ID, 읽어 둔 줄의 빌링키로).
   첫 요청에서 토스가 결과를 정하고, 같은 빌링키로 다시 물으면 같은 결과다. 다른 빌링키로 다시 보내면 토스는 새 요청으로 본다 —
   이미 승인한 주문이면 DUPLICATED_ORDER_ID(결과 모름)이고, 거절한 주문이면 새로 정한다.
   응답은 오거나(DONE·거절) 사라진다(시간 초과·5xx·IDEMPOTENT_REQUEST_PROCESSING·검증 불일치 = 결과 모름). *)
Approve(p, o, nextPc) ==
    LET key == loc[p].snap.key
        fresh == toss[o] = "none" \/ (toss[o] = "declined" /\ asked[o] # key)
    IN
    \E outcome \in (IF fresh THEN {"charged", "declined"} ELSE {toss[o]}) :
    \E delivered \in (IF ~fresh /\ (asked[o] # key \/ toss[o] = "refunded") THEN {FALSE} ELSE BOOLEAN) :
        /\ toss' = [toss EXCEPT ![o] = outcome]
        /\ asked' = IF fresh THEN [asked EXCEPT ![o] = key] ELSE asked
        /\ loc' = [loc EXCEPT ![p].resp = IF delivered THEN outcome ELSE "lost"]
        /\ pc' = [pc EXCEPT ![p] = nextPc]

(* recheck — 늘 주문 ID 로 결제를 먼저 조회한다(gateway.lookup, GET /v1/payments/orders/{orderId}). 조회는 토스의 결과를 바꾸지 않는다.
   토스가 정한 결과(DONE·ABORTED)가 오거나, 결과 모름이거나(응답을 잃음·조회 실패·환불된 결제), 주문 없음(404)이다. 정한 결과가 조회에
   늦게 보일 수 있어 404 는 언제나 나올 수 있다. 404 이고 읽어 둔 줄에 빌링키가 있으면 승인을 다시 요청하러 가고(askPc), 없으면 결과
   모름이다. 승인을 다시 요청하지 않는 15일 뒤(BillingRules.APPROVAL_RETRY_WINDOW)는 결과 모름에 들어 있다. *)
Lookup(p, o, askPc, recordPc) ==
    \E answer \in {"lost", "notfound"} \cup (IF toss[o] = "none" THEN {} ELSE {toss[o]}) :
        IF answer = "notfound" /\ loc[p].snap.key # NoKey
        THEN /\ pc' = [pc EXCEPT ![p] = askPc]
             /\ UNCHANGED loc
        ELSE /\ pc' = [pc EXCEPT ![p] = recordPc]
             /\ loc' = [loc EXCEPT ![p].resp = IF answer \in {"charged", "declined"} THEN answer ELSE "lost"]

----------------------------------------------------------------------------
(* 카드 등록 창 열기: CheckoutService.startCheckout. 앱 게이트가 요청 앞머리에서 계정을 본다. *)

\* repository.find(userId) 와 purpose 검사(409 already_subscribed·no_subscription)
StartCheckoutFind(c) ==
    /\ pc[c] = "unopened" /\ userActive
    /\ LET st == IF row.exists THEN row.status ELSE "expired" IN
       pc' = [pc EXCEPT ![c] =
                IF Purpose(c) = "subscribe" /\ st # "expired" THEN "gone"
                ELSE IF Purpose(c) = "change_card" /\ st = "expired" THEN "gone"
                ELSE IF Purpose(c) = "subscribe" THEN "start_unresolved"
                ELSE "start_open"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, loc, crashes>>

\* repository.hasUnresolvedPayment(userId) — 결과 모르는 결제가 있으면 409 payment_pending
StartCheckoutUnresolved(c) ==
    /\ pc[c] = "start_unresolved"
    /\ pc' = [pc EXCEPT ![c] = IF \E o \in Orders : pay[o].st = "unknown" THEN "gone" ELSE "start_open"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, loc, crashes>>

\* repository.openCheckout — billing_checkouts 에 open 줄을 넣는다
StartCheckoutOpen(c) ==
    /\ pc[c] = "start_open"
    /\ chk' = [chk EXCEPT ![c] = "open"]
    /\ pc' = [pc EXCEPT ![c] = "waiting"]
    /\ UNCHANGED <<now, userActive, row, pay, toss, asked, served, alerted, loc, crashes>>

----------------------------------------------------------------------------
(* 토스 성공 콜백: CheckoutService.complete → register *)

\* repository.claimCheckout — open 창을 processing 으로 한 번만 집는다. 못 집으면 INVALID.
CallbackClaim(c) ==
    /\ pc[c] = "waiting"
    /\ IF chk[c] = "open"
       THEN /\ chk' = [chk EXCEPT ![c] = "processing"]
            /\ pc' = [pc EXCEPT ![c] = "issuing"]
            /\ loc' = [loc EXCEPT ![c].t0 = now]
       ELSE /\ pc' = [pc EXCEPT ![c] = "gone"]
            /\ UNCHANGED <<chk, loc>>
    /\ UNCHANGED <<now, userActive, row, pay, toss, asked, served, alerted, crashes>>

\* gateway.issue — 빌링키 발급. 실패하면 승인을 시도하지 않는다(Result.FAILED).
CallbackIssue(c) ==
    /\ pc[c] = "issuing"
    /\ \/ /\ pc' = [pc EXCEPT ![c] = "saving"]
          /\ UNCHANGED loc
       \/ /\ pc' = [pc EXCEPT ![c] = "finishing"]
          /\ loc' = [loc EXCEPT ![c].result = "failed"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* repository.saveCard — users 행을 잠그고 활성일 때만 카드를 저장한다(없으면 expired 줄을 만든다). 끝나지 않은 스토어 구독 줄은
\* 바꾸지 않는다(on conflict … where provider = toss or status = expired). 저장하지 못했으면 결제하지 않고 Result.FAILED.
CallbackSaveCard(c) ==
    /\ pc[c] = "saving"
    /\ IF ~userActive \/ (row.exists /\ row.prov = "store" /\ row.status # "expired")
       THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "failed"]
            /\ UNCHANGED row
       ELSE /\ row' = [row EXCEPT !.exists = TRUE, !.prov = "toss", !.key = c]
            /\ pc' = [pc EXCEPT ![c] = IF Purpose(c) = "change_card" THEN "reading" ELSE "f_open"]
            /\ UNCHANGED loc
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* change_card: repository.findById — past_due 면 retryWithNewCard. 창을 연 뒤 구독이 끝났으면(expired) 키를 지우러 간다.
CallbackRead(c) ==
    /\ pc[c] = "reading"
    /\ CASE row.status = "past_due" ->
              /\ pc' = [pc EXCEPT ![c] = "k_claim"]
              /\ UNCHANGED loc
         [] row.status = "expired" ->
              /\ pc' = [pc EXCEPT ![c] = "k_drop"]
              /\ UNCHANGED loc
         [] row.status \in {"active", "canceled"} ->
              /\ pc' = [pc EXCEPT ![c] = "finishing"]
              /\ loc' = [loc EXCEPT ![c].result = "done"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* change_card: 끝난 구독이면 repository.dropUnpaidKey 뒤 Result.FAILED
CardDropKey(c) ==
    /\ pc[c] = "k_drop"
    /\ row' = DropUnpaidKeyRow
    /\ pc' = [pc EXCEPT ![c] = "finishing"]
    /\ loc' = [loc EXCEPT ![c].result = "failed"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* retryWithNewCard → repository.claim — 스케줄러와 같은 점유. 못 집으면 바로 결제하지 않고 Result.UNKNOWN(다른 서버가 결제하는 중).
CardClaim(c) ==
    /\ pc[c] = "k_claim"
    /\ IF Claimable
       THEN /\ row' = [row EXCEPT !.lease = c]
            /\ pc' = [pc EXCEPT ![c] = "k_read"]
            /\ UNCHANGED loc
       ELSE /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "unknown"]
            /\ UNCHANGED row
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* retryWithNewCard → repository.findById — 점유한 뒤 다시 읽어 아직 past_due 일 때만 renew. 그 사이 끝난 구독이면 Result.FAILED.
CardRead(c) ==
    /\ pc[c] = "k_read"
    /\ IF row.status = "past_due"
       THEN /\ pc' = [pc EXCEPT ![c] = "r_last"]
            /\ loc' = [loc EXCEPT ![c].snap = row]
       ELSE /\ pc' = [pc EXCEPT ![c] = "k_release"]
            /\ loc' = [loc EXCEPT ![c].result = IF row.status = "expired" THEN "failed" ELSE "done"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* retryWithNewCard 의 finally → repository.release
CardRelease(c) ==
    /\ pc[c] = "k_release"
    /\ row' = IF row.exists THEN [row EXCEPT !.lease = "free"] ELSE row
    /\ pc' = [pc EXCEPT ![c] = "finishing"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, loc, crashes>>

\* subscribe: repository.openFirstPayment — users 행과 구독 줄을 차례로 FOR UPDATE 로 잡고, 계정이 활성이고 expired 토스 줄이고 결과
\* 모르는 결제가 없을 때만 (요금제를 적고) 첫 결제를 unknown 으로 넣는다. 탈퇴했으면 FAILED(WITHDRAWN), 이미 구독 중이면 DONE,
\* 결과 모르는 결제가 있으면 UNKNOWN 으로 돌아간다. 첫 결제의 기간은 콜백이 시작한 시각부터 한 기간이다.
FirstOpen(c) ==
    /\ pc[c] = "f_open"
    /\ LET o == <<"first", c>> IN
       IF ~userActive
       THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "failed"]
            /\ UNCHANGED pay
       ELSE IF row.prov # "toss" \/ row.status # "expired"
       THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "done"]
            /\ UNCHANGED pay
       ELSE IF \E o2 \in Orders : pay[o2].st = "unknown"
       THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "unknown"]
            /\ UNCHANGED pay
       ELSE /\ pay' = [pay EXCEPT ![o] = [st |-> "unknown", eff |-> "none", start |-> loc[c].t0, checks |-> 0]]
            /\ pc' = [pc EXCEPT ![c] = "f_read"]
            /\ loc' = [loc EXCEPT ![c].order = o, ![c].start = loc[c].t0, ![c].end = loc[c].t0 + Period]
    /\ UNCHANGED <<now, userActive, row, chk, toss, asked, served, alerted, crashes>>

\* repository.findById — 승인에 쓸 빌링키를 읽는다
FirstRead(c) ==
    /\ pc[c] = "f_read"
    /\ loc' = [loc EXCEPT ![c].snap = row]
    /\ pc' = [pc EXCEPT ![c] = "f_send"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* ask — 읽어 둔 줄에 빌링키가 없으면 토스에 묻지 않고 failed 로 적는다(방금 넣은 주문이라 토스에 간 적이 없다). 있으면 승인을 요청한다.
FirstSend(c) ==
    /\ pc[c] = "f_send"
    /\ LET o == loc[c].order IN
       IF loc[c].snap.key = NoKey
       THEN /\ pay' = Finish(o, "failed")
            /\ loc' = [loc EXCEPT ![c].charge = "FAILED"]
            /\ pc' = [pc EXCEPT ![c] = "f_apply"]
            /\ UNCHANGED <<toss, asked>>
       ELSE /\ Approve(c, o, "f_record")
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, served, alerted, crashes>>

\* ask → recordDone: 승인이면 repository.finishFirstPayment — 한 트랜잭션에서 done 을 적고, 계정이 활성이고 구독이 expired 면
\* active 로 열고 served 로 적는다(activate 는 provider = toss·status = expired 조건). 이미 done 이었으면
\* 아무것도 하지 않는다. 열지 못하면 REFUND(환불 알림으로). 거절·결과 모름이면 repository.finishPayment.
FirstCanOpen == userActive /\ row.prov = "toss" /\ row.status = "expired"
FirstOpenedBy(p) ==
    LET o == loc[p].order IN
    /\ pay' = FinishPaid(o, FirstCanOpen)
    /\ IF pay[o].st # "done" /\ FirstCanOpen
       THEN /\ row' = [row EXCEPT !.status = "active", !.end = loc[p].end, !.retry = 0, !.next = NoTime]
            /\ served' = served \cup {o}
       ELSE UNCHANGED <<row, served>>
FirstOpened(p) == pay[loc[p].order].st = "done" \/ FirstCanOpen

FirstRecord(c) ==
    /\ pc[c] = "f_record"
    /\ IF loc[c].resp = "charged"
       THEN /\ FirstOpenedBy(c)
            /\ IF FirstOpened(c)
               THEN /\ loc' = [loc EXCEPT ![c].charge = "DONE"]
                    /\ pc' = [pc EXCEPT ![c] = "f_apply"]
               ELSE /\ loc' = [loc EXCEPT ![c].charge = "REFUND"]
                    /\ pc' = [pc EXCEPT ![c] = "alerting"]
       ELSE /\ pay' = Finish(loc[c].order, RespToSt(loc[c].resp))
            /\ loc' = [loc EXCEPT ![c].charge = RespToCharge(loc[c].resp)]
            /\ pc' = [pc EXCEPT ![c] = "f_apply"]
            /\ UNCHANGED <<row, served>>
    /\ UNCHANGED <<now, userActive, chk, toss, asked, alerted, crashes>>

\* register 의 switch(charge): DONE → 그대로, FAILED → repository.dropUnpaidKey, UNKNOWN → 그대로
FirstApply(c) ==
    /\ pc[c] = "f_apply"
    /\ CASE loc[c].charge = "DONE" ->
              /\ loc' = [loc EXCEPT ![c].result = "done"]
              /\ UNCHANGED row
         [] loc[c].charge = "FAILED" ->
              /\ row' = DropUnpaidKeyRow
              /\ loc' = [loc EXCEPT ![c].result = "failed"]
         [] loc[c].charge = "UNKNOWN" ->
              /\ loc' = [loc EXCEPT ![c].result = "unknown"]
              /\ UNCHANGED row
    /\ pc' = [pc EXCEPT ![c] = "finishing"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* repository.finishCheckout
CallbackFinish(c) ==
    /\ pc[c] = "finishing"
    /\ chk' = [chk EXCEPT ![c] = loc[c].result]
    /\ pc' = [pc EXCEPT ![c] = "gone"]
    /\ loc' = [loc EXCEPT ![c] = Blank]
    /\ UNCHANGED <<now, userActive, row, pay, toss, asked, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 환불 알림: SubscriptionService.alertRefund. 구독 기간이 되지 못한 승인 결제를 적은 쪽(첫 결제 콜백, 자동결제, 카드 재시도, 재확인)과
   스케줄러의 복구(claimUnsettledPayment)가 함께 쓴다. *)

\* refunds.refundNeeded — Slack 으로 환불 대상을 알린다
RefundAlert(p) ==
    /\ pc[p] = "alerting"
    /\ alerted' = alerted \cup {loc[p].order}
    /\ pc' = [pc EXCEPT ![p] = "marking"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, loc, crashes>>

\* repository.markRefundAlerted(BillingPaymentJpaRepository.settle: status = done and effect = pending) → 부른 쪽으로 돌아간다.
\* 구독을 점유한 스케줄러는 점유를 풀고, 복구하던 스케줄러는 쥔 것이 없어 바로 끝난다. 창은 REFUND 를 failed 로 닫는다.
RefundMark(p) ==
    /\ pc[p] = "marking"
    /\ LET o == loc[p].order IN
       pay' = IF pay[o].st = "done" /\ pay[o].eff = "pending" THEN [pay EXCEPT ![o].eff = "refund"] ELSE pay
    /\ IF p \in Workers
       THEN /\ pc' = [pc EXCEPT ![p] = IF row.lease = p THEN "w_release" ELSE "idle"]
            /\ loc' = IF row.lease = p THEN loc ELSE [loc EXCEPT ![p] = Blank]
       ELSE /\ pc' = [pc EXCEPT ![p] = IF IsFirst(loc[p].order) THEN "finishing" ELSE "k_release"]
            /\ loc' = [loc EXCEPT ![p].result = "failed"]
    /\ UNCHANGED <<now, userActive, row, chk, toss, asked, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 다음 기간 결제: SubscriptionService.renew → charge → ask → applyRenewal.
   RenewalWorker.process 와 change_card 콜백(retryWithNewCard)이 함께 쓴다. 둘 다 구독을 점유한 채 부른다.
   loc[p].snap 은 부른 쪽이 읽어 둔 줄이다. *)

\* 결제가 끝나면 부른 쪽으로 돌아가 점유를 푼다
Return(p, charge) ==
    IF p \in Workers
    THEN /\ pc' = [pc EXCEPT ![p] = "w_release"]
         /\ loc' = [loc EXCEPT ![p].charge = charge]
    ELSE /\ pc' = [pc EXCEPT ![p] = "k_release"]
         /\ loc' = [loc EXCEPT ![p].charge = charge,
                               ![p].result = CASE charge = "DONE" -> "done"
                                               [] charge = "UNKNOWN" -> "unknown"
                                               [] OTHER -> "failed"]

\* repository.lastPayment(sub, start) — 이 기간 시작의 가장 큰 시도 번호 결제(종류는 가리지 않는다)
RenewLast(p) ==
    /\ pc[p] = "r_last"
    /\ LET start == loc[p].snap.end
           seen == {o \in Orders : pay[o].st # "absent" /\ pay[o].start = start}
           top == {o \in seen : \A o2 \in seen : Attempt(o2) <= Attempt(o)}
       IN
       IF start = NoTime \/ loc[p].snap.prov # "toss"
       THEN Return(p, "FAILED")
       ELSE IF seen = {}
       THEN /\ pc' = [pc EXCEPT ![p] = "r_refunded"]
            /\ loc' = [loc EXCEPT ![p].order = <<"renewal", start, 1>>,
                                  ![p].start = start, ![p].end = start + Period]
       ELSE \E last \in top :
            CASE pay[last].st = "done" ->
                   /\ pc' = [pc EXCEPT ![p] = "r_advance_paid"]
                   /\ loc' = [loc EXCEPT ![p].order = last, ![p].start = start, ![p].end = start + Period]
              [] pay[last].st = "unknown" -> Return(p, "UNKNOWN")
              [] pay[last].st = "failed" ->
                   /\ pc' = [pc EXCEPT ![p] = "r_refunded"]
                   /\ loc' = [loc EXCEPT ![p].order = <<"renewal", start, Attempt(last) + 1>>,
                                         ![p].start = start, ![p].end = start + Period]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* serveRecorded: 이 기간의 앞선 시도가 이미 done 인데 기간이 그대로다 — 결제 없이 repository.advance. 0행이고 이미 그 기간도 아니면 환불
\* 알림으로. done 과 기간 넘기기를 따로 적던 옛 서버의 결제만 이 길로 온다(지금 코드끼리는 닿지 않는다). effect 는 바꾸지 않는다.
RenewAdvancePaid(p) ==
    /\ pc[p] = "r_advance_paid"
    /\ row' = AdvanceRow(loc[p].start, loc[p].end)
    /\ served' = IF Advanced(loc[p].start) THEN served \cup {loc[p].order} ELSE served
    /\ IF Advanced(loc[p].start) \/ row.end = loc[p].end
       THEN Return(p, "DONE")
       ELSE /\ pc' = [pc EXCEPT ![p] = "alerting"]
            /\ loc' = [loc EXCEPT ![p].charge = "REFUND"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, alerted, crashes>>

\* renew → repository.lastServedPayment 와 refundedAtToss(gateway.lookup) — 구독 기간이 된 마지막 결제를 사람이 토스에서 환불했는지 본다.
\* 환불했으면 구독을 끝내러 가고, 조회하지 못하면 미룬다(DEFERRED). 스케줄러는 점유를 풀지 않고 끝내 5분 뒤 다시 집히게 하고, 카드
\* 바꾸기는 점유를 풀고 Result.UNKNOWN 이다. DB 읽기와 조회를 한 걸음으로 그린다 — 사람의 환불은 도는 요청이 없을 때만 온다.
RenewRefunded(p) ==
    /\ pc[p] = "r_refunded"
    /\ LET paid == {o \in Orders : pay[o].st = "done" /\ pay[o].eff \in {"none", "served"}}
           last == {o \in paid : \A o2 \in paid : pay[o2].start <= pay[o].start}
       IN
       \/ /\ pc' = [pc EXCEPT ![p] = IF \E o \in last : toss[o] = "refunded" THEN "r_end" ELSE "r_fresh"]
          /\ UNCHANGED <<row, loc>>
       \/ /\ last # {}
          /\ IF p \in Workers
             THEN /\ row' = IF row.lease = p THEN [row EXCEPT !.lease = "stale"] ELSE row
                  /\ pc' = [pc EXCEPT ![p] = "idle"]
                  /\ loc' = [loc EXCEPT ![p] = Blank]
             ELSE /\ Return(p, "UNKNOWN")
                  /\ UNCHANGED row
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* 환불한 구독 → repository.expire(부른 쪽이 읽어 둔 줄) 뒤 FAILED
RenewEndRefunded(p) ==
    /\ pc[p] = "r_end"
    /\ row' = ExpireIfSameRow(loc[p].snap)
    /\ Return(p, "FAILED")
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* renew → repository.findById — 새로 결제하기 직전에 다시 읽는다. 해지·탈퇴·만료됐거나 기간·재시도 횟수가 바뀌었으면 승인을 요청하지
\* 않고 기록도 구독도 바꾸지 않은 채 FAILED 로 돌아간다. 빌링키가 없는 것은 여기서 거르지 않는다(ask 가 failed 로 적는다).
RenewFresh(p) ==
    /\ pc[p] = "r_fresh"
    /\ IF row.exists /\ row.prov = "toss" /\ row.status \in {"active", "past_due"}
          /\ row.end = loc[p].snap.end /\ row.retry = loc[p].snap.retry
       THEN /\ pc' = [pc EXCEPT ![p] = "r_insert"]
            /\ loc' = [loc EXCEPT ![p].snap = row]
       ELSE Return(p, "FAILED")
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* charge → repository.insertPayment(on conflict do nothing)
RenewInsert(p) ==
    /\ pc[p] = "r_insert"
    /\ LET o == loc[p].order IN
       IF pay[o].st = "absent"
       THEN /\ pay' = [pay EXCEPT ![o].st = "unknown", ![o].checks = 0]
            /\ pc' = [pc EXCEPT ![p] = "r_send"]
       ELSE /\ pc' = [pc EXCEPT ![p] = "r_existing"]
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, toss, asked, served, alerted, loc, crashes>>

\* 이미 있는 주문이면 repository.findPayment — done·failed 는 그 결과, unknown 은 recheck 로 다시 묻는다
RenewExisting(p) ==
    /\ pc[p] = "r_existing"
    /\ LET st == pay[loc[p].order].st IN
       IF st = "unknown"
       THEN /\ pc' = [pc EXCEPT ![p] = "r_recheck"]
            /\ UNCHANGED loc
       ELSE /\ pc' = [pc EXCEPT ![p] = "r_apply"]
            /\ loc' = [loc EXCEPT ![p].charge = IF st = "done" THEN "DONE" ELSE "FAILED"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* recheck — 조회
RenewRecheck(p) ==
    /\ pc[p] = "r_recheck"
    /\ Lookup(p, loc[p].order, "r_ask", "r_record")
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* recheck → ask — 토스에 없는 주문이라 읽어 둔 줄의 빌링키로 승인을 다시 요청한다
RenewAskAgain(p) ==
    /\ pc[p] = "r_ask"
    /\ Approve(p, loc[p].order, "r_record")
    /\ UNCHANGED <<now, userActive, row, chk, pay, served, alerted, crashes>>

\* ask — 방금 넣은 주문만 온다(빌링키가 없으면 토스에 간 적 없이 failed)
RenewSend(p) ==
    /\ pc[p] = "r_send"
    /\ LET o == loc[p].order IN
       IF loc[p].snap.key = NoKey
       THEN /\ pay' = Finish(o, "failed")
            /\ loc' = [loc EXCEPT ![p].charge = "FAILED"]
            /\ pc' = [pc EXCEPT ![p] = "r_apply"]
            /\ UNCHANGED <<toss, asked>>
       ELSE /\ Approve(p, o, "r_record")
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, served, alerted, crashes>>

\* ask → recordDone: 승인이면 repository.finishRenewal — 한 트랜잭션에서 done 을 적고 advance 하고, 넘겼으면 served 로 적는다.
\* 이미 done 이었으면 아무것도 하지 않는다. 넘기지 못하면 REFUND(환불 알림으로).
RenewalServedBy(p) ==
    LET o == loc[p].order
        ok == Advanced(pay[o].start)
    IN
    /\ pay' = FinishPaid(o, ok)
    /\ IF pay[o].st # "done" /\ ok
       THEN /\ row' = AdvanceRow(pay[o].start, End(o))
            /\ served' = served \cup {o}
       ELSE UNCHANGED <<row, served>>
RenewalServed(p) == pay[loc[p].order].st = "done" \/ Advanced(pay[loc[p].order].start)

\* 거절·결과 모름이면 repository.finishPayment
RenewRecord(p) ==
    /\ pc[p] = "r_record"
    /\ IF loc[p].resp = "charged"
       THEN /\ RenewalServedBy(p)
            /\ IF RenewalServed(p)
               THEN Return(p, "DONE")
               ELSE /\ pc' = [pc EXCEPT ![p] = "alerting"]
                    /\ loc' = [loc EXCEPT ![p].charge = "REFUND"]
       ELSE /\ pay' = Finish(loc[p].order, RespToSt(loc[p].resp))
            /\ loc' = [loc EXCEPT ![p].charge = RespToCharge(loc[p].resp)]
            /\ pc' = [pc EXCEPT ![p] = "r_apply"]
            /\ UNCHANGED <<row, served>>
    /\ UNCHANGED <<now, userActive, chk, toss, asked, alerted, crashes>>

\* applyRenewal(결제 직전에 읽은 줄, charge): FAILED 만 반영한다 — 재시도 횟수를 넘으면 expire 아니면 markPastDue. 승인은 finishRenewal 이
\* 이미 반영했다. expire·markPastDue 는 읽어 둔 줄을 넘겨 그 줄이 그대로일 때만 쓴다.
ApplyRenewalRow(p, charge) ==
    LET snap == loc[p].snap IN
    IF charge # "FAILED" THEN row
    ELSE IF snap.retry + 1 > MaxRetries THEN ExpireIfSameRow(snap)
    ELSE MarkPastDueRow(snap, snap.retry + 1, loc[p].t0 + RetryDelay)

RenewApply(p) ==
    /\ pc[p] = "r_apply"
    /\ row' = ApplyRenewalRow(p, loc[p].charge)
    /\ Return(p, loc[p].charge)
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 자동결제 스케줄러: RenewalWorker.runOnce *)

Due(t) ==
    /\ row.prov = "toss"
    /\ \/ row.status \in {"active", "canceled"} /\ row.end # NoTime /\ row.end <= t
       \/ row.status = "past_due" /\ row.next # NoTime /\ row.next <= t

\* repository.claimDue — FOR UPDATE SKIP LOCKED 와 5분 점유. 점유가 비었거나 지난 줄,
\* 결과를 모르는 결제가 없는 줄만 집는다(점유가 지난 줄 = 멈춘 서버가 잡고 있던 줄, lease = "stale").
WorkerClaimDue(w) ==
    /\ pc[w] = "idle"
    /\ row.exists /\ row.lease \in {"free", "stale"} /\ Due(now)
    /\ ~\E o \in Orders : pay[o].st = "unknown"
    /\ row' = [row EXCEPT !.lease = w]
    /\ pc' = [pc EXCEPT ![w] = "w_find"]
    /\ loc' = [loc EXCEPT ![w].t0 = now]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* repository.findById → process 의 switch(status)
WorkerFind(w) ==
    /\ pc[w] = "w_find"
    /\ LET t == loc[w].t0 IN
       /\ pc' = [pc EXCEPT ![w] =
            CASE row.prov # "toss" -> "w_release"
              [] row.prov = "toss" /\ row.status = "canceled" -> IF row.end = NoTime \/ row.end <= t THEN "w_expire" ELSE "w_release"
              [] row.prov = "toss" /\ row.status = "active" -> IF row.end # NoTime /\ row.end <= t THEN "r_last" ELSE "w_release"
              [] row.prov = "toss" /\ row.status = "past_due" -> IF row.next = NoTime \/ row.next <= t THEN "r_last" ELSE "w_release"
              [] row.prov = "toss" /\ row.status = "expired" -> "w_release"]
       /\ loc' = [loc EXCEPT ![w].snap = row]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* 해지해 둔 구독의 기간이 끝났다 — repository.expire(읽어 둔 줄)
WorkerExpireCanceled(w) ==
    /\ pc[w] = "w_expire"
    /\ row' = ExpireIfSameRow(loc[w].snap)
    /\ pc' = [pc EXCEPT ![w] = "w_release"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, loc, crashes>>

\* finally → repository.release(점유를 비운다)
WorkerRelease(w) ==
    /\ pc[w] = "w_release"
    /\ row' = IF row.exists THEN [row EXCEPT !.lease = "free"] ELSE row
    /\ pc' = [pc EXCEPT ![w] = "idle"]
    /\ loc' = [loc EXCEPT ![w] = Blank]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* repository.claimUnknownPayment — 10분 넘게 조용한 unknown 결제 하나. MAX_UNKNOWN_CHECKS 번 물었으면 하루 넘게 조용한 것만 집는다
\* (Tick 이 눈금마다 한 번 더 물을 수 있게 한다). 다 물었을 때의 알림(alertUnknown)은 상태를 바꾸지 않아 그리지 않는다.
\* 가정: 살아 있는 서버의 승인 호출은 10분 안에 끝난다. 그래서 다른 프로세스가 묻는 중인 주문은 집지 않는다.
WorkerClaimUnknown(w) ==
    /\ pc[w] = "idle"
    /\ \E o \in Orders :
        /\ pay[o].st = "unknown" /\ pay[o].checks < MaxChecks /\ ~InFlight(o)
        /\ pay' = [pay EXCEPT ![o].checks = pay[o].checks + 1]
        /\ pc' = [pc EXCEPT ![w] = "u_claim"]
        /\ loc' = [loc EXCEPT ![w].order = o, ![w].t0 = now,
                              ![w].start = pay[o].start, ![w].end = pay[o].start + Period]
    /\ UNCHANGED <<now, userActive, row, chk, toss, asked, served, alerted, crashes>>

\* reconcile → repository.claim — 스케줄러와 같은 점유. 못 집으면 이번에는 묻지 않는다(물은 횟수는 이미 셌다).
ReconcileClaim(w) ==
    /\ pc[w] = "u_claim"
    /\ IF Claimable
       THEN /\ row' = [row EXCEPT !.lease = w]
            /\ pc' = [pc EXCEPT ![w] = "u_find"]
            /\ UNCHANGED loc
       ELSE /\ pc' = [pc EXCEPT ![w] = "idle"]
            /\ loc' = [loc EXCEPT ![w] = Blank]
            /\ UNCHANGED row
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* reconcileClaimed → repository.findById
ReconcileFind(w) ==
    /\ pc[w] = "u_find"
    /\ loc' = [loc EXCEPT ![w].snap = row]
    /\ pc' = [pc EXCEPT ![w] = "u_send"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* reconcileClaimed → service.recheck(읽어 둔 줄, 그 결제) — 조회
ReconcileSend(w) ==
    /\ pc[w] = "u_send"
    /\ Lookup(w, loc[w].order, "u_ask", "u_record")
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* recheck → ask — 토스에 없는 주문이라 읽어 둔 줄의 빌링키로 승인을 다시 요청한다
ReconcileAskAgain(w) ==
    /\ pc[w] = "u_ask"
    /\ Approve(w, loc[w].order, "u_record")
    /\ UNCHANGED <<now, userActive, row, chk, pay, served, alerted, crashes>>

\* ask·recheck → recordDone. 승인이면 첫 결제는 FirstRecord, 자동결제는 RenewRecord 와 같은 트랜잭션이다(반영하지 못하면 환불 알림으로).
ReconcileRecord(w) ==
    /\ pc[w] = "u_record"
    /\ IF loc[w].resp = "charged"
       THEN LET first == IsFirst(loc[w].order)
                ok == IF first THEN FirstOpened(w) ELSE RenewalServed(w)
            IN
            /\ IF first THEN FirstOpenedBy(w) ELSE RenewalServedBy(w)
            /\ loc' = [loc EXCEPT ![w].charge = IF ok THEN "DONE" ELSE "REFUND"]
            /\ pc' = [pc EXCEPT ![w] = IF ok THEN "w_release" ELSE "alerting"]
       ELSE /\ pay' = Finish(loc[w].order, RespToSt(loc[w].resp))
            /\ loc' = [loc EXCEPT ![w].charge = RespToCharge(loc[w].resp)]
            /\ pc' = [pc EXCEPT ![w] = "u_apply"]
            /\ UNCHANGED <<row, served>>
    /\ UNCHANGED <<now, userActive, chk, toss, asked, alerted, crashes>>

\* reconcileClaimed 의 거절 반영: 첫 결제면 (읽어 둔 줄이 expired 일 때) dropUnpaidKey, 자동결제면 그 결제가 지금 기간의 다음 기간 것일
\* 때만 applyRenewal. 승인은 ReconcileRecord 가 이미 반영했다. 끝나면 reconcile 의 finally → repository.release.
ReconcileApply(w) ==
    /\ pc[w] = "u_apply"
    /\ LET o == loc[w].order
           snap == loc[w].snap
           charge == loc[w].charge
       IN
       row' = IF IsFirst(o)
              THEN IF charge = "FAILED" /\ snap.status = "expired" THEN DropUnpaidKeyRow ELSE row
              ELSE IF pay[o].start = snap.end THEN ApplyRenewalRow(w, charge) ELSE row
    /\ pc' = [pc EXCEPT ![w] = "w_release"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, loc, crashes>>

\* repository.claimUnsettledPayment — 10분 넘게 조용한 done·pending 결제 하나. 구독은 점유하지 않고 alertRefund 로 간다.
\* 가정: 살아 있는 서버는 done 을 적은 뒤 10분 안에 알림을 끝낸다. 그래서 다른 프로세스가 알리는 중인 주문은 집지 않는다.
WorkerClaimUnsettled(w) ==
    /\ pc[w] = "idle"
    /\ \E o \in Orders :
        /\ pay[o].st = "done" /\ pay[o].eff = "pending" /\ ~Settling(o)
        /\ pc' = [pc EXCEPT ![w] = "alerting"]
        /\ loc' = [loc EXCEPT ![w].order = o]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 해지: SubscriptionService.cancel — find 로 읽고, 읽은 상태에 따라 쓴다. 쓰기가 0행이면 다시 읽어 지금 상태대로 한다. *)

CancelFind ==
    /\ CanCancel /\ pc[User] = "idle" /\ userActive
    /\ row.exists /\ row.prov = "toss" /\ row.status \in {"active", "past_due"}
    /\ pc' = [pc EXCEPT ![User] = "c_write"]
    /\ loc' = [loc EXCEPT ![User].snap = row]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

\* cancelAsRead: ACTIVE → repository.cancel(provider = toss·status = active 일 때만), PAST_DUE → repository.expire(읽어 둔 줄 그대로일 때만).
\* 0행이면 다시 읽는다(c_find).
CancelWrite ==
    /\ pc[User] = "c_write"
    /\ LET snap == loc[User].snap
           wrote == IF snap.status = "active" THEN row.exists /\ row.prov = "toss" /\ row.status = "active" ELSE SameAsRead(snap)
       IN
       IF wrote
       THEN /\ row' = IF snap.status = "active" THEN [row EXCEPT !.status = "canceled"] ELSE ExpireIfSameRow(snap)
            /\ pc' = [pc EXCEPT ![User] = "idle"]
            /\ loc' = [loc EXCEPT ![User] = Blank]
       ELSE /\ pc' = [pc EXCEPT ![User] = "c_find"]
            /\ UNCHANGED <<row, loc>>
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, crashes>>

\* repository.findById — active·past_due 면 그 상태대로 다시 쓰고, canceled·expired 거나 스토어 구독으로 바뀌었으면 더 할 것이 없다
CancelReread ==
    /\ pc[User] = "c_find"
    /\ IF row.exists /\ row.prov = "toss" /\ row.status \in {"active", "past_due"}
       THEN /\ pc' = [pc EXCEPT ![User] = "c_write"]
            /\ loc' = [loc EXCEPT ![User].snap = row]
       ELSE /\ pc' = [pc EXCEPT ![User] = "idle"]
            /\ loc' = [loc EXCEPT ![User] = Blank]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, asked, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 탈퇴: 계정을 닫는 트랜잭션 하나(ProfileService.withdraw, 결제 단계는 PostgresBillingAccountErasure.erase BILLING) —
   users 를 비활성으로, expireForWithdrawal 로 구독을 expired 로(빌링키 삭제), closeOpenCheckoutsForWithdrawal 로 열린 창을 닫는다 *)
Withdraw ==
    /\ CanWithdraw /\ userActive
    /\ userActive' = FALSE
    /\ row' = ExpireRow
    /\ chk' = [c \in Checkouts |-> IF chk[c] = "open" THEN "failed" ELSE chk[c]]
    /\ UNCHANGED <<now, pay, toss, asked, served, alerted, pc, loc, crashes>>

(* 스토어 구독: StoreBillingService.apply(앱의 동기화와 RevenueCat 웹훅) → repository.saveStore. 활성 계정이고 줄이 비었거나, 스토어 줄이거나,
   끝났거나, 자동결제가 실패해 있는 토스 줄일 때만 쓴다. 더 늦게 읽은 상태가 적혀 있으면 쓰지 않는데(store_read_at), 모델은 읽은 순서를
   두지 않아 쓰는 경우를 모두 본다. 토스 칸과 점유를 비운다. 스토어 기간의 끝은 토스 기간과 마이크로초까지 같을 수
   없으므로 NoTime 으로 둔다. *)
StoreSave ==
    /\ CanStore /\ userActive /\ StoreCanTake
    /\ row.prov = "toss" \/ row.status # "active"
    /\ row' = [NoRow EXCEPT !.exists = TRUE, !.prov = "store", !.status = "active"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, pc, loc, crashes>>

\* 스토어 구독이 끝났다 — repository.expireStore 또는 expired 를 적는 saveStore
StoreEnd ==
    /\ CanStore /\ row.prov = "store" /\ row.status = "active"
    /\ row' = [row EXCEPT !.status = "expired"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted, pc, loc, crashes>>

(* 사람이 토스 관리자에서 구독 기간이 된 결제를 환불한다. 서버는 모른다. 가정: 도는 요청이나 결과를 모르는 결제가 있을 때는 하지 않는다. *)
OperatorRefund ==
    /\ CanRefund /\ Quiescent /\ \A o \in Orders : pay[o].st # "unknown"
    /\ \E o \in served :
        /\ toss[o] = "charged"
        /\ toss' = [toss EXCEPT ![o] = "refunded"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, asked, served, alerted, pc, loc, crashes>>

(* 서버가 요청 중간에 멈춘다. 지역 변수를 잃고, 쥐고 있던 점유는 5분 뒤 지난다(stale). *)
Crash(p) ==
    /\ crashes < MaxCrashes
    /\ pc[p] \notin IdlePcs \cup {"unopened"}
    /\ pc' = [pc EXCEPT ![p] = IF p \in Checkouts THEN "gone" ELSE "idle"]
    /\ loc' = [loc EXCEPT ![p] = Blank]
    /\ row' = IF row.exists /\ row.lease = p THEN [row EXCEPT !.lease = "stale"] ELSE row
    /\ crashes' = crashes + 1
    /\ UNCHANGED <<now, userActive, chk, pay, toss, asked, served, alerted>>

(* 시계 한 눈금은 재시도 간격(하루) 단위다. 가정: 요청 하나와 스케줄러의 일 하나는 한 눈금 안에 끝난다
   (TossBillingGateway.APPROVE_TIMEOUT 65초). 그래서 하던 일이 있는 동안에는 시계가 가지 않는다. 열린 채 기다리던 카드 등록
   창은 30분(BillingRules.CHECKOUT_TTL) 뒤 집을 수 없게 되므로 눈금이 넘어가면 버려진다. MAX_UNKNOWN_CHECKS 번 물은 결제는 하루에
   한 번 다시 묻는다. 그래서 눈금이 넘어갈 때 한 번 더 물을 수 있게 센 횟수를 하나 덜어 둔다. *)
Tick ==
    /\ now < MaxTime
    /\ \A p \in Procs : pc[p] \in IdlePcs
    /\ now' = now + 1
    /\ pc' = [p \in Procs |-> IF pc[p] = "waiting" THEN "gone" ELSE pc[p]]
    /\ pay' = [o \in Orders |-> IF pay[o].st = "unknown" /\ pay[o].checks = MaxChecks
                                THEN [pay[o] EXCEPT !.checks = MaxChecks - 1] ELSE pay[o]]
    /\ UNCHANGED <<userActive, row, chk, toss, asked, served, alerted, loc, crashes>>

----------------------------------------------------------------------------

Next ==
    \/ Tick
    \/ Withdraw
    \/ StoreSave \/ StoreEnd
    \/ OperatorRefund
    \/ CancelFind \/ CancelWrite \/ CancelReread
    \/ \E c \in Checkouts :
        \/ StartCheckoutFind(c) \/ StartCheckoutUnresolved(c) \/ StartCheckoutOpen(c)
        \/ CallbackClaim(c) \/ CallbackIssue(c) \/ CallbackSaveCard(c) \/ CallbackRead(c)
        \/ CardDropKey(c) \/ CardClaim(c) \/ CardRead(c) \/ CardRelease(c)
        \/ FirstOpen(c) \/ FirstRead(c) \/ FirstSend(c) \/ FirstRecord(c)
        \/ FirstApply(c) \/ CallbackFinish(c)
    \/ \E w \in Workers :
        \/ WorkerClaimDue(w) \/ WorkerFind(w) \/ WorkerExpireCanceled(w) \/ WorkerRelease(w)
        \/ WorkerClaimUnknown(w) \/ ReconcileClaim(w) \/ ReconcileFind(w) \/ ReconcileSend(w) \/ ReconcileAskAgain(w)
        \/ ReconcileRecord(w) \/ ReconcileApply(w) \/ WorkerClaimUnsettled(w)
    \/ \E p \in Procs :
        \/ RenewLast(p) \/ RenewAdvancePaid(p) \/ RenewFresh(p) \/ RenewInsert(p) \/ RenewExisting(p)
        \/ RenewRefunded(p) \/ RenewEndRefunded(p) \/ RenewRecheck(p) \/ RenewAskAgain(p) \/ RenewSend(p) \/ RenewRecord(p) \/ RenewApply(p)
        \/ RefundAlert(p) \/ RefundMark(p)
        \/ Crash(p)

Spec == Init /\ [][Next]_vars

----------------------------------------------------------------------------
(* 성질 *)

TypeOK ==
    /\ now \in 0..MaxTime
    /\ row.prov \in {"toss", "store"} /\ row.key \in Keys
    /\ row.status \in {"active", "canceled", "past_due", "expired"}
    /\ row.end \in Times /\ row.next \in Times
    /\ row.lease \in Workers \cup CardCheckouts \cup {"free", "stale"}
    /\ \A o \in Orders : pay[o].st \in {"absent", "unknown", "done", "failed"}
    /\ \A o \in Orders : pay[o].eff \in {"none", "pending", "served", "refund"}
    /\ \A o \in Orders : toss[o] \in {"none", "charged", "declined", "refunded"} /\ asked[o] \in Keys
    /\ served \subseteq Orders /\ alerted \subseteq Orders

\* 1. 같은 기간을 두 번 결제하지 않는다. (해: 같은 기간 요금이 카드에서 두 번 빠진다.)
NoDoubleCharge ==
    LET charged == {o \in Orders : toss[o] = "charged"} IN
    \A o1, o2 \in charged : o1 # o2 => ~Overlap(o1, o2)

\* 2. 장부(billing_payments)의 done·failed 는 토스의 실제 결과와 같다.
\*    (해: 돈이 나갔는데 장부는 failed 라 아무도 모르고, 운영자가 토스 관리자에서 찾지도 않는다.)
LedgerMatchesToss ==
    \A o \in Orders :
        /\ pay[o].st = "done" => toss[o] \in {"charged", "refunded"}
        /\ pay[o].st = "failed" => toss[o] \in {"none", "declined"}

\* 스케줄러가 지금 스스로 할 일(기간이 끝난 구독 집기, 결과 모르는 결제 다시 묻기, 남은 환불 알림)
WorkToDo ==
    \/ row.exists /\ row.lease \in {"free", "stale"} /\ Due(now) /\ ~\E o \in Orders : pay[o].st = "unknown"
    \/ \E o \in Orders : pay[o].st = "unknown" /\ pay[o].checks < MaxChecks
    \/ \E o \in Orders : pay[o].st = "done" /\ pay[o].eff = "pending"
Settled == Quiescent /\ ~WorkToDo

\* 3. 하던 요청이 모두 끝나고 스케줄러도 할 일이 없을 때, 돈이 나간 결제는 구독 기간이 됐거나 환불 알림이 나갔다.
\*    장부가 아직 unknown 인 결제는 뺀다(스펙 「두 번 결제하지 않는다」, 20번 물어도 모르면 팀에 알리고 하루에 한 번 묻는다).
\*    구독 기간이 된 결제에는 환불 알림이 나가지 않는다.
\*    (해: 돈만 나가고 Pro 가 열리지 않으며 아무도 환불하지 않는다. 또는 이용 중인 결제를 환불한다.)
PaidIsServedOrRefunded ==
    /\ served \cap alerted = {}
    /\ Settled =>
        \A o \in Orders :
            toss[o] = "charged" => (o \in served \/ o \in alerted \/ pay[o].st = "unknown")

\* 4. 돈을 내고 받은 Pro 기간은, 탈퇴하지 않는 한 기간이 끝나기 전에 사라지지 않는다.
\*    past_due 도 재시도 동안 Pro 지만(BillingRules.pro), 결제한 기간 안에서 past_due 가 되면 다음 기간을 미리 걷는 것이라 어김이다.
\*    (해: 결제한 달에 Pro 가 끊기고 다음 달 요금을 미리 걷는다.)
ProNow == row.status = "active" \/ (row.status = "canceled" /\ row.end # NoTime /\ now < row.end)
PaidProKept ==
    \A o \in served : (userActive /\ now < End(o)) => ProNow

\* 5. 결제 기간은 토스에서 실제로 결제된 주문만큼만 늘어난다. (해: 돈을 안 냈는데 Pro 가 열린다.)
PeriodOnlyMovesWhenPaid ==
    [][(row'.end # row.end /\ row'.end # NoTime) =>
         \E o \in Orders : toss'[o] = "charged" /\ pay'[o].start + Period = row'.end]_vars

\* 6. 이용 중인 스토어 구독 줄은 스토어 구독이 끝나거나 탈퇴할 때만 바뀐다. (해: 앱에서 산 Pro 가 웹 결제나 해지 때문에 사라진다.)
StoreKept ==
    [][(row.prov = "store" /\ row.status = "active" /\ ~StoreEnd /\ ~Withdraw) =>
         (row'.prov = "store" /\ row'.status = "active" /\ row'.key = NoKey)]_vars

\* 7. 환불한 결제의 다음 기간을 결제하지 않는다. (해: 환불받고 그만둔 사람의 카드에서 다음 달 요금이 빠진다.)
NoRenewalAfterRefund ==
    [][\A r \in RenewalOrders : (toss[r] # "charged" /\ toss'[r] = "charged") =>
         ~\E o \in served : toss[o] = "refunded" /\ End(o) = pay[r].start]_vars

=============================================================================
