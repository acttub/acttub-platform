# billing.subscription 앱 ACTTUB Pro 정기결제

[공통 규칙](../common.md) · [기능 스펙 목차](../README.md)

- 도입: 1.0.x (SOMA-818). 서버 플래그 `BILLING_APP_ENABLED`(기본 false) 뒤에 있다.
- 화면: pen ⑥ Pro · 안내(P0xJ9), 오늘 무료 코칭 다 씀(a5y1Qr), 무료 대본 3개(WLdNc), 결제 창(t2V04c, 토스 화면), 외부 결제 안내
  (hD5to, iOS), 결제 완료(kqeG6), 설정 · 구독 관리(GmTw6), 결제하지 못했어요(ETD1H), 지금 대본과 바꾸기 확인(K7q5Vk)
- 테이블: `billing_subscriptions`·`billing_checkouts`·`billing_payments`(V64), 요금제 열 `plan`(V92, SOMA-1068), 결제 효과 열 `effect`(V116, SOMA-1284)

## 기능
Pro 는 월 3,900원(부가세 포함) 구독이다(연 구독은 아래 개정 절). 결제는 출처별로 받는다. 웹은 토스페이먼츠 자동결제(카드 등록 →
빌링키 → 첫 결제 → 매월 자동결제), 앱은 App Store·Google Play 구독이다(아래 「개정: 결제 출처별 구독」). 무료는 코칭 하루 3회차·리딩
대본 3개 보관이다(한도 강제는 별도 플래그). 고도화된 코칭(상위 AI 모델, 습관을 기억하는 코칭, 장면·대사별로 더 자세한 코칭 노트)을
Pro 혜택으로 안내한다. 이 혜택의 구현은 이 스펙이 정하지 않는다. 토스 구독은 계정에 붙어 구매 복원이 없다(스토어 구독은 아래 「앱의 복구」). 7일 이내 전액 환불은 지금은 운영자가 토스 관리자에서 처리한다(앱 화면 없음).

## 흐름
1. 웹 `/pricing`의 「Pro 구독하기」가 `POST /v2/billing/checkout {purpose: subscribe, plan?}` 을 부르면 서버가 일회용 카드 등록 창을
   만들고 주소를 준다(`/v2/billing/web/checkout/{state}`, 30분, 한 번만). state 원문은 주소에만 있고 DB 에는 SHA-256 만 남는다.
   `purpose: change_card` 는 웹 내 계정의 「카드 바꾸기」가 부른다. 앱은 부르지 않는다.
2. 웹은 그 주소로 옮겨 간다. 페이지는 토스 SDK v2 `requestBillingAuth({method:'CARD'})` 를 바로 띄운다. 카드 정보는 토스 화면에서만 입력된다.
3. 토스가 성공(`…/success?customerKey&authKey`)·실패(`…/fail?code`) 콜백으로 브라우저를 보낸다. 서버는 창을 한 번만 집어
   빌링키를 받고(AccountSecrets AES-256-GCM 암호문으로 저장) subscribe 면 고른 요금제 금액을 승인한다. change_card 는 아래
   「상태」의 결제 수단 바꾸기를 따른다. 어느 결과든
   `BILLING_WEB_RETURN_URL?status=done|failed|unknown|canceled|invalid` 로 302 한다.
4. 웹 결과 화면(`/pricing/result`)은 `GET /v2/billing/me` 로 서버 상태를 다시 읽어 결제 완료·결제하지 못했어요를 가른다(주소의 status 는 참고만).

앱은 토스 결제 창을 열지 않는다(아래 「개정: 결제 출처별 구독」).

## 상태
| status | 뜻 | Pro |
|---|---|---|
| none | 구독 없음(카드만 등록하고 첫 결제가 안 된 경우 포함, 저장값은 expired) | 아니오 |
| active | 자동결제 중. `next_billing_at` = 이번 기간 끝 | 예 |
| canceled | 자동결제만 해지. 이번 기간(`period_end`) 끝까지 | 기간 안이면 예 |
| past_due | 자동결제 실패. `retry_count` 번 실패, `next_billing_at` = 다음 재시도 | 토스는 재시도가 끝날 때까지 예, 스토어는 아니오 |
| expired | 끝남(해지 기간 만료·재시도 소진·탈퇴). 빌링키 삭제 | 아니오 |

- 전이: none → active(첫 결제 성공). expired → active(다시 구독, 첫 결제 성공). active → canceled(해지) → expired(기간 끝, 결제 없음). active → past_due(자동결제 거절,
  하루 뒤 재시도) → active(성공) 또는 expired(1회 + 재시도 3회 모두 실패). past_due 에서 해지하면 바로 expired.
  해지가 상태를 읽은 뒤 자동결제가 상태를 바꿨으면(재시도 성공·거절) 해지는 다시 읽어 지금 상태대로 한다. 그 사이 결제된 구독은
  canceled 가 되어 결제된 기간 끝까지 Pro 이고, 해지 요청은 사라지지 않는다.
- 토스 past_due 는 하루에 한 번씩 세 번 다시 시도하는 동안 Pro 를 유지한다. 재시도가 성공하면 새 기간은 원래 기간 끝부터라 그 날들의
  값도 받기 때문이고, 카드를 고칠 시간을 준다. 끝내 실패하면 expired 가 되며 그때 Pro 가 끝난다. 그 날들의 값은 청구하지 않는다.
- 다음 결제일은 한국 시간 같은 날짜의 다음 달(31일 → 말일).
- 결제 수단 바꾸기(`purpose: change_card`)는 결제 없이 카드만 바꾼다. past_due 였으면 새 카드로 바로 한 번 결제한다. 이 결제는
  스케줄러와 같은 점유를 잡고 한다. 다른 서버가 그 구독을 결제하는 중이면 바로 결제하지 않고 `status=unknown` 으로 돌려보낸다.
  카드는 바뀌었으므로 그 시도가 실패하면 다음 재시도가 새 카드로 결제한다. 돌아온 `status` 의 뜻은 이렇다.

  | status | 뜻 | 화면이 할 일 |
  |---|---|---|
  | done | 카드가 바뀌었다. past_due 였으면 새 카드로 결제도 됐다 | 새 카드(`card_last4`)를 보인다 |
  | failed | 카드를 등록하지 못했거나, 창을 연 뒤 구독이 끝났거나(카드는 남기지 않는다), 카드는 바뀌었지만 past_due 결제가 거절됐다 | `/v2/billing/me` 를 다시 읽는다. `past_due` 면 결제 실패와 다음 재시도, `expired` 면 다시 구독하기 |
  | unknown | 카드는 바뀌었고 past_due 결제의 결과를 아직 모르거나, 앞선 결제를 토스에서 확인하지 못해 다음 재시도로 미뤘다 | 확인 중이라고 알리고 `/v2/billing/me` 를 다시 읽는다 |
  | canceled | 사용자가 토스 창을 닫았다. 바뀐 것이 없다 | 원래 화면으로 돌아간다 |
  | invalid | 없거나 지났거나 이미 쓴 창이다. 바뀐 것이 없다 | 다시 시작하게 한다 |
- 첫 결제가 거절되면(콜백에서, 또는 결과를 모르던 첫 결제를 다시 물어 거절로 확인되면) 등록한 카드의 빌링키를 지운다. 줄은 expired
  (응답은 none) 그대로이고 다음 구독은 새 창에서 새 키를 받는다. 결과를 모르는 동안은 그 키로 다시 승인해야 할 수 있어 남긴다. 그 사이 다른
  창으로 구독해 expired 가 아니면 지우지 않는다.
- 탈퇴는 구독을 expired 로 바꾸고 빌링키를 지운다. 결제 기록은 남는다.
- 성공 콜백이 빌링키를 받거나 첫 결제를 승인받는 사이에 다른 기기의 탈퇴가 끝날 수 있다([공통 「탈퇴와 겹친 쓰기」](../common.md#탈퇴와-겹친-쓰기)).
  카드 저장, 첫 결제 열기, active 전환은 탈퇴와 같은 users 행을 먼저 잡고 계정이 아직 활성인지 다시 본다. 키를 받는 사이에 탈퇴했으면 카드를
  저장하지 않고 결제하지 않으며 `status=failed` 로 돌려보낸다. 카드를 저장한 뒤 첫 결제를 열기 전에 탈퇴했어도 결제하지 않고
  `status=failed` 다. 승인을 기다리는 사이에 탈퇴했으면 승인된 결제 기록(done)은 남지만 구독은 active 가 되지 않고 `status=failed` 이다. 서버는 그 주문 ID 와 금액을 Slack #사용자-문의에 환불 대상으로 알리고(`SUPPORT_SLACK_WEBHOOK_URL`, 회원 정보는
  싣지 않는다) 오류 로그도 남긴다. 결과를 모르던 첫 결제를 나중에 다시 물어 승인으로 확인했는데 이미 탈퇴했어도 같은 기록·알림을 남긴다.
  환불은 사람이 토스 관리자에서 한다. 자동 환불(결제 취소 API)은 하지 않는다.
- 토스에서 승인된 결제는 구독 기간이 되거나 환불 대상으로 알린다(SOMA-1284). 첫 결제·자동결제·결과 모름 재확인이 모두 같다. 결제 기록을
  done 으로 적는 트랜잭션에서 첫 결제는 구독을 열고 자동결제는 다음 기간으로 넘긴다. 승인을 기다리는 사이에 탈퇴했거나, past_due 에서
  해지했거나, 다른 길로 이미 구독 중이어서 그럴 수 없으면 결제 기록만 남기고 위처럼 환불 대상으로 알린다. 이때 구독 메일은 보내지 않는다.
- 결제 기록의 `effect` 는 구독 기간이 됐으면 `served`, 되지 못했으면 `pending` 이고 환불 대상으로 알린 뒤 `refund` 다. 알리기 전에 서버가
  멈추면 스케줄러가 10분 뒤 그 결제를 다시 집어 알린다. 알린 뒤 `refund` 를 적기 전에 멈추면 같은 주문의 알림이 한 번 더 갈 수 있다.
- 환불은 사람이 토스 관리자에서 하고 서버는 그 알림을 받지 않는다. 그래서 자동결제(재시도와 카드 바꾸기의 즉시 결제 포함)는 새로
  결제하기 전에 구독 기간이 된 마지막 결제를 토스에 주문 ID 로 조회한다. 전액(`CANCELED`)이든 일부(`PARTIAL_CANCELED`)든 환불했으면 결제하지 않고 구독을
  expired 로 끝내며 빌링키를 지운다. 일부 환불도 이용한 날짜만큼 빼고 돌려주는, 그만두는 환불이기 때문이다. 조회하지 못하면 결제도 상태도 바꾸지 않고 다음 주기로 미룬다. 카드 바꾸기였으면 카드만 바뀌고 `status=unknown`
  이다. 토스에 그 주문이 없으면(404) 환불했다는 근거가 없으므로 이어서 결제한다. 환불한 구독이 끝나는 것은 이 확인을 할 때라, 환불한
  날부터 이번 기간 끝까지는 Pro 가 남는다. 그 사이 Pro 를 바로 끝내는 운영 경로는 아직 없다.
- 자동결제는 승인을 요청하기 직전에 구독을 다시 읽어 해지·탈퇴·만료됐거나 결제 기간·시도 횟수·요금제가 바뀌었으면 요청하지 않는다. 구독은
  그대로인데 빌링키만 없으면 토스에 묻지 않고 실패로 적어 past_due 로 넘긴다.
- 토스와 스토어 구독이 겹치면(구독은 사람당 한 줄) 이용 중인 쪽이 남는다. 토스 카드 등록 창을 연 뒤 스토어 구독이 시작됐으면 콜백은
  카드를 저장하지 않고 결제하지 않으며 `status=failed` 로 돌려보낸다. 토스가 past_due 일 때 유효한 스토어 구독을 읽으면 그 줄이 스토어
  구독으로 바뀌고 빌링키가 지워져 토스는 더 결제하지 않는다. 그때 응답을 기다리던 토스 승인이 나중에 성공으로 확인되면 환불 대상으로 알린다.

## 두 번 결제하지 않는다
- 결제 시도 하나 = 주문 ID 하나(`billing_payments.order_id` UNIQUE) = 토스 `Idempotency-Key`. 기록을 결과 모름(`unknown`)으로 먼저
  넣고 승인한다. 승인 응답을 받기 전에 서버가 멈춰도 그 결제는 결과 모름으로 남아 아래처럼 다시 묻는다. 같은 주문 ID 가 이미
  있으면 새 주문을 만들지 않고 그 주문의 결과를 다시 묻는다. 결제 기록의 상태는 `unknown`·`done`·`failed` 셋이다.
- 한 사람의 첫 결제는 구독 창이 여럿 열려 있어도 하나만 승인한다(SOMA-1281). 성공 콜백은 users 행과 구독 줄을 잠그고, 아직 구독
  전(expired)이고 결과를 모르는 결제가 없을 때만 고른 요금제를 적고 첫 결제를 넣는다. 늦게 온 콜백은 결제하지 않는다. 이미 구독 중이면 카드만 바꾸고
  `status=done`, 다른 첫 결제의 결과를 아직 모르면 `status=unknown` 으로 돌려보낸다. 첫 결제의 승인 기록(done)과 구독 시작(active)은
  한 트랜잭션이라 그 사이에 다른 창이 결제하지 못한다. 승인됐는데 구독을 시작할 수 없으면(탈퇴, 그 사이 다른 길로 구독 중이거나 스토어
  구독 줄로 바뀜) 환불 대상으로 알린다(위 「상태」의 탈퇴와 같은 알림).
- 자동결제 주문 ID 는 (구독, 기간 시작일, 시도 번호)로 정해진다. 재시도는 다음 번호다.
- 결과를 모르면(시간 초과·5xx·검증 불일치·`DUPLICATED_ORDER_ID`) 실패로 단정하지 않고 `unknown` 으로 두고, 스케줄러가 10분
  뒤부터 10분에 한 번 스무 번, 그 뒤에는 하루에 한 번 다시 묻는다. 다시 물을 때는 늘 토스에 주문 ID 로 결제를 조회하는 것이 먼저다(`GET /v1/payments/orders/{orderId}`,
  SOMA-1282). 토스는 멱등 키를 승인 주소와 함께 보고 그 주소에 빌링키가 들어가서, 카드가 바뀐 뒤에는 같은 주문의 승인을 다시 보내도 같은
  요청으로 보지 않기 때문이다. 주문 ID 와 금액이 같은 `DONE` 이면 done, 승인 실패(`ABORTED`)·만료(`EXPIRED`)면 failed 다. 토스에 그런
  주문이 없으면(404 `NOT_FOUND_PAYMENT`) 승인 요청이 닿지 않은 것이라 구독 줄의 지금 빌링키로 같은 주문의 승인을 다시 요청한다. 금액과
  주문명은 구독 줄이 아니라 결제 기록의 것이다(그사이 구독 줄의 요금제가 바뀔 수 있다). 빌링키가
  지워졌으면(탈퇴, past_due 해지, 재시도 한도 뒤 만료, 먼저 거절된 다른 창의 첫 결제가 늦게 키를 지움, 스토어 구독 줄로 바뀜) 승인하지
  않고 unknown 으로 둔다. 승인을 다시 요청하는 것은 그 결제 기간의 시작부터 15일 안뿐이고(토스 멱등 키의 유효 기간) 그 뒤에는 조회만 한다. 조회 실패, 다른 주문이나 금액, 취소·진행 중 상태도 결과를 단정할 수 없어 unknown 으로 둔다.
  결과를 모르는 결제가 있는 구독은 새로 결제하지 않고, 그 사람의 새 구독 창도 열지 않는다(409 payment_pending).
  20번째에도 결과를 모르면 그 주문 ID 와 금액을 환불 대상과 같은 Slack 채널에 한 번 알린다. 그 뒤에도 하루에 한 번씩 물어 토스가 답하면
  저절로 풀린다. 풀리기 전까지 자동결제는 그 구독을 다시 집지 않고 새 구독 창은 409다. 토스가 끝내 답하지 않으면 운영자가 토스
  관리자에서 주문 ID 로 결과를 확인해 장부를 직접 고친다.
- 스케줄러(`BILLING_RENEWAL_POLL_MS`, 기본 10분)는 구독 하나를 `FOR UPDATE SKIP LOCKED` 와 5분 점유로 집는다. 결과 모름 재확인과
  결제 수단 바꾸기의 즉시 결제도 같은 점유를 잡으므로, 같은 구독의 결제 시도와 그 결과 반영은 한 번에 하나만 돈다. 재확인은 다른 쪽이
  점유하고 있으면 이번에는 묻지 않고 다음 차례에 다시 집는다(이번 차례도 물은 횟수에 센다).
- 결제 실패를 구독에 반영하는 쓰기(past_due·expired)와 past_due 해지는 읽어 둔 상태·기간 끝·재시도 횟수가 그대로일 때만 된다. 점유가 지난 뒤
  늦게 끝난 시도도 그 사이 결제된 기간을 지우거나 past_due 로 되돌리지 않는다(SOMA-1283).

## API (앱 토큰·동의·클라이언트 판 게이트 안)
| 경로 | 응답·오류 |
|---|---|
| `GET /v2/billing/me` | `{status, pro, amount, period_end, next_billing_at, card_company, card_last4, retry_count, limits_enforced, provider, grant_ends_at, app_enabled, plan}`. `plan` 은 `monthly`·`yearly`(구독 없음은 monthly) |
| `POST /v2/billing/checkout` | 본문 `{purpose: subscribe\|change_card, plan: monthly\|yearly}`(둘 다 생략 가능, plan 기본 monthly) → `{checkout_url, return_url, expires_at}`. 403 billing_member_required(게스트), 409 already_subscribed, 409 no_subscription, 409 payment_pending, 422 invalid_purpose, 422 invalid_plan, 422 plan_unavailable(웹 연 구독 스위치 꺼짐), 429 |
| `POST /v2/billing/subscription/cancel` | me. 409 no_subscription |

경로마다 보는 스위치가 다르다. `checkout` 은 웹 토스 설정만 본다 — 닫혀 있으면(플래그 꺼짐·키 모양이 틀림·클라이언트 키와
시크릿 키의 test_·live_ 종류가 다름·주소 설정 오류) 404 `billing_unavailable` 이다. `me`·`cancel` 은 웹 토스가 열렸거나
`BILLING_APP_ENABLED` 가 켜졌으면 열리고 둘 다 아닐 때만 404다(`BillingSettings.webUsable`·`usable`). 결제 기능이 닫히면 앱은
Pro 진입점을 숨긴다.
브라우저 경로 `GET /v2/billing/web/checkout/{state}`(HTML)·`/success`·`/fail` 은 게이트 밖이다.

## 무료 한도 (`BILLING_FREE_LIMITS_ENABLED`, 기본 false)
결제 기능이 열려 있고 이 플래그가 켜져 있고 Pro 가 아닐 때만 건다. 꺼져 있으면 아무것도 바뀌지 않는다.
- 코칭: 한국 시간 오늘 0시 이후 만든 회차(영상 있는·없는 코칭, 이어하기, 그만둔 회차의 다시 분석. 분석이 실패해 닫힌 회차는 빼고 센다)가 3개면 네 번째 시작이 429 `free_daily_coaching_limit`
  → 앱 「오늘 무료 코칭을 다 썼어요」 시트. 같은 요청의 재전송은 한도보다 먼저라 막히지 않는다.
  보상형 광고를 끝까지 본 날은 그날 한도가 받은 횟수만큼 늘어난다(SOMA-1067, `COACHING_REWARDED_AD_ENABLED`, 기본 꺼짐).
  행동은 [app.ads 「보상형 광고」](../app/ads.md#보상형-광고-soma-1067)가 정본이다.
- 코칭 길이(SOMA-1131): 코칭 한 번은 배우 답 `COACHING_FREE_REPLY_LIMIT`번(기본 7, 0 이하면 끔)까지다. 행동은
  [practice.coach 「규칙·제약」](../practice/coach.md#규칙제약)의 「무료 코칭 길이」가 정본이다.
- 리딩 대본: 보관 대본이 3개면 새 대본 저장·나누기 요청이 403 `free_script_limit` → 앱 「무료는 대본 3개까지 보관해요」 시트.
  「대본 하나 지우고 넣기」는 보관 대본이 하나면 바로, 둘 이상이면 지울 대본을 고르게 한 뒤(「어떤 대본을 지울까요?」) 그 대본을
  지우고(연습 기록도 함께) 같은 글로 다시 나눈다. 이미 접수된 나누기 작업의 완료 시점은
  회원 한도(100)로 본다 — 한도 직전에 동시에 여러 개를 넣으면 3개를 넘을 수 있다.
- 대본 같이 만들기(SOMA-1210): 하루 만들기 한도가 무료 3개·Pro 20개(한국 시간 자정부터 센다)이고, 무료가 넘으면 429
  `free_sample_script_daily_limit` → 앱 실패·결과 화면의 「Pro로 하루 20번」. 행동은 [reading.cocreate 「규칙·제약」](../reading/cocreate.md#규칙제약)이 정본이다.

무료 한도는 Pro 가 아닌 모든 회원과 게스트에게 걸린다. `GET /v2/billing/me` 의 `limits_enforced` 는 한도 설정이 켜져 있는지를 싣는다(앱은 이 값을 쓰지 않고
429·403 응답으로 시트를 띄운다).

## 설정
서버 환경 변수와 기본값은 `deploy/home/compose.yml`의 api 환경과 `deploy/home/.env.example`이 정본이다. 두 파일에 없는
`BILLING_RENEWAL_POLL_MS`·`BILLING_RENEWAL_INITIAL_DELAY_MS`는 `BillingRenewalScheduler`의 기본값이 정본이다. 비밀 값은 환경변수로만 준다.

## 구독 메일 (SOMA-961)

웹 토스 결제가 승인되면(첫 결제와 매달 자동결제) 가입 메일(`users.email`)로 구독 메일을 한 통 보낸다. 이 메일을 전자상거래법 제13조 제2항의
계약내용 전자문서로 쓴다.

- 담는 것: Pro로 열린 기능 3줄, 상품·금액(부가세 포함)·결제 수단(카드사·끝 4자리)·결제 일시·이용 기간·다음 결제일·주문 번호,
  「구독 관리」(`/account`), 자동결제·해지 안내, 환불 규정(`/refund`), 문의처, 사업자 정보, 약관·개인정보 처리방침.
- 제목: 첫 결제 「Pro 구독을 시작했어요 · 3,900원 결제 완료」, 자동결제 「Pro 구독이 갱신됐어요 · 3,900원 결제 완료」.
- 결제 결과와 무관하다: 메일 주소가 없거나 발송이 실패해도 결제·구독 상태는 그대로다. 결제 요청을 붙잡지 않도록 따로 보낸다.
- 승인된 결제가 구독 기간이 됐을 때만 보낸다. 환불 대상으로 알리는 결제에는 보내지 않는다(위 「상태」).
- 같은 주문은 한 번만 보낸다(승인이 done 으로 바뀌는 순간에만 보내고, Resend `Idempotency-Key`=주문 번호).
- 자동결제가 거절돼 past_due 가 된 첫 실패에는 결제 실패 메일을 한 통 보낸다. 제목은 「Pro 결제가 안 됐어요 · 카드를 확인해 주세요」이고
  상품·금액·결제 수단·다음 결제 시도 날짜, 「카드 바꾸기」(`/account`), 재시도 횟수와 그동안 Pro 유지, 해지하면 바로 끝난다는 안내를
  담는다. 재시도가 또 실패하거나 구독이 끝날 때는 보내지 않는다. 다음 기간에 다시 거절되면 또 한 통 보낸다. 첫 결제가 거절된 때는
  결제 화면이 바로 알리므로 보내지 않는다.
- 앱 스토어 결제는 애플·구글이 영수증을 보내므로 보내지 않는다.
- 토스 승인 요청의 `customerEmail` 도 같은 주소로 넘긴다(토스 결제내역 메일).
- 설정: `BILLING_MAIL_ENABLED`(기본 false), `RESEND_API_KEY`(비밀), `BILLING_MAIL_FROM`(기본 `ACTTUB <no-reply@acttub.com>`).

## 개정: 결제 출처별 구독 (SOMA-818, 1단계)

구독은 결제 출처(`provider`)별로 받는다. 이렇게 나눈 경위는 팀 위키 `decisions/billing-background`에 있다.

- `toss`: 웹(acttub.com) 토스 정기결제. 카드 등록·첫 결제·자동결제 스케줄러·재시도는 이 출처만 처리한다.
- `apple`·`google`: 앱 스토어 구독(2단계). 스토어 알림이 갱신하고, 스케줄러·서버 해지·서버 재결제는 건드리지 않는다.
  스키마는 `store_product_id`·`store_original_transaction_id`(apple)·`store_purchase_token`(google)로 준비돼 있다.
- Pro 판정 = (결제 기능이 열려 있음) AND ((구독이 Pro) OR (지금 유효한 grant 기간)). 결제 기능이 닫혀 있으면 아무도 Pro 가 아니다
  (그때는 무료 한도도 걸리지 않는다). 구독이 Pro 인 것은 토스 active(기간과 상관없이 — 스케줄러가
  늦어도 끊지 않는다), 토스 past_due(재시도가 끝날 때까지), 스토어 active(기간 끝 + 6시간 안), canceled(기간 안)다(`BillingRules.pro`). grant는 카드 없이 서버가 주는 기간
  (예: 11월 무료 한 달)이고 `billing_pro_grants`에 SQL·관리 경로로 넣는다. 자동으로 넣는 곳은 친구 초대 보상(reason `friend_invite`,
  [account.invite](../account/invite.md)) 하나다.
- 스위치: `BILLING_WEB_ENABLED`(기본 false)가 꺼져 있으면 카드 등록 창·콜백·재시도·자동결제가 모두 막혀 토스 호출이 나가지 않는다.
  키는 test_·live_ 둘 다 받되 두 키의 종류가 같아야 하고, 값은 환경변수로만 준다. 복귀 주소는 `BILLING_WEB_RETURN_URL`(웹 https).
  `BILLING_APP_ENABLED`(기본 false)는 앱 Pro 화면을 여는 스위치(2단계 자리)이고 토스를 열지 않는다.
- 앱은 웹 결제로 보내는 버튼·링크·문구를 두지 않는다. 웹에서 결제한 구독은 「웹에서 결제한 구독이에요」 한 줄만 보인다.
- 웹: `NEXT_PUBLIC_BILLING_WEB_ENABLED=true` 빌드에서만 `/pricing`의 「Pro 구독하기」가 서버 카드 등록 창으로 간다(꺼져 있으면
  심사용 `/pg-review` 그대로). 결과 화면은 `/pricing/result`. 게스트는 403 `billing_member_required`이고 웹은 로그인 화면으로 보낸다([account.login](../account/login.md#규칙제약) 웹 로그인).

## 개정: 스토어 구독 (SOMA-818, 2단계)

앱의 Pro 구매는 App Store·Google Play 구독이고 RevenueCat 으로 받는다(앱 SDK `react-native-purchases`, 서버는 RevenueCat REST API v1).
상품은 양 스토어 공통 `acttub_pro_monthly`(월 3,900원, 1개월 자동 갱신)과 `acttub_pro_yearly`(연 32,500원 = 월 요금 12개월 46,800원에서 30% 할인,
1년 자동 갱신) 둘이다. Google 은 구독 ID 가 각각 `acttub_pro_monthly`·`acttub_pro_yearly`, 기본 요금제 ID 가 `monthly`·`yearly`다. Apple 은 같은 구독
그룹에 두 상품을 둔다. RevenueCat 에서는 entitlement `pro` 에 두 상품을 붙이고, current offering(`default`)의 `$rc_monthly`·`$rc_annual` 패키지로 판다.
장부 amount 는 산 상품의 정가(3,900·32,500)이고 실제 청구액은 스토어가 정한다. Pro 화면은 월·연을 고르게 하고(기본 월), 오퍼링에 없는 요금제는 고를 수 없다.
연 구독은 앱 스토어 전용이다 — 웹 토스는 계약 조건(서비스 제공 기간 1개월 이내) 때문에 월 구독만 판다. 웹 토스 결제는 이 단계 범위가 아니다.
(웹 연 구독은 아래 「개정: 웹 연 구독」의 스위치 뒤에 있다. 스위치가 꺼져 있는 동안은 이 문단이 그대로다.)

### 앱이 사용자에게 보이는 동작
- Pro 안내 화면은 서버가 앱 결제를 열었고(`app_enabled`) 아직 Pro 가 아닐 때만 요금제·[Pro 시작하기]·[구매 복원]을 그린다. 요금제 카드에
  요금제 이름, 스토어가 준 현지화 가격(패키지의 priceString), 자동 갱신 주기를 두고, 그 아래 해지 방법(iOS 설정 > Apple 계정 > 구독, Android Play
  스토어 > 결제 및 정기 결제)과 구매 복원·이용약관·개인정보 처리방침 링크를 둔다. 들어온 곳(`from`: 코칭 한도·대본 한도·발음 보고서·대본 만들기 한도)에 따라 위 안내·제목·혜택
  세 줄이 다르다. 이미 Pro(웹 결제·기간 부여 포함)이면 버튼 대신 「이미 Pro를 이용 중이에요」만 보인다. 앱 안에서 웹 결제로 보내는 링크·문구는 없다.
- 진행 중에는 스피너 대신 짧은 문구(결제창을 여는 중이에요 / 결제를 확인하고 있어요 / 구독을 찾는 중이에요)를 보인다. 팝업·바텀시트는 쓰지 않는다. 확인되면 결제 완료 화면으로 바꾸되, 그사이 Pro 안내를 떠났으면 보고 있던 화면을 그대로 둔다.
- 구독 관리: 위 상태 상자(무료·무료 Pro 기간·이용 중·해지 예약·결제 실패·웹 결제·다른 스토어 구독)와 줄 목록(스토어 구독 관리·환불 기준·구매 복원)이다.
  이 기기 스토어의 구독이면 「App Store·Play 스토어에서 구독 관리」가 스토어의 구독 관리 화면을 연다. 상태별 내용은 `lib/billing.ts` 의 `manageView` 가 정한다.
- 빌드에 RevenueCat 공개 SDK 키(`EXPO_PUBLIC_REVENUECAT_IOS_KEY`·`EXPO_PUBLIC_REVENUECAT_ANDROID_KEY`)가 없으면 SDK 를 열지 않고 구매 버튼이 눌리지 않는다.

### 구매자 연결
RevenueCat app user id = 우리 user id(UUID)다. 앱은 SDK 를 처음 쓸 때 그 id 로 `configure`, 사람이 바뀌면 `logIn`, 로그아웃하면 `logOut` 한다.
같은 스토어 계정의 구매를 다른 우리 계정이 복원하면 누구에게 줄지는 RevenueCat 프로젝트의 복원 규칙(기본: 새 계정으로 옮김)이 정하고, 옮겨지면
TRANSFER 웹훅으로 양쪽을 다시 읽는다(옛 계정은 expired).

### 동기화 API
`POST /v2/billing/store/sync`(로그인 필요, 앱 헤더·동의 게이트 안, 본문 없음) → `GET /v2/billing/me` 와 같은 모양. 앱은 구매·복원 뒤(네트워크·5xx 는
재시도, 결제 직후 아직 Pro 가 아니면 잠깐 뒤 다시) 부르고 응답의 `pro` 로만 화면을 바꾼다. 서버는 RevenueCat `GET /v1/subscribers/{user id}`(비밀 키)로
entitlement 를 읽어 사람당 한 줄을 덮어쓴다 — 여러 번 불러도 결과가 같다(멱등). 동기화와 웹훅이 겹치면 더 늦게 읽기 시작한 상태가 남는다.
늦게 끝난 옛 읽기는 쓰지 않고, 응답은 적혀 있는 상태를 싣는다(`billing_subscriptions.store_read_at`).
- 404 `billing_unavailable`(앱 결제 꺼짐), 403 `billing_member_required`, 409 `already_subscribed`(토스 구독이 active·canceled 인데 스토어 구독도 유효 — 토스 줄은 그대로. past_due 면 스토어 구독으로 바뀐다),
  503 `store_unavailable`(RevenueCat 꺼짐·키 거부), 502 `store_upstream_error`(RevenueCat 조회 실패 — 앱이 다시 시도), 429.

### 상태와 Pro 판정
- 출처(provider)는 RevenueCat store 로 정한다: `app_store` → apple, `play_store` → google. 그 밖(프로모션·웹 등)이나 우리 상품이 아니면 스토어 구독으로 보지 않는다.
- 샌드박스 구매(`is_sandbox`)는 `BILLING_REVENUECAT_ALLOW_SANDBOX=true` 인 서버(dev)에서만 Pro 를 연다. 운영은 무시한다.
- 기간 끝(`current_period_end`)은 RevenueCat expires_date. 기간 안: 자동 갱신 끔(`unsubscribe_detected_at`) → `canceled`(기간 끝까지 Pro), 아니면 `active`
  (결제 문제가 있어도 기간 안이면 active). 기간 지남: 결제 유예(`grace_period_expires_date`) 안 → `active`(유예 끝까지), 결제 문제(`billing_issues_detected_at`)
  → `past_due`(Pro 아님), 그 밖 → `expired`. 이번 기간 시작 뒤에 알아챈 환불(`refunded_at`)은 바로 `expired`.
- RevenueCat 에 entitlement 가 없으면(산 적 없음·다른 계정으로 옮겨짐) 남아 있는 스토어 줄을 `expired` 로 끝낸다. 끝난 옛 구매만 있으면 새 줄을 만들지 않는다.
- 스토어 구독은 `active` 여도 기간(+갱신 알림 여유 6시간)이 지나면 Pro 가 아니다 — 웹훅을 못 받아도 영구 Pro 로 남지 않는다.
  `canceled` 는 기간 끝까지만. 토스 active·past_due 는 기간과 상관없이 Pro 다(위 「개정: 결제 출처별 구독」의 Pro 판정).
- 스토어 구독은 서버에서 해지·재시도하지 않는다(409 `managed_by_store`). 스케줄러는 `toss` 줄만 집는다. 탈퇴한(활성 아닌) 사람의 줄은 쓰지 않는다.
- `store_transaction_id` 는 마지막으로 본 스토어 거래 ID 기록일 뿐 유일하지 않다.
- 해지 예약(자동 갱신 끔)은 서버가 RevenueCat 을 다시 읽을 때만 `canceled`·`canceled_at`(= `unsubscribe_detected_at`)으로 기록되고, 다시 구독하면
  `active`·`canceled_at` 비움으로 돌아온다. 서버는 알림을 기다리기만 하지 않는다 — 앱이 시작할 때·앞으로 돌아올 때·설정/구독 관리 화면에 들어올 때
  스토어 구독(apple·google)이 `active`·`canceled`·`past_due` 이면 `POST /v2/billing/store/sync` 를 한 번 부탁한다(화면 쪽은 30초 안에 한 번). (SOMA-851)
- 앱 화면: 설정 「ACTTUB Pro」 줄과 구독 관리 상자는 상태를 받는 동안 이전 값을 확정처럼 보이지 않고 「구독 정보를 불러오는 중이에요」를 보인다.
  `canceled` 이면 설정은 「{날짜}까지 이용 · 해지 예정」, 구독 관리는 「{날짜}까지 Pro · 자동결제 해지됨」. 토스 줄은 동기화하지 않는다.

### 웹훅 (RevenueCat 서버 호출 — 앱 헤더·토큰·동의 게이트 밖)
- `POST /v2/billing/store-notify/revenuecat` — RevenueCat 대시보드 웹훅. `Authorization` 헤더 전체가 `REVENUECAT_WEBHOOK_AUTH` 와 같아야 한다(SHA-256 뒤 상수
  시간 비교). 비어 있거나 다르면 본문을 풀기 전에 401. 운영 웹훅은 Production 만, dev 웹훅은 Sandbox 만 받도록 대시보드에서 나눈다.
- 본문의 상태 값은 믿지 않는다. `event` 의 `app_user_id`·`original_app_user_id`·`aliases`·`transferred_from`·`transferred_to` 중 UUID 꼴인 우리 사람(최대 10명)을
  골라 각자 RevenueCat 을 다시 읽어 위 규칙으로 덮어쓴다. 그래서 같은 이벤트가 여러 번 오거나 순서가 바뀌어도 결과가 같다(멱등). `TEST`·익명 ID·기능
  꺼짐은 무시하고 200. 본문 꼴이 틀리면 400 `invalid_notification`, RevenueCat 조회 실패는 502·503 으로 돌려 RevenueCat 이 다시 보내게 한다.

### 설정
서버 환경 변수(`BILLING_REVENUECAT_*`·`REVENUECAT_*`)와 기본값은 위 「설정」과 같은 곳이 정본이다. 앱 빌드에는 RevenueCat 공개 SDK 키
(`EXPO_PUBLIC_REVENUECAT_IOS_KEY`·`EXPO_PUBLIC_REVENUECAT_ANDROID_KEY`)를 넣는다. RevenueCat SDK 는 네이티브 모듈이라 Expo Go 가 아니라
개발 빌드·스토어 빌드에서만 실제 결제가 된다.

### 앱의 복구
서버 동기화 전에 앱이 꺼졌거나 네트워크가 끊겨 결제는 됐는데 Pro 가 안 켜진 구매는, 앱을 켜거나 앞으로 가져올 때(30초 간격) 서버가 앱 결제를 열었고 아직
Pro 가 아닌 사람에 한해 RevenueCat SDK 를 그 사람으로 열고(SDK 가 남은 거래를 올린다), 고객 정보에 활성 `pro` entitlement 가 있으면 서버 동기화를 부른다.
갱신·만료·환불은 웹훅이 반영한다.

## 개정: 웹 연 구독 (SOMA-1068)

웹(토스)에서도 연 구독(32,500원, 부가세 포함)을 판다. 두 스위치 모두 기본 꺼짐이고,
꺼져 있으면 월 구독만 있을 때의 동작·화면·문구와 같다.

- 스위치: 서버 `BILLING_WEB_YEARLY_ENABLED`(기본 false, `BILLING_WEB_ENABLED` 가 열려 있어야 의미가 있다), 웹 빌드
  `NEXT_PUBLIC_BILLING_WEB_YEARLY_ENABLED`(기본 false, `NEXT_PUBLIC_BILLING_WEB_ENABLED` 처럼 Dockerfile build-arg·deploy.yml 로 넣는다).
  환경별 값은 서버 스위치는 서버 `.env`, 웹 빌드 스위치는 `.github/workflows/deploy.yml`이 정한다(웹 빌드 스위치는 dev만 켠다).
- 요금제: `monthly` 3,900원·주문명 「ACTTUB Pro 월 구독」·기간 1개월, `yearly` 32,500원·「ACTTUB Pro 연 구독」·기간 결제일부터 1년(한국 시간 같은 날,
  2월 29일 → 다음 해 2월 28일).
- 결제 창: `POST /v2/billing/checkout` 의 `plan`(생략하면 monthly). 모르는 값은 422 `invalid_plan`, 서버 스위치가 꺼져 있는데 `yearly` 면 목적과
  상관없이 422 `plan_unavailable` 이고 창을 만들지 않는다. 창(`billing_checkouts.plan`)에 고른 요금제를 적고, 창을 연 뒤 스위치가 꺼졌으면 콜백은
  카드를 등록하지 않고 `failed` 로 돌려보낸다. 요금제는 새 구독(subscribe)에만 쓰고 카드 바꾸기는 지금 구독의 요금제 그대로다. 창 화면의
  금액도 이 요금제의 것이다(월 3,900원·연 32,500원).
- 첫 결제 직전에 구독 줄(아직 expired)에 요금제와 그 금액을 적는다(`billing_subscriptions.plan`·`amount`). 이용 중인 구독의 요금제는 바꾸지 않는다
  (월 ↔ 연 전환 없음).
- 자동결제·재시도·결과 모름 재확인은 그 구독의 요금제 주문명·장부 금액·기간으로 청구·연장한다. 이미 연 구독인 사람은 서버 스위치를 꺼도
  계속 갱신되고 해지하면 그 1년 기간 끝까지 Pro 다. 기존 줄은 V92 에서 monthly 다(스토어 연 구독 줄만 yearly 로 맞춘다).
- 스토어 줄의 `plan` 은 상품 ID 로 정한다(`acttub_pro_yearly` → yearly). ops 구독 화면(`/v2/admin/subscribers`)의 `plan` 은 토스 줄이면 장부의
  `plan`, 스토어 줄이면 상품 ID 를 따른다.
- 구독 메일: 상품명이 요금제 주문명이고, 자동결제 안내가 연 구독이면 「매년 결제일에」, 월 구독이면 지금처럼 「매달 결제일에」다. 제목의 금액도
  결제 금액(32,500원)이다.
- 환불: 운영자가 약관 제14조 제1항·제2항대로 환불액을 계산해 토스 관리자에서 환불한다. 서버에는 환불액 계산도 환불 API 도 없다.
- 웹 카드 바꾸기: 내 계정 구독 칸은 웹(toss) 구독이 active·past_due 일 때 「카드 바꾸기」를 보인다. 돌아오는 곳은 첫 결제와 같은
  `/pricing/result`이고, 어느 쪽으로 창을 열었는지는 그 브라우저가 기억해 문구를 가른다. 창을 닫고 돌아오면(canceled) 내 계정으로 보낸다.
- 웹 화면: 빌드 스위치가 켜졌을 때만 `/pricing` Pro 카드에 월/연 선택(월 3,900원 / 연 32,500원)이 보이고 고른 요금제로 결제 창을 연다. 내 계정 구독
  칸과 결제 결과 화면은 `GET /v2/billing/me` 의 `plan`·`amount` 로 월/연과 금액을 보인다.
- 약관: 이용약관 v2·v3 는 「웹 결제는 월 구독만」이라 웹 연 구독은 이용약관 v4 로 연다(11-29 결정, 가격 그대로). v4 는 제9조 제2항(웹·앱 모두
  월·연), 제2조 제8호(연 결제주기 끝: 다음 해 같은 날, 없으면 그 달 말일), 제14조 제1항·제2항(웹 연 구독도 웹 환불 기준 그대로, 하루 이용료는
  결제주기 전체 일수로 — 연 365일, 2월 29일이 들어 있으면 366일)을 고쳤고 `/refund` 의 연 구독 빌드 문구와 같다. 새 가입자는 배포(발행) 즉시
  v4 에 동의하고, 기존 회원은 manifest `reconsentFrom` 2026-12-28 0시(KST, v3 와 같은 날)부터 한 번 재동의한다 — v4 때문에 팝업이 하나 더
  뜨지 않는다. 유료 약관 변경이라 **시행 7일 전 공지**가 필요하다(제3조 제2항, 이용자에게 불리하지 않은 변경. 법률 검토 아님). 운영에서 켜는
  순서: v4 배포 → 공지 → 서버 `.env` 의 `BILLING_WEB_YEARLY_ENABLED=true` 와 `.github/workflows/deploy.yml` 운영 웹 빌드의
  `NEXT_PUBLIC_BILLING_WEB_YEARLY_ENABLED=true`. 기존 회원은 2026-12-28 전에는 v2·v3 아래 있으므로, 공지 7일이 지나기 전에는 켜지 않는다.
  결제 API 는 약관 판을 보지 않는다 — 동의 게이트(현재 판 결정 여부)만 있다.
  토스 계약 변경 경위는 팀 위키 `decisions/billing-background`에 있다.
