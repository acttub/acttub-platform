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

> **지운 번호.** §2와 [§1](#1-지켜야-하는-것)의 (3)·(5)는 비워 두고 다시 쓰지 않는다. 코드·테스트 주석이 번호로 인용하는
> 절은 `.github/scripts/doc-refs.py`가 제목과 맞춘다. 버킷(§2)은 `posthog.ts`의 `to*Bucket`, 주소 씻기((3))는
> `sentry-shared.ts`의 `scrubUrl`, 키 하나가 스위치라는 것((5))은 `posthog.ts`의 `startPostHog` 주석이 말한다.

---

## 1. 지켜야 하는 것

`ga.ts` 첫 주석의 원칙이 PostHog에도 **그대로** 적용된다. 하나라도 풀면 개인정보처리방침과 어긋난다.

### (1) GA4·PostHog는 동의 전에는 아무것도 저장하지 않는다

GA4는 `consent: denied` 상태에서 쿠키 없이 히트를 보내지만, **PostHog는 동의 전에는 초기화 자체를 하지 않는다.** 조건은 GA4와 동일하고 하나뿐이다(SOMA-528 결정 I-6, `src/features/consent/analytics-consent.ts`).

> **단일 기준은 서버다.** 이 브라우저에 게스트 토큰이 있고, `GET /v2/consents/entry`의 `privacy` 종류 행이 `current_decision === "granted"`일 때만 켠다.

### (2) autocapture와 화면 녹화가 켜져 있고, 입력값을 가리지 않는다

옵션은 [posthog.ts](src/lib/analytics/posthog.ts)의 `posthog.init` 호출이 정본이다.

**2026-08-11 최우영 결정으로 자동 수집과 화면 녹화를 전부 켰고, 입력값 마스킹은 일부러 껐다.** 비밀번호 칸만 SDK가
가린다. 그래서 아래가 PostHog로 나간다 — 방침이 이걸 전부 고지해야 하고, 이 목록이 곧 방침 6항의 수집 항목이다:

- **전체 주소** — 페이지뷰가 `location.href`를 쿼리까지 통째로 싣는다.
- **클릭한 요소의 텍스트** — 사용자가 직접 쓴 글이 눌린 요소에 보이면 그 글도 들어간다.
- **화면 녹화** — 화면에 보이는 것과 **입력 중인 값**이 전부 들어간다.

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

이 브라우저의 게스트 id만 쓴다. 이메일·표시 이름·소셜 sub는 넣지 않는다.

### (7) 이벤트 속성은 화이트리스트다

**절대 싣지 않는 값** — 한 번 나가면 되돌릴 수 없다:

연습 세션 UUID · 업로드 intent id · 파일명 · 장면 3칸 텍스트(situation/character/goal) · 막힘 상세 텍스트 · 대화 입력과 응답 본문 · 노트 본문과 제목 · 표시 이름 · 이메일 · 입시 검색어 원문 · 원본 영상 길이(ms)와 파일 크기(byte)

예외는 하나다. `practice_upload_profiled`(SOMA-381)는 압축·업로드 구간을 줄이려고 재는 이벤트라 원래 값(ms·byte)을 싣는다.
이유는 `posthog.ts`의 `trackPracticeUploadProfiled` 주석에 있다. 이 밖의 이벤트에 원래 값을 더하지 않는다.

---

## 3. 이벤트 사전

웹의 연습·리딩 주소는 2026-11-19부터 앱 설치 안내로 가므로(SOMA-1087) A·B의 연습 이벤트는 지금 웹에서 거의 나오지 않는다.

이벤트를 더 늘리기 전에 **아래 이벤트로 답이 나오는지 먼저 본다.**

### A. 연습 퍼널 — "어디서 나가나"

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `practice_prep_opened` | prep 모드 진입 | `entry`: `new` \| `reset` |
| `practice_video_selected` | 파일 선택 완료 | `size_bucket`, `is_reselect` |
| `practice_scene_skipped` | 시작할 때 장면 세 칸이 모두 비어 있음 | 없음 |
| `practice_blockage_submitted` | 도움을 실제로 고른 채 시작 | `kind`, `sub_branch`, `has_detail` |
| `practice_upload_failed` | 업로드·세션 생성 실패 | `stage`: `preflight`\|`intent`\|`put`\|`complete`\|`session_create`, `reason_code` |
| `practice_session_created` | 회차 생성 성공 | `duration_bucket`, `kind`, `sub_branch`, `scene_skipped` |
| `practice_analysis_settled` | 분석 종료 | `result`: `analyzed`\|`failed`, `error_code`, `wait_bucket` |
| `practice_upload_profiled` | 업로드 마무리 | `compress_ms`, `upload_ms`, `original_bytes`, `uploaded_bytes`, `was_compressed`, `webcodecs_supported`, `video_duration_ms`(원래 값, §1(7) 예외) |

`practice_blockage_submitted`는 도움 갈래를 실제로 고른 사람만 세며, 자동으로 채우는 `그 외` 기본값은 포함하지 않는다. 업로드는 준비 화면의 시작 버튼을 누른 뒤 바로 시작하고, 실패는 같은 진행 자리에서 안내한다.

`error_code`는 회차 응답의 `job.failure_reason`을 웹이 옮긴 값(값 목록은 `posthog.ts`의 `AnalysisErrorCode`)을 그대로 싣는다. 지금 화면은 이 값을 전혀 쓰지 않는다.

`reason_code`는 HTTP status 숫자 또는 `network`·`aborted` 같은 고정 문자열만. **에러 메시지 원문을 넣지 않는다** — 서버 메시지에 무엇이 실려 올지 보장할 수 없다.

`stage`의 `session_create`는 업로드가 **전부 끝난 뒤** 세션 생성에서 터진 실패다. `UploadError`가 아니라서 단계를 스스로 알리지 못하므로 `begin()`이 표시를 남긴다. 이걸 `preflight`와 한 칸에 묶으면 "영상이 문제였다"와 "서버가 거절했다"가 섞인다 — 후자는 실사용자 4명이 이탈했던 자리다(`a0a09bb1`에서 지운 `sessions.ts`의 `fillBlankScene` 주석).

`practice_video_selected`에 영상 길이를 싣지 않는 이유: 파일을 고른 순간에는 브라우저가 메타데이터를 아직 읽지 않아 **항상 `unknown`**이 된다. 늘 unknown인 속성은 진짜 미상과 구분되지 않아 없느니만 못하다. 길이는 `practice_session_created`에서 확정값으로 본다.

### B. 질문 대화 — "대화가 실제로 굴러가나"

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `practice_dialogue_started` | 첫 질문 도착 | `with_evidence`, `kind`, `sub_branch` |
| `practice_dialogue_start_failed` | 코치 연결 실패 | `restart` |
| `practice_dialogue_turn_sent` | 배우가 답 전송 | `turn_index`, `answer_length_bucket` |
| `practice_dialogue_turn_failed` | 답장 실패 | `turn_index` |
| `practice_dialogue_completed` | `status === "complete"` 수신 | `turn_count`, `report_type`, `ended_by` |
| `practice_result_viewed` | 노트 본문 표시 | `report_type`, `turn_count`, `source` |

`with_evidence`는 분석 성공 여부다 — 분석이 실패해도 "그냥 시작"으로 대화에 들어갈 수 있고, 그 두 갈래의 완주율이 같은지는 지금 알 방법이 없다.

`turn_count`는 **실측이 유일한 진실**이다. 코치 응답 상한([practice.coach 「규칙·제약」](../../docs/specs/practice/coach.md#규칙제약))은 마지막 자리일 뿐이고, 배우가 먼저 끝내거나 코치가 먼저 마무리하면 더 일찍 닫히므로 실제 턴 수는 세션마다 다르다.

`report_type`의 `blocked`는 대화를 시작했지만 노트를 만들 근거가 부족한 경우다.
판정은
[ReportEngine](../api/modules/coaching/src/main/java/com/acttub/actingapi/coaching/report/app/ReportEngine.java)의
`buildReportInput`이 모델 입력을 만들지 못할 때(`generateReport`가 `blockedReport`를 낼 때)다.

`practice_dialogue_turn_failed`는 `workspace-app.tsx:send`의 답장 실패 catch에서 발생한다.
화면에는 연결 실패 안내 말풍선이 표시되므로, 이 이벤트로 답장 실패를 대화 내용과 구분해 센다.

`ended_by`: `coach`(모델이 complete) \| `actor_closing`(배우의 종료 표현).

`actor_closing`은 프론트의 `workspace-app.tsx:isActorClosing`이 추정한다. 응답에 종료 사유가
없어 백엔드 [ClosingIntent](../api/modules/coaching/src/main/java/com/acttub/actingapi/coaching/coach/domain/ClosingIntent.java)의
`isClosing`과 별도로 판정하므로, 백엔드 규칙이 바뀌면 둘을 대조한다. `ended_by`는 참고값이며,
`turn_count`·`report_type`은 서버 응답에서 직접 온다.

### C. 이탈과 재방문 — "다시 오나"

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `practice_abandoned` | preparing·chat 상태로 화면 이탈 | `mode`, `turn_count`, `pct_bucket` |
| `practice_history_opened` | 좌측 레일에서 지난 연습 열기 | `status`, `has_note`, `age_days_bucket` |
| `exit_review_opened` | 후기 창 열림 | `trigger`: `x`\|`leave`\|`back`, `mode` |
| `exit_review_submitted` | 후기 제출 | `trigger` |

`practice_history_opened`의 `age_days_bucket`이 리텐션의 실질 지표다 — PostHog의 리텐션 차트가 "재방문"을 세는 것과 별개로, **지난 연습을 실제로 다시 열어보는지**가 이 제품에서 값이 있는 행동이다.

### D. 동의 — "들어오다 막히나"

| 이벤트 | 언제 | 속성 |
| --- | --- | --- |
| `consent_submitted` | 게스트의 기능별 동의 시트 제출 | `result`: `ok`\|`partial_fail` |

⚠️ **`consent_submitted`의 `ok`는 계측이 켜진 직후의 첫 이벤트다.** 그 전의 이벤트와 저장에 실패한 첫 시트의
`partial_fail`은 남지 않는다. §1(1)의 결과이지 버그가 아니다 — 소급 전송하지 않는다.

### E. 화면 — "무엇을 쓰나"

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
