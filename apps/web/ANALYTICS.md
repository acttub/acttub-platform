# 웹 계측 (Cloudflare · GA4 · PostHog)

세 도구를 **역할을 나눠** 쓴다. 하나로 합치지 않는다.

| 도구 | 답하는 질문 | 코드 |
| --- | --- | --- |
| **Cloudflare Web Analytics** | 랜딩 대비 다운로드 배지를 얼마나 눌렀나 | 프록시 자동 비컨과 `/go/<os>/<surface>` |
| **GA4** | 어느 채널·캠페인이 방문과 가입을 만들었나 | `src/lib/analytics/ga.ts` |
| **PostHog** | 들어온 사람이 제품 안에서 무엇을 하고 어디서 멈추나 | `src/lib/analytics/posthog.ts` |

GA4는 유입용 서브프로젝트 6개(voice·acti·stage·mono·pick·link)가 같은 측정 ID를 공유하므로 **빼지 않는다.** PostHog로 대체하려 들면 채널 귀속이 깨진다.

다운로드 배지는 `/go/<os>/<surface>`를 거쳐 스토어로 간다. **배지 클릭 수와 랜딩 대비 비율은 Cloudflare의 이 경로
집계로 본다.** 경로별 페이지로드만 세며, 아래 GA4·PostHog의 동의 게이트와 별개다.

### 다운로드와 가입의 유입

스토어 링크에 싣는 UTM과 App Store 캠페인 이름의 규칙은 [store-links.ts](src/lib/app-download/store-links.ts)가 정본이다. GA4에는 설치
버튼을 누를 때 `app_download_click`(`surface`, `store`: `app_store`|`google_play`|`auto`)을 보낸다.

### 웹 가입자의 최초 UTM

웹에서 가입한 사람이 어느 광고로 왔는지는 가입 요청(`POST /v2/auth/signup`)의 `utm`에 함께 실어 서버가 계정과 한 번에
저장한다(`lib/analytics/signup-utm.ts`, 서버 규칙은 [account.login](../../docs/specs/account/login.md)). ops의 웹 유입별 가입이
이 값을 읽는다.

- 이 문서가 처음 열린 주소의 `utm_source`·`utm_medium`·`utm_campaign`·`utm_content`·`utm_term`만 읽는다. 값 검증은 스토어 링크와
  같다. 사이트 안에서 옮겨 다닌 주소는 처음 값을 덮지 않는다.
- `utm_source`가 없으면 아무것도 싣지 않는다. 표시 없는 방문을 직접 방문이나 광고 아님으로 단정하지 않으며,
  referrer·`fbclid`·`gclid`로 보충하지 않는다.
- 가입할 때까지 메모리에만 둔다. 네이버 로그인은 사이트를 나갔다 새 문서로 돌아오므로, 나가기 직전에 이 탭의
  sessionStorage에 두고 돌아오면 바로 지운다. 가입하지 않은 사람의 값은 서버로 가지 않는다.
- 사이트 안의 이동은 문서를 새로 열지 않아야 값이 남는다. 가입으로 이어지는 길에 `window.location`이나 `<a>`를 쓰지 않는다.

> **지운 번호.** §2와 [§1](#1-지켜야-하는-것)의 (3)·(5)는 비워 두고 다시 쓰지 않는다. 코드·테스트 주석이 번호로 인용하는
> 절은 `.github/scripts/doc-refs.py`가 제목과 맞춘다. 주소 씻기((3))는 `posthog.ts`의 `cleanEvent`, 키 하나가 스위치라는 것((5))은 `posthog.ts`의 `startPostHog` 주석이 말한다.

---

## 1. 지켜야 하는 것

`ga.ts` 첫 주석의 원칙이 PostHog에도 **그대로** 적용된다. 하나라도 풀면 개인정보처리방침과 어긋난다.

### (1) GA4·PostHog는 동의 전에는 아무것도 저장하지 않는다

GA4는 `consent: denied` 상태에서 쿠키 없이 히트를 보내지만, **PostHog는 동의 전에는 SDK 코드를 내려받지도, 초기화하지도 않는다.** 조건은 GA4와 동일하고 하나뿐이다(SOMA-528 결정 I-6, `src/features/consent/analytics-consent.ts`).

> **단일 기준은 서버다.** 이 브라우저에 로그인한 회원(또는 예전에 만든 게스트)의 토큰이 있고, `GET /v2/consents/entry`의 `privacy` 종류 행이 `current_decision === "granted"`일 때만 켠다.

### (2) autocapture와 화면 녹화가 켜져 있고, 입력값을 가리지 않는다

옵션은 [posthog.ts](src/lib/analytics/posthog.ts)의 `posthog.init` 호출이 정본이다.

**2026-08-11 최우영 결정으로 자동 수집과 화면 녹화를 전부 켰고, 입력값 마스킹은 일부러 껐다.** 비밀번호 칸만 SDK가
가린다. 그래서 아래가 PostHog로 나간다 — 방침이 이걸 전부 고지해야 하고, 이 목록이 곧 방침 6항의 수집 항목이다:

- **화면 주소** — 유입 값(`utm_*` 등) 말고는 쿼리를 떼고, 경로의 식별자와 공개 포트폴리오의 이름을 가린 것.
- **클릭한 요소의 텍스트** — 단추와 링크에 적힌 글이 그대로 들어간다.
- **화면 녹화** — 내 계정·결제 결과처럼 로그인한 화면과 **입력 중인 값**이 전부 들어간다.

수동으로 쏘는 이벤트는 그대로 §1(7)의 화이트리스트를 지킨다. 자동 수집을 켰다고 **우리가 만드는 payload까지 느슨해지지는 않는다** — 두 경로는 별개다.
Amplitude 때와의 비교는 팀 위키 `research/2026-08-11-web-analytics-history`에 있다.

#### 번들러 변경 검증

녹화 코드는 우리 번들에 들어가지 않는다. SDK가 녹화를 시작할 때 레코더 스크립트
(2026-10-11 운영 프로젝트에서 받은 것은 `https://us-assets.i.posthog.com/static/1.434.14/posthog-recorder.js`, 이름은 원격 설정이 정한다)를
따로 받는다(posthog-js `external-scripts-loader.js`·`request-router.js`). 그래서 번들러를 바꿀 때 볼 것은
"번들러가 녹화 청크를 깨뜨리는가"가 아니라 "SDK 번들이 레코더를 받아 실행하고 업로드하는가"다.

[package.json](package.json)의 `build`는 webpack(`--webpack`)을 쓴다. 그 이유가 된 Amplitude 때의 Turbopack 사건은
팀 위키 `research/2026-08-11-web-analytics-history`에 있다. 번들러를 바꾸면 아래 런타임 검증을 다시 한다. 빌드 성공과 이벤트 수신만으로는
녹화가 도는지 알 수 없다.

**완료 기준:** 변경한 번들러의 배포 빌드를 현재 판에 동의한 게스트·계측 키가 갖춰진 환경에서
실행했다. PostHog 프로젝트 설정에서 Session replay가 켜져 있는지 확인하고, 레코더 스크립트(`posthog-recorder.js`)
로드 성공과 `/s/` 업로드 성공을 네트워크 탭에서 확인했다. 콘솔 오류와 검증 환경을 함께 기록한다.

#### ⚠️ 녹화를 켜는 곳은 코드가 아니라 프로젝트 설정이다

SDK는 기동할 때 원격 설정(`https://us-assets.i.posthog.com/array/<key>/config`)을 받아 녹화 여부를 정한다.
**PostHog 프로젝트 설정의 Session replay 켜짐·샘플 비율이 실제 적용값이다.** 녹화가 안 보이면 코드를
고치기 전에 프로젝트 설정을 먼저 본다. 원격 설정을 못 받으면 녹화는 시작하지 않는다.

### (4) 환경은 호스트가 아니라 키로 나눈다

PostHog 프로젝트는 dev와 운영 둘로 나눈다. 키는 GitHub Actions의 Repository 변수가 아니라 **Environment 변수**
`POSTHOG_KEY_WEB`(dev·prod 각각)에 두고, `deploy.yml`이 빌드 때 `NEXT_PUBLIC_POSTHOG_KEY`로 넣는다. 프로젝트를 하나만 쓸 수
있으면 dev의 변수를 비워 dev 계측을 끈다. 개발자 PC 호스트만 예외로 막는다(`posthog.ts`의 `isPostHogHost`).

### (6) `user_id`는 백엔드 내부 식별자만

서버가 준 계정 id만 쓴다. 이메일·표시 이름·소셜 sub는 넣지 않는다.

### (7) 이벤트 속성은 화이트리스트다

**절대 싣지 않는 값** — 한 번 나가면 되돌릴 수 없다:

연습 세션 UUID · 업로드 intent id · 파일명 · 장면 3칸 텍스트(situation/character/goal) · 막힘 상세 텍스트 · 대화 입력과 응답 본문 · 노트 본문과 제목 · 표시 이름 · 이메일 · 입시 검색어 원문 · 원본 영상 길이(ms)와 파일 크기(byte)

숫자를 실어야 하면 구간으로 뭉갠다. 원래 밀리초와 바이트는 특정 연습을 짚어내는 지문이 된다.

---

## 3. 이벤트 사전

웹의 연습·리딩 기능은 없앴다. 옛 주소는 앱 설치 안내로 가고, 연습 이벤트도 함께 지웠다. 연습 안의 계측은 앱이 맡는다.

이벤트를 더 늘리기 전에 **아래 이벤트로 답이 나오는지 먼저 본다.**

### A. 동의 — "들어오다 막히나"

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `consent_submitted` | 게스트의 기능별 동의 시트 제출 | `result`: `ok`\|`partial_fail` |

⚠️ **`consent_submitted`의 `ok`는 계측이 켜진 직후의 첫 이벤트다.** 그 전의 이벤트와 저장에 실패한 첫 시트의
`partial_fail`은 남지 않는다. §1(1)의 결과이지 버그가 아니다 — 소급 전송하지 않는다.

### B. 화면 — "무엇을 쓰나"

게시글 공유 주소(`/post/<id>`)에서는 계측 동의 조회와 화면 이벤트를 건너뛴다. 스토어 이동 경로의 자리는
`post_share`로 구분한다. 참여작 공유는 기존 `entry_share`를 유지한다.

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `screen_viewed` | 라우트 변경 | `path` (`scrubUrl` 통과) |

`path`는 경로만 남고 UUID는 `<id>`로 치환된다. GA4의 `page_view`와 중복이지만, PostHog에서 퍼널·리텐션의 시작점으로 쓰려면 같은 프로젝트 안에 있어야 한다.

---

## 4. 늘릴 때

호출은 전부 `src/lib/analytics/posthog.ts` 안의 래퍼 함수로만 한다 — `ga.ts`의 "이 파일 밖에서 `gtag`를 직접 부르지 않는다"와 같은 규칙이다. 그래야 속성 화이트리스트를 한 곳에서 강제할 수 있고, 금지 키가 payload에 없다는 테스트도 한 곳만 보면 된다.

---

## 5. 운영

### 켜는 순서 — 틀리면 되돌릴 수 없다

**방침 발행이 먼저, 키 주입이 나중이다.** 순서와 그것을 막는 배포 가드([`deploy/consent-gate.sh`](../../deploy/consent-gate.sh)), 발행 절차는 [consent-docs 「계측 키와 고지의 순서」](../api/src/main/resources/consent-docs/README.md#계측-키와-고지의-순서)가 정본이다. 키가 비어 있으면 가드는 그냥 통과한다. 계측이 꺼진 번들이 나갈 뿐이라 안전한 상태다.

웹은 판 번호를 들지 않고 서버가 답한 현재 판의 결정만 보므로(§1(1)), 웹과 api의 배포 순서가 어긋나도 현재 판에 동의하지 않은 동안에는 꺼져 있을 뿐이다.

PostHog 한도, 세션의 뜻, Amplitude 때의 규모 계산은 팀 위키 `research/2026-08-11-web-analytics-history`에 있다.
