---
name: billing-model-check
description: 웹 토스 결제·구독 코드(apps/api billing 모듈의 CheckoutService·SubscriptionService·RenewalWorker·구독 상태 전이 SQL·토스 게이트웨이)나 docs/specs/billing/subscription.md 를 바꾸거나 리뷰할 때 쓴다. 겹친 요청·서버 멈춤에서 두 번 결제, 장부와 토스의 불일치, 결제된 기간의 손실이 생기는지 TLA+ 모델로 모든 순서를 검사한다.
---

# 웹 결제 형식 검증

`WebBilling.tla` 는 한 사람의 웹 토스 구독을 두고 카드 등록 창 콜백, 자동결제 스케줄러 서버, 해지, 탈퇴, 스토어 구독,
사람이 토스 관리자에서 한 환불, 서버 멈춤이 끼어드는 모든 순서를 그린 TLA+ 모델이다. TLC 모델 검사기가 시나리오의 범위 안에서 모든 순서를 걷는다. 모델의 한 걸음은 코드의
저장소 메서드 하나(트랜잭션 하나) 또는 토스 호출 하나이고, 걸음 위 주석이 그 코드 자리다. 순서의 문제라 코드에 붙는 검증기가
아니라 모델 검사기를 골랐다.

## 성질

| 성질 | 뜻 | 깨지면 |
|---|---|---|
| NoDoubleCharge | 같은 기간을 토스에서 두 번 결제하지 않는다 | 한 기간 요금이 카드에서 두 번 빠진다 |
| LedgerMatchesToss | 장부(`billing_payments`)의 done·failed 가 토스의 실제 결과와 같다 | 돈이 나갔는데 장부는 failed 라 아무도 모른다 |
| PaidIsServedOrRefunded | 하던 요청이 다 끝나고 스케줄러도 할 일이 없으면, 돈이 나간 결제는 구독 기간이 됐거나 환불 알림이 나갔다. 둘 다인 결제는 언제도 없다. 장부가 unknown 인 결제는 운영자 몫이라 뺀다 | 돈만 나가고 Pro 도 환불도 없거나, 이용 중인 결제를 환불한다 |
| PaidProKept | 결제로 열린 Pro 기간은 탈퇴하지 않는 한 끝나기 전에 사라지지 않는다 | 결제한 달에 Pro 가 끊기고 다음 기간 요금을 미리 걷는다 |
| PeriodOnlyMovesWhenPaid | 구독 기간은 토스에서 실제로 결제된 주문만큼만 늘어난다 | 돈을 안 냈는데 Pro 가 열린다 |
| StoreKept | 이용 중인 스토어 구독 줄은 스토어 구독이 끝나거나 탈퇴할 때만 바뀐다(스토어 구독이 나오는 시나리오에서만 본다) | 앱에서 산 Pro 가 웹 결제나 해지 때문에 사라진다 |
| NoRenewalAfterRefund | 토스에서 환불한 결제의 다음 기간을 결제하지 않는다(환불이 나오는 시나리오에서만 본다) | 환불받고 그만둔 사람의 카드에서 다음 기간 요금이 빠진다 |

## 돌리기

아래 「덮는 코드」를 바꾸는 변경이면 커밋 전에 돌린다.

```bash
.claude/skills/billing-model-check/run.sh                  # 모든 시나리오. 시나리오 넷씩 나란히(JOBS·THREADS 로 바꾼다)
.claude/skills/billing-model-check/run.sh renewal_cancel   # 고른 시나리오만
```

Java 11 이상이 있어야 한다. 처음 돌 때 tla2tools 1.7.4 를 `~/.cache/tla/` 에 받고 SHA-256 을 맞춘다(`TLA2TOOLS_JAR` 로
다른 자리를 줄 수 있다). 시나리오마다 TLC 한 번으로 모든 성질을 보고 결과를 `expected.tsv`(기록)와 견준다. 어긋난
시나리오는 성질마다 따로 다시 돌려 어느 성질인지 가른다. 끝 코드 0 은 기록과 같음,
1 은 다름, 2 는 모델 오류다. TLC 출력은 `OUT`(기본은 새 임시 폴더)의 `<시나리오>.out`, 위반 경로는 `<시나리오>-<성질>.out` 에
남는다. 시나리오가 무엇을
겹치는지는 `scenarios/<시나리오>.cfg` 첫 줄에 있다.

run.sh 는 먼저 덮는 코드의 내용이 모델을 확인한 때와 다른지 알린다. 알림이 뜨면 「코드가 바뀌었을 때」부터 한다. 알림 없이 끝
코드 0 이면, 변경이 시나리오의 범위 안에서 성질을 새로 깨지 않았다.

## 결과 읽기

모든 결과는 pstack `/statechart` 스킬로 읽는다. 그 결과를 낸 TLC 입력, 곧 `OUT` 의 `WebBilling.tla` 와
`<시나리오>.cfg`(위반이면 `<시나리오>-<성질>.cfg`)를 건넨다. 위반은 최단 경로를, holds 는 상태가 움직이는 그림을 내준다. 경로의 걸음 이름이
`WebBilling.tla` 의 동작 이름이고, 그 동작 위 주석이 코드 자리다.

- holds 가 violated 로 바뀌었다: 새 위반이다. 「진짜 결함인지 가리기」로 간다.
- violated 가 holds 로 바뀌었다: 결함이 고쳐졌거나 모델이 코드보다 약해졌다. 고친 PR 이면 기록을 고치고 그 Jira 이슈의 완료
  조건을 채운다. 아니면 코드와 달라진 걸음을 찾는다.
- 모델 오류: TypeOK 위반이거나 "not in the domain"(모델의 수 범위 `MaxStart`·`Attempts` 초과)이다. 결과가 아니다. 범위나
  시나리오 상수를 고쳐 다시 돌린다.

### 진짜 결함인지 가리기

위반 경로는 실제 코드에서 다시 걸어야 결함이다.

1. `replay/WebBillingReplayIT.java` 를 `apps/api/src/test/java/com/acttub/actingapi/billing/billing/` 에 복사하고 경로대로
   테스트를 하나 더한다. 바탕은 테스트 폴더의 `WebBillingInterleaving` 이다. 겹침은 스레드 없이, 한 요청이 저장소 메서드에 들어가기 직전(`before.put("<메서드>", ...)`)이나 토스
   승인 중(`toss.during`)에 다른 요청을 끝까지 돌려 만든다.
2. Docker 를 띄우고 `cd apps/api && ./gradlew test --tests 'com.acttub.actingapi.billing.billing.WebBillingReplayIT'` 로 돌린다.
3. 실제 코드가 경로를 못 걸으면 모델이 틀렸다. 그 걸음을 코드에 맞게 고치고 run.sh 를 다시 돌린다.
4. 걸으면 결함이다. 제품 코드는 그대로 두고 경로와 재현 테스트를 붙여 Jira 이슈로 낸다. 같은 성질의 열린 이슈가 있으면 그
   이슈에 붙인다. 새 재현 테스트는 `replay/` 의 파일에 더한다.
5. 복사한 테스트 파일을 테스트 폴더에서 지운다.

## 코드가 바뀌었을 때

1. run.sh 가 알린 커밋과 작업 중 파일의 diff 를 읽고, 바뀐 메서드를 그리는 걸음을 찾는다. 걸음 주석의 메서드 이름으로
   `WebBilling.tla` 를 검색한다.
2. 걸음을 새 코드와 같게 고친다. 트랜잭션 하나가 걸음 하나다. SQL 의 WHERE 조건은 그대로 옮기고, 앞서 읽어 둔 값(`loc[p].snap`)
   으로 결정하는 코드는 모델도 읽어 둔 값으로 결정한다. 새 저장소 호출과 새 토스 호출은 새 걸음이다.
3. 돌리고, 달라진 결과를 「결과 읽기」대로 가른다. 기록은 가른 뒤에만 고친다. violated 줄의 메모에는 Jira 키와 경로 줄거리를
   쓴다.
4. 모델이 지금 코드를 그린다고 확인하고 덮는 파일을 커밋한 뒤에만 `.claude/skills/billing-model-check/run.sh --sync` 로 아래
   블록을 HEAD 의 내용으로 다시 쓴다. 새 파일을 덮거나 지운 파일을 뺄 때는 블록의 경로 줄을 먼저 고치고 돌린다.

여러 커밋이 쌓여 모델이 크게 뒤처졌으면 pstack `/maintain-formal-verification-skill` 로 맞춘다.

## 범위와 가정

통과는 시나리오 상수 안의 모든 순서에 대한 말이다. 시스템 전체에 대한 말이 아니다.

- 사람 한 명, 구독 줄 하나다. 금액·요금제(월·연)·결제 메일·관리자 화면은 모델 밖이다. 기간 길이는 `Period` 눈금이다.
- 시계 한 눈금은 재시도 간격(하루)이다. 요청 하나와 스케줄러의 일 하나는 한 눈금 안에 끝나고, 열린 카드 등록 창은 눈금이
  넘어가면 버려진다(30분 시한).
- 살아 있는 서버의 토스 승인은 결과 모름 재확인의 10분 침묵과 점유 5분 안에 끝난다(승인 시간 제한 65초). 그래서 재확인은 다른
  서버가 묻는 중인 주문을 집지 않고, 점유는 서버가 멈출 때만 지난다.
- 토스는 주문의 첫 승인 요청에서 결과를 정하고, 같은 빌링키와 멱등 키(주문 ID)로 다시 물으면 같은 결과를 준다. 멱등 키는 승인
  주소와 함께 보고 그 주소에 빌링키가 들어가므로, 카드를 바꾼 뒤 다른 빌링키로 다시 보내면 새 요청이다 — 이미 승인한 주문이면
  결과 모름(`DUPLICATED_ORDER_ID`), 거절한 주문이면 새로 정한다. 응답은 오거나 사라진다. 시간 초과·5xx·검증 불일치는 한데 묶은
  "결과 모름"이다.
- 주문 조회는 토스가 정한 결과, 결과 모름, 주문 없음(404) 가운데 하나다. 정한 결과가 조회에 늦게 보일 수 있어 404 는 언제나 나올
  수 있다. 승인을 다시 요청하지 않는 15일 뒤(`APPROVAL_RETRY_WINDOW`)는 결과 모름에 들어 있다.
- 스토어 구독은 active 로 시작해 끝나는 것만 그린다. 기간·해지·결제 실패는 모델 밖이고, 스토어 기간의 끝은 토스 기간과 같지 않다고
  본다. PG 심사 결제(`PgReview*`)는 모델 밖이다.
- 사람의 환불은 도는 요청과 결과를 모르는 결제가 없을 때 한다. 갱신 전 확인과 승인 사이의 몇 초에 한 환불은 막지 못한다. 일부 환불은
  전부 환불과 같은 걸음이다.
- 결과를 모르는 결제를 팀에 알리는 것(`alertUnknown`)은 상태를 바꾸지 않아 그리지 않는다.
- 상수를 키우면 상태 수가 빠르게 는다. 상태가 가장 많은 것은 `renewal_withdraw` 다.

## 알려진 결함

지금은 없다. 기록이 모두 holds 이므로 violated 는 곧 새 위반이다.

모델이 찾았던 결함(SOMA-1281~1284)의 경로는 고쳐진 동작으로 단언한다. 재현은 `replay/WebBillingReplayIT.java`, CI 에서 도는
회귀 테스트는 `PaidPaymentSettleIT`·`Soma1283PaidPeriodIT`·`BillingRecheckWithoutKeySoma1282IT` 다. 고치지 않고 두는 결함이 생기면
여기에 성질, Jira 키, 줄거리를 적는다. 그 결함은 같은 시나리오의 같은 성질에서 다른 새 위반을 가린다.

## 덮는 코드

모델이 그리는 메서드(경로는 `apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/` 아래):

| 파일 | 메서드 |
|---|---|
| `app/CheckoutService.java` | startCheckout, complete, register, retryWithNewCard |
| `app/SubscriptionService.java` | cancel, renew, refundedAtToss, serveRecorded, applyRenewal, charge, recheck, ask, recordDone, alertRefund |
| `app/StoreBillingService.java` | apply(스토어 상태를 저장할지 가르는 조건) |
| `app/RenewalWorker.java` | runOnce, process, reconcile, reconcileClaimed |
| `adapter/sched/BillingRenewalScheduler.java` | runOnce 를 할 일이 없을 때까지 부르는 고리 |
| `adapter/db/PostgresBillingRepository.java` | openCheckout, claimCheckout, finishCheckout, saveCard, saveStore, expireStore, openFirstPayment, finishFirstPayment, finishRenewal, finishPaid, advance, markPastDue, expire, dropUnpaidKey, cancel, claimDue, claim, release, insertPayment, findPayment, hasUnresolvedPayment, lastPayment, lastServedPayment, finishPayment, claimUnknownPayment, claimUnsettledPayment, markRefundAlerted |
| `adapter/db/PostgresBillingStatusTransitions.java` | activate, advance, markPastDue, expire, cancel, expireForWithdrawal, claimCheckout, finishCheckout, closeOpenCheckoutsForWithdrawal |
| `adapter/db/BillingSubscriptionJpaRepository.java`, `BillingPaymentJpaRepository.java`, `BillingCheckoutJpaRepository.java` | 위 메서드가 쓰는 SQL |
| `adapter/db/PostgresBillingAccountErasure.java` | erase(탈퇴 트랜잭션의 결제 단계) |
| `adapter/toss/TossBillingGateway.java` | approve 의 결과 분류(승인·거절·결과 모름), lookup(승인하지 않는 조회) |
| `domain/BillingRules.java` | RETRY_DELAY, MAX_RETRIES, MAX_UNKNOWN_CHECKS, APPROVAL_RETRY_WINDOW, CHECKOUT_TTL, firstOrderId, renewalOrderId, pro |

`sync:` 는 모델이 아래 파일들을 그린다고 마지막으로 확인한 커밋이고, 줄마다 앞의 값은 그때 그 파일의 내용 해시(git blob 앞
12자리)다. run.sh 는 커밋이 아니라 내용 해시를 견주므로 squash merge 로 `sync:` 커밋이 dev 에 없어도 알림이 맞다. 브랜치에서
확인한 커밋은 그 PR 의 커밋 목록에서 본다.

<!-- coverage:start -->
```
sync: d7953893e
c06630d5b80d apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/CheckoutService.java
01bfbba25157 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/SubscriptionService.java
2fba370db872 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/RenewalWorker.java
fad66e26a278 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/StoreBillingService.java
49c7adb3ff7d apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/sched/BillingRenewalScheduler.java
66096b56310e apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingRepository.java
ba93500f259b apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingStatusTransitions.java
104ef63841bf apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingSubscriptionJpaRepository.java
b49def705ada apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingPaymentJpaRepository.java
f93ef46c1ac1 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingCheckoutJpaRepository.java
11c50fd1037c apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingAccountErasure.java
4c9716b18693 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/toss/TossBillingGateway.java
67cecce7dd0f apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/domain/BillingRules.java
33cd6bef38b3 docs/specs/billing/subscription.md
```
<!-- coverage:end -->
