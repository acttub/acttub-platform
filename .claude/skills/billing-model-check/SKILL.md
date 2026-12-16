---
name: billing-model-check
description: 웹 토스 결제·구독 코드(apps/api billing 모듈의 SubscriptionService·RenewalWorker·구독 상태 전이 SQL·토스 게이트웨이)나 docs/specs/billing/subscription.md 를 바꾸거나 리뷰할 때 쓴다. 겹친 요청·서버 멈춤에서 두 번 결제, 장부와 토스의 불일치, 결제된 기간의 손실이 생기는지 TLA+ 모델로 모든 순서를 검사한다.
---

# 웹 결제 형식 검증

`WebBilling.tla` 는 한 사람의 웹 토스 구독을 두고 카드 등록 창 콜백, 자동결제 스케줄러 서버, 해지, 탈퇴, 서버 멈춤이
끼어드는 모든 순서를 그린 TLA+ 모델이다. TLC 모델 검사기가 시나리오의 범위 안에서 모든 순서를 걷는다. 모델의 한 걸음은 코드의
저장소 메서드 하나(트랜잭션 하나) 또는 토스 호출 하나이고, 걸음 위 주석이 그 코드 자리다. 순서의 문제라 코드에 붙는 검증기가
아니라 모델 검사기를 골랐다.

## 성질

| 성질 | 뜻 | 깨지면 |
|---|---|---|
| NoDoubleCharge | 같은 기간을 토스에서 두 번 결제하지 않는다 | 한 기간 요금이 카드에서 두 번 빠진다 |
| LedgerMatchesToss | 장부(`billing_payments`)의 done·failed 가 토스의 실제 결과와 같다 | 돈이 나갔는데 장부는 failed 라 아무도 모른다 |
| PaidIsServedOrRefunded | 하던 요청이 다 끝나고 스케줄러도 할 일이 없으면, 돈이 나간 결제는 구독 기간이 됐거나 환불 알림이 나갔다. 장부가 unknown 인 결제는 운영자 몫이라 뺀다 | 돈만 나가고 Pro 도 환불도 없다 |
| PaidProKept | 결제로 열린 Pro 기간은 탈퇴하지 않는 한 끝나기 전에 사라지지 않는다 | 결제한 달에 Pro 가 끊기고 다음 기간 요금을 미리 걷는다 |
| PeriodOnlyMovesWhenPaid | 구독 기간은 토스에서 실제로 결제된 주문만큼만 늘어난다 | 돈을 안 냈는데 Pro 가 열린다 |

## 돌리기

아래 「덮는 코드」를 바꾸는 변경이면 커밋 전에 돌린다.

```bash
.claude/skills/billing-model-check/run.sh                  # 시나리오 일곱 개, 맥북 M 칩에서 2~5분
.claude/skills/billing-model-check/run.sh renewal_cancel   # 고른 시나리오만
```

Java 11 이상이 있어야 한다. 처음 돌 때 tla2tools 1.7.4 를 `~/.cache/tla/` 에 받고 SHA-256 을 맞춘다(`TLA2TOOLS_JAR` 로
다른 자리를 줄 수 있다). 시나리오와 성질마다 TLC 를 한 번 돌려 결과를 `expected.tsv`(기록)와 견준다. 끝 코드 0 은 기록과 같음,
1 은 다름, 2 는 모델 오류다. TLC 출력은 `OUT`(기본은 새 임시 폴더)의 `<시나리오>-<성질>.out` 에 남는다. 시나리오가 무엇을
겹치는지는 `scenarios/<시나리오>.cfg` 첫 줄에 있다.

run.sh 는 먼저 덮는 코드의 내용이 모델을 확인한 때와 다른지 알린다. 알림이 뜨면 「코드가 바뀌었을 때」부터 한다. 알림 없이 끝
코드 0 이면, 변경이 시나리오의 범위 안에서 성질을 새로 깨지 않았다.

## 결과 읽기

모든 결과는 pstack `/statechart` 스킬로 읽는다. 그 결과를 낸 TLC 입력, 곧 `OUT` 의 `WebBilling.tla` 와
`<시나리오>-<성질>.cfg` 를 건넨다. 위반은 최단 경로를, holds 는 상태가 움직이는 그림을 내준다. 경로의 걸음 이름이
`WebBilling.tla` 의 동작 이름이고, 그 동작 위 주석이 코드 자리다.

- holds 가 violated 로 바뀌었다: 새 위반이다. 「진짜 결함인지 가리기」로 간다.
- violated 가 holds 로 바뀌었다: 결함이 고쳐졌거나 모델이 코드보다 약해졌다. 고친 PR 이면 기록을 고치고 그 Jira 이슈의 완료
  조건을 채운다. 아니면 코드와 달라진 걸음을 찾는다.
- 모델 오류: TypeOK 위반이거나 "not in the domain"(모델의 수 범위 `MaxStart`·`Attempts` 초과)이다. 결과가 아니다. 범위나
  시나리오 상수를 고쳐 다시 돌린다.

### 진짜 결함인지 가리기

위반 경로는 실제 코드에서 다시 걸어야 결함이다.

1. `replay/WebBillingReplayIT.java` 를 `apps/api/src/test/java/com/acttub/actingapi/billing/billing/` 에 복사하고 경로대로
   테스트를 하나 더한다. 겹침은 스레드 없이, 한 요청이 저장소 메서드에 들어가기 직전(`before.put("<메서드>", ...)`)이나 토스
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
- 토스는 멱등 키(주문 ID)의 첫 요청에서 결과를 정하고 같은 키에는 같은 결과를 준다. 응답은 오거나 사라진다. 시간 초과·5xx·
  검증 불일치는 한데 묶은 "결과 모름"이다.
- 스토어 구독(apple·google)과 PG 심사 결제(`PgReview*`)는 모델 밖이다.
- 상수를 키우면 상태 수가 빠르게 는다. 가장 큰 `renewal_two_servers` 가 50초쯤 걸린다.

## 알려진 결함

동기화 커밋의 코드를 `replay/WebBillingReplayIT.java` 로 걸어 확인한 결함이다. 기록의 violated 줄은 모두 이 넷 중 하나다.
결함이 있는 성질은 그 시나리오에서 다른 새 위반을 가린다. 그 성질의 경로를 볼 때는 아는 결함의 경로인지부터 본다.

| 성질 | Jira | 줄거리 |
|---|---|---|
| NoDoubleCharge | SOMA-1281 | 두 구독 창의 콜백이 둘 다 expired 를 읽고 첫 결제를 두 번 승인한다 |
| LedgerMatchesToss | SOMA-1282 | 결과 모르는 결제의 재확인이, 빌링키가 지워졌으면 토스에 묻지 않고 failed 로 적는다 |
| PaidProKept | SOMA-1283 | 해지·재확인·카드 바꾸기가 낡은 상태로 `expire`·`markPastDue` 를 써서 방금 결제된 기간을 지운다 |
| PaidIsServedOrRefunded | SOMA-1284 | 탈퇴·만료 뒤 읽어 둔 키로 자동결제하고 `advance` 0행에 환불 알림이 없다. 첫 결제 done 과 `activate` 사이에 멈추면 아무도 다시 집지 않는다 |

## 덮는 코드

모델이 그리는 메서드(경로는 `apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/` 아래):

| 파일 | 메서드 |
|---|---|
| `app/SubscriptionService.java` | startCheckout, complete, register, cancel, renew, applyRenewal, charge, ask |
| `app/RenewalWorker.java` | runOnce, process, reconcile |
| `adapter/sched/BillingRenewalScheduler.java` | runOnce 를 할 일이 없을 때까지 부르는 고리 |
| `adapter/db/PostgresBillingRepository.java` | openCheckout, claimCheckout, finishCheckout, saveCard, choosePlan, activate, advance, markPastDue, expire, dropUnpaidKey, cancel, claimDue, release, insertPayment, findPayment, hasUnresolvedPayment, lastPayment, finishPayment, claimUnknownPayment |
| `adapter/db/PostgresBillingStatusTransitions.java` | activate, advance, markPastDue, expire, cancel, expireForWithdrawal, claimCheckout, finishCheckout, closeOpenCheckoutsForWithdrawal |
| `adapter/db/BillingSubscriptionJpaRepository.java`, `BillingPaymentJpaRepository.java`, `BillingCheckoutJpaRepository.java` | 위 메서드가 쓰는 SQL |
| `adapter/db/PostgresBillingAccountErasure.java` | erase(탈퇴 트랜잭션의 결제 단계) |
| `adapter/toss/TossBillingGateway.java` | approve 의 결과 분류(승인·거절·결과 모름) |
| `domain/BillingRules.java` | RETRY_DELAY, MAX_RETRIES, MAX_UNKNOWN_CHECKS, CHECKOUT_TTL, firstOrderId, renewalOrderId, pro |

`sync:` 는 모델이 아래 파일들을 그린다고 마지막으로 확인한 커밋이고, 줄마다 앞의 값은 그때 그 파일의 내용 해시(git blob 앞
12자리)다. run.sh 는 커밋이 아니라 내용 해시를 견주므로 squash merge 로 `sync:` 커밋이 dev 에 없어도 알림이 맞다. 브랜치에서
확인한 커밋은 그 PR 의 커밋 목록에서 본다.

<!-- coverage:start -->
```
sync: 4d8674e58
db0bf81daf84 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/SubscriptionService.java
b8d399cf3571 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/app/RenewalWorker.java
49c7adb3ff7d apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/sched/BillingRenewalScheduler.java
c491da5fb337 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingRepository.java
811a9f6cd30f apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingStatusTransitions.java
93bcc1795ffa apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingSubscriptionJpaRepository.java
0609972c16dc apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingPaymentJpaRepository.java
f93ef46c1ac1 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/BillingCheckoutJpaRepository.java
11c50fd1037c apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/db/PostgresBillingAccountErasure.java
6a7bd28c24f0 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/adapter/toss/TossBillingGateway.java
97539800acb1 apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/domain/BillingRules.java
5b62a89e19d1 docs/specs/billing/subscription.md
```
<!-- coverage:end -->
