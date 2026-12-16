----------------------------- MODULE WebBilling -----------------------------
(***************************************************************************)
(* 웹 토스 결제·구독(docs/specs/billing/subscription.md)의 동시 실행 모델.   *)
(*                                                                         *)
(* 한 사람의 구독 줄 하나(billing_subscriptions, provider toss)를 두고      *)
(* 카드 등록 창 콜백, 자동결제 스케줄러 서버, 해지 요청, 탈퇴, 서버 멈춤이   *)
(* 서로 끼어드는 모든 순서를 본다.                                         *)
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
    MaxCrashes,         \* 요청 중간에 서버가 멈추는 횟수의 상한
    InitShape,          \* 처음 구독 줄: "none" | "active" | "past_due"
    MaxTime,            \* 시계의 끝(정수 눈금)
    Period,             \* 결제 기간 한 번의 길이(눈금)
    RetryDelay,         \* BillingRules.RETRY_DELAY(눈금)
    MaxRetries,         \* BillingRules.MAX_RETRIES
    MaxChecks           \* BillingRules.MAX_UNKNOWN_CHECKS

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
IsFirst(o) == o[1] = "first"
Attempt(o) == IF IsFirst(o) THEN 1 ELSE o[3]

\* by: 지금 기간(current_period_start·end)을 연 주문. 코드는 이 칸 없이 결제와 줄의 (기간 시작, 끝)을 견준다(아래 SamePeriod).
NoRow == [exists |-> FALSE, status |-> "expired", key |-> FALSE, end |-> NoTime,
          retry |-> 0, next |-> NoTime, lease |-> "free", by |-> NoOrder]
\* ret·ok: 승인된 결제의 효과를 내는 걸음(settle)이 끝나고 돌아갈 곳과, 효과가 났는지
Blank == [t0 |-> 0, snap |-> NoRow, order |-> NoOrder, start |-> NoTime,
          end |-> NoTime, charge |-> "none", result |-> "none", resp |-> "none",
          ret |-> "none", ok |-> FALSE]

VARIABLES
    now,        \* 시계
    userActive, \* users.status 가 active 인가
    row,        \* billing_subscriptions 의 이 사람 줄
    chk,        \* billing_checkouts.status, 창마다
    pay,        \* billing_payments, 주문마다 [st, start, checks, eff(effect: none = NULL | pending | served | refund)]
    toss,       \* 토스 쪽 결제 결과, 주문(멱등 키)마다: none | charged | declined
    served,     \* (기록용) 구독 기간이 된 주문들
    alerted,    \* (기록용) 환불 알림(RefundNotifier)이 나간 주문들
    pc,         \* 프로세스마다 다음 걸음
    loc,        \* 프로세스마다 지역 변수(읽어 둔 줄, 주문, 결과)
    crashes     \* 지금까지 멈춘 횟수

vars == <<now, userActive, row, chk, pay, toss, served, alerted, pc, loc, crashes>>

IdlePcs == {"unopened", "waiting", "gone", "idle"}
Quiescent == \A p \in Procs : pc[p] \in IdlePcs
End(o) == pay[o].start + Period
Overlap(o1, o2) == pay[o1].start < End(o2) /\ pay[o2].start < End(o1)

\* 메모리의 줄(snap)을 읽은 뒤 토스에 묻는 중이거나 막 물은 주문
InFlight(o) == \E p \in Procs :
    loc[p].order = o /\ pc[p] \in {"f_send", "f_record", "r_existing", "r_send", "r_record",
                                   "u_find", "u_send", "u_record"}

\* done 을 보고 그 결제의 효과를 내는 중인 주문(SubscriptionService.settle 과 그 앞 걸음)
Settling(o) == \E p \in Procs :
    loc[p].order = o /\ pc[p] \in {"f_apply", "r_apply", "u_apply",
                                   "s_read", "s_apply", "s_reread", "s_alert", "s_mark"}

----------------------------------------------------------------------------
(* 처음 상태 *)

InitRow ==
    CASE InitShape = "none" -> NoRow
      [] InitShape = "active" ->
            [NoRow EXCEPT !.exists = TRUE, !.status = "active", !.key = TRUE, !.end = 0]
      [] InitShape = "past_due" ->
            [NoRow EXCEPT !.exists = TRUE, !.status = "past_due", !.key = TRUE, !.end = 0,
                          !.retry = 1, !.next = 0]

InitPay ==
    [o \in Orders |->
        IF InitShape = "past_due" /\ o = <<"renewal", 0, 1>>
        THEN [st |-> "failed", start |-> 0, checks |-> 0, eff |-> "none"]
        ELSE [st |-> "absent", start |-> IF IsFirst(o) THEN NoTime ELSE o[2], checks |-> 0, eff |-> "none"]]

Init ==
    /\ now = 0
    /\ userActive = TRUE
    /\ row = InitRow
    /\ chk = [c \in Checkouts |-> "none"]
    /\ pay = InitPay
    /\ toss = [o \in Orders |->
                 IF InitShape = "past_due" /\ o = <<"renewal", 0, 1>> THEN "declined" ELSE "none"]
    /\ served = {}
    /\ alerted = {}
    /\ pc = [p \in Procs |-> IF p \in Checkouts THEN "unopened" ELSE "idle"]
    /\ loc = [p \in Procs |-> Blank]
    /\ crashes = 0

----------------------------------------------------------------------------
(* 저장소 문장. 조건은 SQL 의 WHERE 그대로다(adapter/db/PostgresBillingStatusTransitions). *)

\* PostgresBillingStatusTransitions.advance: status in (active, canceled, past_due) and current_period_end = :start
AdvanceRow(start, end) ==
    IF row.exists /\ row.status \in {"active", "canceled", "past_due"} /\ row.end = start
    THEN [row EXCEPT !.status = IF row.status = "canceled" THEN "canceled" ELSE "active",
                     !.end = end, !.retry = 0, !.next = NoTime]
    ELSE row
Advanced(start) == row.exists /\ row.status \in {"active", "canceled", "past_due"} /\ row.end = start

\* PostgresBillingStatusTransitions.expire: where id = :id (상태 조건 없음)
ExpireRow == IF row.exists THEN [row EXCEPT !.status = "expired", !.key = FALSE, !.next = NoTime] ELSE row

\* PostgresBillingStatusTransitions.markPastDue: status in (active, past_due)
MarkPastDueRow(retry, next) ==
    IF row.exists /\ row.status \in {"active", "past_due"}
    THEN [row EXCEPT !.status = "past_due", !.retry = retry, !.next = next]
    ELSE row

\* BillingSubscriptionJpaRepository.dropUnpaidKey: status = expired and billing_key is not null
DropUnpaidKeyRow == IF row.exists /\ row.status = "expired" THEN [row EXCEPT !.key = FALSE] ELSE row

\* BillingPaymentJpaRepository.finish: status <> 'done'. done 으로 적으면 effect 를 pending 으로 둔다.
Finish(o, st) ==
    IF pay[o].st # "done"
    THEN [pay EXCEPT ![o].st = st, ![o].eff = IF st = "done" THEN "pending" ELSE pay[o].eff]
    ELSE pay

RespToSt(r) == CASE r = "charged" -> "done" [] r = "declined" -> "failed" [] r = "lost" -> "unknown"
RespToCharge(r) == CASE r = "charged" -> "DONE" [] r = "declined" -> "FAILED" [] r = "lost" -> "UNKNOWN"

----------------------------------------------------------------------------
(* 토스 승인 요청(TossBillingGateway.approve, Idempotency-Key = 주문 ID).
   같은 키의 첫 요청에서 토스가 결과를 정하고, 다시 물으면 같은 결과다.
   응답은 오거나(DONE·거절) 사라진다(시간 초과·5xx·IDEMPOTENT_REQUEST_PROCESSING·검증 불일치 = 결과 모름). *)
Approve(p, o, nextPc) ==
    \E outcome \in (IF toss[o] = "none" THEN {"charged", "declined"} ELSE {toss[o]}) :
    \E delivered \in BOOLEAN :
        /\ toss' = [toss EXCEPT ![o] = outcome]
        /\ loc' = [loc EXCEPT ![p].resp = IF delivered THEN outcome ELSE "lost"]
        /\ pc' = [pc EXCEPT ![p] = nextPc]

----------------------------------------------------------------------------
(* 카드 등록 창 열기: SubscriptionService.startCheckout. 앱 게이트가 요청 앞머리에서 계정을 본다. *)

\* repository.find(userId) 와 purpose 검사(409 already_subscribed·no_subscription)
StartCheckoutFind(c) ==
    /\ pc[c] = "unopened" /\ userActive
    /\ LET st == IF row.exists THEN row.status ELSE "expired" IN
       pc' = [pc EXCEPT ![c] =
                IF Purpose(c) = "subscribe" /\ st # "expired" THEN "gone"
                ELSE IF Purpose(c) = "change_card" /\ st = "expired" THEN "gone"
                ELSE IF Purpose(c) = "subscribe" THEN "start_unresolved"
                ELSE "start_open"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, loc, crashes>>

\* repository.hasUnresolvedPayment(userId) — 결과 모르는 결제가 있으면 409 payment_pending
StartCheckoutUnresolved(c) ==
    /\ pc[c] = "start_unresolved"
    /\ pc' = [pc EXCEPT ![c] = IF \E o \in Orders : pay[o].st = "unknown" THEN "gone" ELSE "start_open"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, loc, crashes>>

\* repository.openCheckout — billing_checkouts 에 open 줄을 넣는다
StartCheckoutOpen(c) ==
    /\ pc[c] = "start_open"
    /\ chk' = [chk EXCEPT ![c] = "open"]
    /\ pc' = [pc EXCEPT ![c] = "waiting"]
    /\ UNCHANGED <<now, userActive, row, pay, toss, served, alerted, loc, crashes>>

----------------------------------------------------------------------------
(* 토스 성공 콜백: SubscriptionService.complete → register *)

\* repository.claimCheckout — open 창을 processing 으로 한 번만 집는다. 못 집으면 INVALID.
CallbackClaim(c) ==
    /\ pc[c] = "waiting"
    /\ IF chk[c] = "open"
       THEN /\ chk' = [chk EXCEPT ![c] = "processing"]
            /\ pc' = [pc EXCEPT ![c] = "issuing"]
            /\ loc' = [loc EXCEPT ![c].t0 = now]
       ELSE /\ pc' = [pc EXCEPT ![c] = "gone"]
            /\ UNCHANGED <<chk, loc>>
    /\ UNCHANGED <<now, userActive, row, pay, toss, served, alerted, crashes>>

\* gateway.issue — 빌링키 발급. 실패하면 승인을 시도하지 않는다(Result.FAILED).
CallbackIssue(c) ==
    /\ pc[c] = "issuing"
    /\ \/ /\ pc' = [pc EXCEPT ![c] = "saving"]
          /\ UNCHANGED loc
       \/ /\ pc' = [pc EXCEPT ![c] = "finishing"]
          /\ loc' = [loc EXCEPT ![c].result = "failed"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* repository.saveCard — users 행을 잠그고 활성일 때만 카드를 저장한다(없으면 expired 줄을 만든다)
CallbackSaveCard(c) ==
    /\ pc[c] = "saving"
    /\ IF ~userActive
       THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
            /\ loc' = [loc EXCEPT ![c].result = "failed"]
            /\ UNCHANGED row
       ELSE /\ row' = IF row.exists THEN [row EXCEPT !.key = TRUE]
                      ELSE [NoRow EXCEPT !.exists = TRUE, !.key = TRUE]
            /\ pc' = [pc EXCEPT ![c] = "reading"]
            /\ UNCHANGED loc
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

\* repository.findById — change_card 이면 past_due 일 때만 바로 renew, subscribe 이면 expired 일 때만 첫 결제
CallbackRead(c) ==
    /\ pc[c] = "reading"
    /\ IF Purpose(c) = "change_card"
       THEN IF row.status = "past_due"
            THEN /\ pc' = [pc EXCEPT ![c] = "r_last"]
                 /\ loc' = [loc EXCEPT ![c].snap = row]
            ELSE /\ pc' = [pc EXCEPT ![c] = "finishing"]
                 /\ loc' = [loc EXCEPT ![c].result = "done"]
       ELSE IF row.status # "expired"
            THEN /\ pc' = [pc EXCEPT ![c] = "finishing"]
                 /\ loc' = [loc EXCEPT ![c].result = "done"]
            ELSE /\ pc' = [pc EXCEPT ![c] = "choosing"]
                 /\ UNCHANGED loc
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* repository.choosePlan(상태를 바꾸지 않는다) 뒤 repository.findById — 승인에 쓸 빌링키를 다시 읽는다.
\* 첫 결제의 기간은 콜백이 시작한 시각부터 한 기간이다.
CallbackChoose(c) ==
    /\ pc[c] = "choosing"
    /\ pc' = [pc EXCEPT ![c] = "f_insert"]
    /\ loc' = [loc EXCEPT ![c].snap = row, ![c].order = <<"first", c>>,
                          ![c].start = loc[c].t0, ![c].end = loc[c].t0 + Period]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* charge → repository.insertPayment — 주문을 결과 모름(unknown)으로 먼저 넣는다
FirstInsert(c) ==
    /\ pc[c] = "f_insert"
    /\ LET o == loc[c].order IN
       /\ pay[o].st = "absent"
       /\ pay' = [pay EXCEPT ![o] = [st |-> "unknown", start |-> loc[c].start, checks |-> 0, eff |-> "none"]]
    /\ pc' = [pc EXCEPT ![c] = "f_send"]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, loc, crashes>>

\* ask — 읽어 둔 줄에 빌링키가 없으면 토스에 묻지 않고 failed 로 적는다. 있으면 승인을 요청한다.
FirstSend(c) ==
    /\ pc[c] = "f_send"
    /\ LET o == loc[c].order IN
       IF ~loc[c].snap.key
       THEN /\ pay' = Finish(o, "failed")
            /\ loc' = [loc EXCEPT ![c].charge = "FAILED"]
            /\ pc' = [pc EXCEPT ![c] = "f_apply"]
            /\ UNCHANGED toss
       ELSE /\ Approve(c, o, "f_record")
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, served, alerted, crashes>>

\* ask → repository.finishPayment
FirstRecord(c) ==
    /\ pc[c] = "f_record"
    /\ pay' = Finish(loc[c].order, RespToSt(loc[c].resp))
    /\ loc' = [loc EXCEPT ![c].charge = RespToCharge(loc[c].resp)]
    /\ pc' = [pc EXCEPT ![c] = "f_apply"]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, crashes>>

\* 승인된 결제의 효과를 내러 간다(settle). ret 은 끝난 뒤 돌아갈 곳이다.
StartSettle(p, ret) ==
    /\ pc' = [pc EXCEPT ![p] = "s_read"]
    /\ loc' = [loc EXCEPT ![p].ret = ret, ![p].ok = FALSE]

\* register 의 switch(charge):
\*   DONE → settle(효과를 내거나 환불 알림, 결과가 콜백의 done·failed)
\*   FAILED → repository.dropUnpaidKey,  UNKNOWN → 그대로
FirstApply(c) ==
    /\ pc[c] = "f_apply"
    /\ CASE loc[c].charge = "DONE" ->
              /\ StartSettle(c, "first")
              /\ UNCHANGED row
         [] loc[c].charge = "FAILED" ->
              /\ row' = DropUnpaidKeyRow
              /\ loc' = [loc EXCEPT ![c].result = "failed"]
              /\ pc' = [pc EXCEPT ![c] = "finishing"]
         [] loc[c].charge = "UNKNOWN" ->
              /\ loc' = [loc EXCEPT ![c].result = "unknown"]
              /\ pc' = [pc EXCEPT ![c] = "finishing"]
              /\ UNCHANGED row
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

\* repository.finishCheckout
CallbackFinish(c) ==
    /\ pc[c] = "finishing"
    /\ chk' = [chk EXCEPT ![c] = loc[c].result]
    /\ pc' = [pc EXCEPT ![c] = "gone"]
    /\ loc' = [loc EXCEPT ![c] = Blank]
    /\ UNCHANGED <<now, userActive, row, pay, toss, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 다음 기간 결제: SubscriptionService.renew → charge → ask → applyRenewal.
   RenewalWorker.process 와 change_card 콜백이 함께 쓴다. loc[p].snap 은 부른 쪽이 읽어 둔 줄이다. *)

\* 결제가 끝나면 부른 쪽으로 돌아간다
Return(p, charge) ==
    IF p \in Workers
    THEN /\ pc' = [pc EXCEPT ![p] = "w_release"]
         /\ loc' = [loc EXCEPT ![p].charge = charge]
    ELSE /\ pc' = [pc EXCEPT ![p] = "finishing"]
         /\ loc' = [loc EXCEPT ![p].charge = charge,
                               ![p].result = IF charge = "DONE" THEN "done" ELSE "failed"]

\* repository.lastPayment(sub, start) — 이 기간 시작의 가장 큰 시도 번호 결제(종류는 가리지 않는다).
\* done 이면 새로 결제하지 않고 그 결제의 효과를 낸다(settle). 새로 결제할 차례면 먼저 지금 줄을 다시 읽는다.
RenewLast(p) ==
    /\ pc[p] = "r_last"
    /\ LET start == loc[p].snap.end
           seen == {o \in Orders : pay[o].st # "absent" /\ pay[o].start = start}
           top == {o \in seen : \A o2 \in seen : Attempt(o2) <= Attempt(o)}
       IN
       IF start = NoTime
       THEN Return(p, "FAILED")
       ELSE IF seen = {}
       THEN /\ pc' = [pc EXCEPT ![p] = "r_fresh"]
            /\ loc' = [loc EXCEPT ![p].order = <<"renewal", start, 1>>,
                                  ![p].start = start, ![p].end = start + Period]
       ELSE \E last \in top :
            CASE pay[last].st = "done" ->
                   /\ pc' = [pc EXCEPT ![p] = "s_read"]
                   /\ loc' = [loc EXCEPT ![p].order = last, ![p].start = start, ![p].end = start + Period,
                                         ![p].ret = "renew", ![p].ok = FALSE]
              [] pay[last].st = "unknown" -> Return(p, "UNKNOWN")
              [] pay[last].st = "failed" ->
                   /\ pc' = [pc EXCEPT ![p] = "r_fresh"]
                   /\ loc' = [loc EXCEPT ![p].order = <<"renewal", start, Attempt(last) + 1>>,
                                         ![p].start = start, ![p].end = start + Period]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* renew → repository.findById — 새로 결제하기 직전에 지금 줄을 다시 읽는다(SOMA-1284). 빌링키가 있고 active·past_due 이며
\* 기간 끝과 재시도 횟수가 읽어 둔 줄과 같을 때만 그 줄(지금 키)로 이어 간다(요금제는 모델 밖). 아니면(탈퇴·해지·만료·이미 넘긴
\* 기간) 승인을 요청하지 않고 FAILED 로 돌아간다 — 결제 기록도 구독도 바꾸지 않는다.
RenewFresh(p) ==
    /\ pc[p] = "r_fresh"
    /\ IF row.exists /\ row.key /\ row.status \in {"active", "past_due"}
          /\ row.end = loc[p].snap.end /\ row.retry = loc[p].snap.retry
       THEN /\ pc' = [pc EXCEPT ![p] = "r_insert"]
            /\ loc' = [loc EXCEPT ![p].snap = row]
       ELSE Return(p, "FAILED")
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* charge → repository.insertPayment(on conflict do nothing)
RenewInsert(p) ==
    /\ pc[p] = "r_insert"
    /\ LET o == loc[p].order IN
       IF pay[o].st = "absent"
       THEN /\ pay' = [pay EXCEPT ![o].st = "unknown", ![o].checks = 0]
            /\ pc' = [pc EXCEPT ![p] = "r_send"]
       ELSE /\ pc' = [pc EXCEPT ![p] = "r_existing"]
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, loc, crashes>>

\* 이미 있는 주문이면 repository.findPayment — done·failed 는 그 결과, unknown 은 같은 키로 다시 묻는다
RenewExisting(p) ==
    /\ pc[p] = "r_existing"
    /\ LET st == pay[loc[p].order].st IN
       IF st = "unknown"
       THEN /\ pc' = [pc EXCEPT ![p] = "r_send"]
            /\ UNCHANGED loc
       ELSE /\ pc' = [pc EXCEPT ![p] = "r_apply"]
            /\ loc' = [loc EXCEPT ![p].charge = IF st = "done" THEN "DONE" ELSE "FAILED"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* ask
RenewSend(p) ==
    /\ pc[p] = "r_send"
    /\ LET o == loc[p].order IN
       IF ~loc[p].snap.key
       THEN /\ pay' = Finish(o, "failed")
            /\ loc' = [loc EXCEPT ![p].charge = "FAILED"]
            /\ pc' = [pc EXCEPT ![p] = "r_apply"]
            /\ UNCHANGED toss
       ELSE /\ Approve(p, o, "r_record")
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, served, alerted, crashes>>

\* ask → repository.finishPayment
RenewRecord(p) ==
    /\ pc[p] = "r_record"
    /\ pay' = Finish(loc[p].order, RespToSt(loc[p].resp))
    /\ loc' = [loc EXCEPT ![p].charge = RespToCharge(loc[p].resp)]
    /\ pc' = [pc EXCEPT ![p] = "r_apply"]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, crashes>>

\* applyRenewal(읽어 둔 줄, charge)의 DONE 아닌 갈래: FAILED → 재시도 횟수를 넘으면 expire 아니면 markPastDue, UNKNOWN → 그대로.
\* DONE 은 settle 이다(아래 RenewApply·ReconcileApply).
ApplyRenewal(p, charge) ==
    LET snap == loc[p].snap IN
    CASE charge = "FAILED" ->
           row' = IF snap.retry + 1 > MaxRetries THEN ExpireRow
                  ELSE MarkPastDueRow(snap.retry + 1, loc[p].t0 + RetryDelay)
      [] charge = "UNKNOWN" -> UNCHANGED row

RenewApply(p) ==
    /\ pc[p] = "r_apply"
    /\ IF loc[p].charge = "DONE"
       THEN /\ StartSettle(p, "renew")
            /\ UNCHANGED row
       ELSE /\ ApplyRenewal(p, loc[p].charge)
            /\ Return(p, loc[p].charge)
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 승인된 결제의 효과: SubscriptionService.settle(SOMA-1284). 첫 결제 콜백·자동결제·결과 모름 재확인·스케줄러의 다시 집기가
   함께 쓴다. 효과를 내거나(served) 환불 대상으로 알리고(alerted), 그 결과를 결제 기록(effect)에 적는다. *)

\* repository.findPayment, repository.findById — 결제의 종류·기간(바뀌지 않는다)과 지금 구독 줄을 읽는다
SettleRead(p) ==
    /\ pc[p] = "s_read"
    /\ pc' = [pc EXCEPT ![p] = "s_apply"]
    /\ loc' = [loc EXCEPT ![p].snap = row]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* SubscriptionService.samePeriod — 줄의 지금 기간이 이 결제의 기간이다(상태는 보지 않는다). 코드는 (기간 시작, 끝)을 견준다. 첫 결제의
\* 기간 시작은 콜백 시각이라 결제마다 다르고, 자동결제는 한 기간 시작에 돈이 나간 결제가 하나뿐이라(NoDoubleCharge) 기간이 같으면 같은
\* 주문이다. 모델의 시계는 하루 단위라 같은 눈금의 두 첫 결제를 가르지 못하므로 줄에 기간을 연 주문(by)을 적어 견준다.
SamePeriod(r, o) == r.by = o

\* 첫 결제: 읽은 줄이 이미 이 결제의 기간이면 효과가 난 것이다(그 뒤 탈퇴했어도 다시 열지 않는다). 아니고 읽은 줄이 expired 면
\* repository.activate(users 행을 잠그고 활성일 때만, 상태 조건 없음). 그 밖은 환불 대상이다(다른 결제가 먼저 열었거나 탈퇴).
\* 자동결제: repository.advance(SQL 조건 그대로). 0행이면 다시 읽는다.
SettleApply(p) ==
    /\ pc[p] = "s_apply"
    /\ LET o == loc[p].order
           snap == loc[p].snap
       IN
       IF IsFirst(o)
       THEN IF SamePeriod(snap, o)
            THEN /\ pc' = [pc EXCEPT ![p] = "s_mark"]
                 /\ loc' = [loc EXCEPT ![p].ok = TRUE]
                 /\ UNCHANGED <<row, served>>
            ELSE IF snap.status = "expired" /\ userActive
            THEN /\ row' = [row EXCEPT !.status = "active", !.end = End(o), !.retry = 0, !.next = NoTime,
                                       !.by = o]
                 /\ served' = served \cup {o}
                 /\ pc' = [pc EXCEPT ![p] = "s_mark"]
                 /\ loc' = [loc EXCEPT ![p].ok = TRUE]
            ELSE /\ pc' = [pc EXCEPT ![p] = "s_alert"]
                 /\ UNCHANGED <<row, served, loc>>
       ELSE IF Advanced(pay[o].start)
            THEN /\ row' = [AdvanceRow(pay[o].start, End(o)) EXCEPT !.by = o]
                 /\ served' = served \cup {o}
                 /\ pc' = [pc EXCEPT ![p] = "s_mark"]
                 /\ loc' = [loc EXCEPT ![p].ok = TRUE]
            ELSE /\ pc' = [pc EXCEPT ![p] = "s_reread"]
                 /\ UNCHANGED <<row, served, loc>>
    /\ UNCHANGED <<now, userActive, chk, pay, toss, alerted, crashes>>

\* advance 가 0행이면 repository.findById 로 다시 읽어 이미 이 결제의 기간인지 본다
SettleReread(p) ==
    /\ pc[p] = "s_reread"
    /\ pc' = [pc EXCEPT ![p] = IF SamePeriod(row, loc[p].order) THEN "s_mark" ELSE "s_alert"]
    /\ loc' = [loc EXCEPT ![p].ok = SamePeriod(row, loc[p].order)]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* refunds.refundNeeded — 환불 대상 알림(Slack). 효과를 적기 전에 알린다(그 사이 멈추면 다시 집혀 한 번 더 알린다).
SettleAlert(p) ==
    /\ pc[p] = "s_alert"
    /\ alerted' = alerted \cup {loc[p].order}
    /\ pc' = [pc EXCEPT ![p] = "s_mark"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, loc, crashes>>

\* repository.settlePayment — pending 인 done 결제에만 served·refund 를 적고, 부른 쪽으로 돌아간다:
\* 첫 결제 콜백은 효과가 났으면 done 아니면 failed, renew 는 DONE, 재확인·다시 집기는 일을 끝낸다.
SettleMark(p) ==
    /\ pc[p] = "s_mark"
    /\ LET o == loc[p].order IN
       pay' = IF pay[o].st = "done" /\ pay[o].eff = "pending"
              THEN [pay EXCEPT ![o].eff = IF loc[p].ok THEN "served" ELSE "refund"]
              ELSE pay
    /\ CASE loc[p].ret = "first" ->
              /\ pc' = [pc EXCEPT ![p] = "finishing"]
              /\ loc' = [loc EXCEPT ![p].result = IF loc[p].ok THEN "done" ELSE "failed"]
         [] loc[p].ret = "renew" -> Return(p, "DONE")
         [] loc[p].ret = "idle" ->
              /\ pc' = [pc EXCEPT ![p] = "idle"]
              /\ loc' = [loc EXCEPT ![p] = Blank]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 자동결제 스케줄러: RenewalWorker.runOnce *)

Due(t) ==
    \/ row.status \in {"active", "canceled"} /\ row.end # NoTime /\ row.end <= t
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
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

\* repository.findById → process 의 switch(status)
WorkerFind(w) ==
    /\ pc[w] = "w_find"
    /\ LET t == loc[w].t0 IN
       /\ pc' = [pc EXCEPT ![w] =
            CASE row.status = "canceled" -> IF row.end = NoTime \/ row.end <= t THEN "w_expire" ELSE "w_release"
              [] row.status = "active" -> IF row.end # NoTime /\ row.end <= t THEN "r_last" ELSE "w_release"
              [] row.status = "past_due" -> IF row.next = NoTime \/ row.next <= t THEN "r_last" ELSE "w_release"
              [] row.status = "expired" -> "w_release"]
       /\ loc' = [loc EXCEPT ![w].snap = row]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* 해지해 둔 구독의 기간이 끝났다 — repository.expire
WorkerExpireCanceled(w) ==
    /\ pc[w] = "w_expire"
    /\ row' = ExpireRow
    /\ pc' = [pc EXCEPT ![w] = "w_release"]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, loc, crashes>>

\* finally → repository.release(점유를 비운다)
WorkerRelease(w) ==
    /\ pc[w] = "w_release"
    /\ row' = IF row.exists THEN [row EXCEPT !.lease = "free"] ELSE row
    /\ pc' = [pc EXCEPT ![w] = "idle"]
    /\ loc' = [loc EXCEPT ![w] = Blank]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

\* repository.claimUnknownPayment — 10분 넘게 조용한 unknown 결제 하나(check_count < MAX_UNKNOWN_CHECKS).
\* 가정: 살아 있는 서버의 승인 호출은 10분 안에 끝난다. 그래서 다른 프로세스가 묻는 중인 주문은 집지 않는다.
WorkerClaimUnknown(w) ==
    /\ pc[w] = "idle"
    /\ \E o \in Orders :
        /\ pay[o].st = "unknown" /\ pay[o].checks < MaxChecks /\ ~InFlight(o)
        /\ pay' = [pay EXCEPT ![o].checks = pay[o].checks + 1]
        /\ pc' = [pc EXCEPT ![w] = "u_find"]
        /\ loc' = [loc EXCEPT ![w].order = o, ![w].t0 = now,
                              ![w].start = pay[o].start, ![w].end = pay[o].start + Period]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, crashes>>

\* reconcile → repository.findById
ReconcileFind(w) ==
    /\ pc[w] = "u_find"
    /\ loc' = [loc EXCEPT ![w].snap = row]
    /\ pc' = [pc EXCEPT ![w] = "u_send"]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* reconcile → service.ask(읽어 둔 줄, 같은 주문 ID)
ReconcileSend(w) ==
    /\ pc[w] = "u_send"
    /\ LET o == loc[w].order IN
       IF ~loc[w].snap.key
       THEN /\ pay' = Finish(o, "failed")
            /\ loc' = [loc EXCEPT ![w].charge = "FAILED"]
            /\ pc' = [pc EXCEPT ![w] = "u_apply"]
            /\ UNCHANGED toss
       ELSE /\ Approve(w, o, "u_record")
            /\ UNCHANGED pay
    /\ UNCHANGED <<now, userActive, row, chk, served, alerted, crashes>>

ReconcileRecord(w) ==
    /\ pc[w] = "u_record"
    /\ pay' = Finish(loc[w].order, RespToSt(loc[w].resp))
    /\ loc' = [loc EXCEPT ![w].charge = RespToCharge(loc[w].resp)]
    /\ pc' = [pc EXCEPT ![w] = "u_apply"]
    /\ UNCHANGED <<now, userActive, row, chk, toss, served, alerted, crashes>>

\* reconcile 의 효과: DONE 이면 첫 결제·자동결제 모두 settle. 그 밖에 첫 결제면 (FAILED 이고 읽어 둔 줄이 expired) dropUnpaidKey,
\* 자동결제면 그 결제가 읽어 둔 기간의 다음 기간 것일 때만 applyRenewal.
ReconcileApply(w) ==
    /\ pc[w] = "u_apply"
    /\ LET o == loc[w].order
           snap == loc[w].snap
           charge == loc[w].charge
       IN
       IF charge = "DONE"
       THEN /\ StartSettle(w, "idle")
            /\ UNCHANGED row
       ELSE /\ IF IsFirst(o)
               THEN row' = IF charge = "FAILED" /\ snap.status = "expired" THEN DropUnpaidKeyRow ELSE row
               ELSE IF pay[o].start = snap.end
                    THEN ApplyRenewal(w, charge)
                    ELSE UNCHANGED row
            /\ pc' = [pc EXCEPT ![w] = "idle"]
            /\ loc' = [loc EXCEPT ![w] = Blank]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

\* repository.claimUnsettledPayment — 10분 넘게 조용한 done·pending 결제 하나(SOMA-1284) → service.settle.
\* 가정은 결과 모름 재확인과 같다: 살아 있는 서버는 done 을 적은 뒤 10분 안에 효과를 적으므로, 다른 프로세스가 효과를 내는 중인 주문은
\* 집지 않는다. 이 일에는 횟수 한도가 없다.
WorkerClaimUnsettled(w) ==
    /\ pc[w] = "idle"
    /\ \E o \in Orders :
        /\ pay[o].st = "done" /\ pay[o].eff = "pending" /\ ~Settling(o)
        /\ pc' = [pc EXCEPT ![w] = "s_read"]
        /\ loc' = [loc EXCEPT ![w].order = o, ![w].t0 = now, ![w].ret = "idle", ![w].ok = FALSE]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 해지: SubscriptionService.cancel — find 로 읽고, 읽은 상태에 따라 쓴다 *)

CancelFind ==
    /\ CanCancel /\ pc[User] = "idle" /\ userActive
    /\ row.exists /\ row.status \in {"active", "past_due"}
    /\ pc' = [pc EXCEPT ![User] = "c_write"]
    /\ loc' = [loc EXCEPT ![User].snap = row]
    /\ UNCHANGED <<now, userActive, row, chk, pay, toss, served, alerted, crashes>>

\* ACTIVE → repository.cancel(status = active 일 때만), PAST_DUE → repository.expire(조건 없음)
CancelWrite ==
    /\ pc[User] = "c_write"
    /\ row' = IF loc[User].snap.status = "active"
              THEN IF row.status = "active" THEN [row EXCEPT !.status = "canceled"] ELSE row
              ELSE ExpireRow
    /\ pc' = [pc EXCEPT ![User] = "idle"]
    /\ loc' = [loc EXCEPT ![User] = Blank]
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted, crashes>>

----------------------------------------------------------------------------
(* 탈퇴: 계정을 닫는 트랜잭션 하나(ProfileService.withdraw, 결제 단계는 PostgresBillingAccountErasure.erase BILLING) —
   users 를 비활성으로, expireForWithdrawal 로 구독을 expired 로(빌링키 삭제), closeOpenCheckoutsForWithdrawal 로 열린 창을 닫는다 *)
Withdraw ==
    /\ CanWithdraw /\ userActive
    /\ userActive' = FALSE
    /\ row' = ExpireRow
    /\ chk' = [c \in Checkouts |-> IF chk[c] = "open" THEN "failed" ELSE chk[c]]
    /\ UNCHANGED <<now, pay, toss, served, alerted, pc, loc, crashes>>

(* 서버가 요청 중간에 멈춘다. 지역 변수를 잃고, 쥐고 있던 점유는 5분 뒤 지난다(stale). *)
Crash(p) ==
    /\ crashes < MaxCrashes
    /\ pc[p] \notin IdlePcs \cup {"unopened"}
    /\ pc' = [pc EXCEPT ![p] = IF p \in Checkouts THEN "gone" ELSE "idle"]
    /\ loc' = [loc EXCEPT ![p] = Blank]
    /\ row' = IF row.exists /\ row.lease = p THEN [row EXCEPT !.lease = "stale"] ELSE row
    /\ crashes' = crashes + 1
    /\ UNCHANGED <<now, userActive, chk, pay, toss, served, alerted>>

(* 시계 한 눈금은 재시도 간격(하루) 단위다. 가정: 요청 하나와 스케줄러의 일 하나는 한 눈금 안에 끝난다
   (TossBillingGateway.APPROVE_TIMEOUT 65초). 그래서 하던 일이 있는 동안에는 시계가 가지 않는다. 열린 채 기다리던 카드 등록
   창은 30분(BillingRules.CHECKOUT_TTL) 뒤 집을 수 없게 되므로 눈금이 넘어가면 버려진다. *)
Tick ==
    /\ now < MaxTime
    /\ \A p \in Procs : pc[p] \in IdlePcs
    /\ now' = now + 1
    /\ pc' = [p \in Procs |-> IF pc[p] = "waiting" THEN "gone" ELSE pc[p]]
    /\ UNCHANGED <<userActive, row, chk, pay, toss, served, alerted, loc, crashes>>

----------------------------------------------------------------------------

Next ==
    \/ Tick
    \/ Withdraw
    \/ CancelFind \/ CancelWrite
    \/ \E c \in Checkouts :
        \/ StartCheckoutFind(c) \/ StartCheckoutUnresolved(c) \/ StartCheckoutOpen(c)
        \/ CallbackClaim(c) \/ CallbackIssue(c) \/ CallbackSaveCard(c) \/ CallbackRead(c)
        \/ CallbackChoose(c) \/ FirstInsert(c) \/ FirstSend(c) \/ FirstRecord(c)
        \/ FirstApply(c) \/ CallbackFinish(c)
    \/ \E w \in Workers :
        \/ WorkerClaimDue(w) \/ WorkerFind(w) \/ WorkerExpireCanceled(w) \/ WorkerRelease(w)
        \/ WorkerClaimUnknown(w) \/ ReconcileFind(w) \/ ReconcileSend(w)
        \/ ReconcileRecord(w) \/ ReconcileApply(w)
        \/ WorkerClaimUnsettled(w)
    \/ \E p \in Procs :
        \/ RenewLast(p) \/ RenewFresh(p) \/ RenewInsert(p) \/ RenewExisting(p)
        \/ RenewSend(p) \/ RenewRecord(p) \/ RenewApply(p)
        \/ SettleRead(p) \/ SettleApply(p) \/ SettleReread(p) \/ SettleAlert(p) \/ SettleMark(p)
        \/ Crash(p)

Spec == Init /\ [][Next]_vars

----------------------------------------------------------------------------
(* 성질 *)

TypeOK ==
    /\ now \in 0..MaxTime
    /\ row.status \in {"active", "canceled", "past_due", "expired"}
    /\ row.end \in Times /\ row.next \in Times
    /\ row.lease \in Workers \cup {"free", "stale"}
    /\ row.by \in Orders \cup {NoOrder}
    /\ \A o \in Orders : pay[o].st \in {"absent", "unknown", "done", "failed"}
    /\ \A o \in Orders : pay[o].eff \in {"none", "pending", "served", "refund"}
    /\ \A o \in Orders : toss[o] \in {"none", "charged", "declined"}
    /\ served \subseteq Orders /\ alerted \subseteq Orders

\* 1. 같은 기간을 두 번 결제하지 않는다. (해: 같은 기간 요금이 카드에서 두 번 빠진다.)
NoDoubleCharge ==
    \A o1, o2 \in Orders :
        (o1 # o2 /\ toss[o1] = "charged" /\ toss[o2] = "charged") => ~Overlap(o1, o2)

\* 2. 장부(billing_payments)의 done·failed 는 토스의 실제 결과와 같다.
\*    (해: 돈이 나갔는데 장부는 failed 라 아무도 모르고, 운영자가 토스 관리자에서 찾지도 않는다.)
LedgerMatchesToss ==
    \A o \in Orders :
        /\ pay[o].st = "done" => toss[o] = "charged"
        /\ pay[o].st = "failed" => toss[o] # "charged"

\* 스케줄러가 지금 스스로 할 일(기간이 끝난 구독 집기, 결과 모르는 결제 다시 묻기, 효과를 적지 않은 done 결제 다시 집기)
WorkToDo ==
    \/ row.exists /\ row.lease \in {"free", "stale"} /\ Due(now) /\ ~\E o \in Orders : pay[o].st = "unknown"
    \/ \E o \in Orders : pay[o].st = "unknown" /\ pay[o].checks < MaxChecks
    \/ \E o \in Orders : pay[o].st = "done" /\ pay[o].eff = "pending"
Settled == Quiescent /\ ~WorkToDo

\* 3. 하던 요청이 모두 끝나고 스케줄러도 할 일이 없을 때, 돈이 나간 결제는 구독 기간이 됐거나 환불 알림이 나갔다.
\*    장부가 아직 unknown 인 결제는 운영자 몫이라(스펙 「두 번 결제하지 않는다」, 20번 물어도 모르면 멈춘다) 뺀다.
\*    (해: 돈만 나가고 Pro 가 열리지 않으며 아무도 환불하지 않는다.)
\*    자동결제가 done 으로 적혔는데 기간을 못 넘긴 채 서버가 멈췄으면, 다음 renew 가 lastPayment 의 done 을 보고 settle(advance) 한다.
\*    구독이 active·past_due 이고 그 결제가 지금 기간의 다음 기간 것이면 이 길이 남아 있으므로 위반으로 보지 않는다.
Recoverable(o) ==
    ~IsFirst(o) /\ pay[o].st = "done" /\ pay[o].start = row.end /\ row.status \in {"active", "past_due"}
PaidIsServedOrRefunded ==
    Settled =>
        \A o \in Orders :
            toss[o] = "charged" =>
                (o \in served \/ o \in alerted \/ pay[o].st = "unknown" \/ Recoverable(o))

\* 4. 돈을 내고 받은 Pro 기간은, 탈퇴하지 않는 한 기간이 끝나기 전에 사라지지 않는다.
\*    (해: 결제한 달에 Pro 가 끊기고 다음 달 요금을 미리 걷는다.)
ProNow == row.status = "active" \/ (row.status = "canceled" /\ row.end # NoTime /\ now < row.end)
PaidProKept ==
    \A o \in served : (userActive /\ now < End(o)) => ProNow

\* 5. 결제 기간은 토스에서 실제로 결제된 주문만큼만 늘어난다. (해: 돈을 안 냈는데 Pro 가 열린다.)
PeriodOnlyMovesWhenPaid ==
    [][(row'.end # row.end /\ row'.end # NoTime) =>
         \E o \in Orders : toss'[o] = "charged" /\ pay'[o].start + Period = row'.end]_vars

=============================================================================
