# 아키텍처

각 앱의 폴더 배치와 api 층 규칙의 정본이고, 데이터가 지나는 길을 한 번에 보는 지도다. 앱 안의 규칙은 각 앱의
CLAUDE.md, 기능 행동은 [스펙](specs/README.md), API·DB 구현은 [CONTRACT](../apps/api/CONTRACT.md)가 정본이라
여기서는 링크만 건다. 폴더 안의 실제 목록은 트리가 정본이다.

## 디렉토리 구조

```
apps/
├── web/                  Next.js 화면 (pnpm 워크스페이스)
│   └── src/
│       ├── app/          라우트
│       ├── features/     화면 단위 기능 (account·auth·billing·blog …)
│       └── lib/          공용 계층 — api/v2(백엔드 클라이언트)·react(useResource)·auth·analytics …
├── api/                  Spring Boot 백엔드, dev·운영 공용 (Gradle, 모듈은 아래 「api 층 규칙」)
│   ├── modules/<모듈>/src/main/java/com/acttub/actingapi/
│   │   ├── <모듈>/       도메인 모듈의 비즈니스 기능 — 기능마다 필요한 층만(account/auth, coaching/coach …)
│   │   ├── platform/     배관(platform 모듈) — security·persistence·ledger·observability …
│   │   └── integration/  외부 연동(integration 모듈) — ai(AI 관문)·llm(OpenAI)·observation(Gemini)·storage(Cloudflare R2, S3 API)·media(ffmpeg)·oidc …
│   └── src/              실행 모듈 — 메인 클래스, 모든 도메인을 아는 클래스(openapi·operation), 기동 웜업(warmup), 리소스, 시험
├── mobile/               Expo 앱 (npm/EAS, 워크스페이스 밖)
│   ├── app/              expo-router 라우트
│   ├── components/
│   └── lib/              api·auth·기능별 상태 모듈
├── ops/                  운영 대시보드 (Astro, pnpm 워크스페이스)
└── pron/                 리딩 발음 채점 실험 서비스 (파이썬, compose `pron` 프로필로 dev·운영에 뜸)
packages/                 두 번째 사용처가 생길 때만 채운다
deploy/                   홈서버 배포 스크립트·모니터링 설정
docs/                     PRD·ARCHITECTURE·ADR·BRANCHING-STRATEGY, specs/(기능 스펙), deploy/, agents/
```

## 패턴

- **web** — Next.js가 화면을 내고 API는 프록시만 한다 → [apps/web/CLAUDE.md](../apps/web/CLAUDE.md) 「서버 경계」.
- **api** — 기능별 헥사고날 구조이고, 기능을 묶은 도메인 사이 화살표는 한 방향이다 → 아래 「api 층 규칙」.
- **mobile** — expo-router 파일 라우팅이다 → [apps/mobile/CLAUDE.md](../apps/mobile/CLAUDE.md).

### api 층 규칙

기능(도메인 모듈 아래 `<모듈>/<이름>`)마다 넣을 것이 실재하는 층만 둔다. 어느 기능이 어느 층을 갖는지와 아래 규칙은
ArchUnit 테스트 `PackageLayerTest`가 강제한다. 이렇게 정한 이유와 경위는 [ADR-016~020](ADR.md)과 [ADR-041](ADR.md)에 있다.

| 층 | 두는 것 | 모르는 것 |
|---|---|---|
| `domain` | Domain Model(아래 「용어」) | 다른 층 |
| `app` | 서비스와 Port | `adapter`·`schema`, 영속 기술(JPA 등), 어느 묶음의 Schema Entity |
| `adapter` | Port 구현과 입출력(web·db·storage·sched …) | — |
| `schema` | Schema Entity | — |

- 방향은 `adapter → app → domain` 한 방향이고, `schema`는 자기 feature의 `adapter`만 쓴다.
- 기능끼리는 **상대의 `app` 층만** 본다. 쓰는 쪽이 필요한 것을 자기 `app`에 Port로 선언하는 것이 기본이다.
  두 기능이 서로를 소비하면 양쪽 다 Port를 선언할 수 없어 한 방향으로 상대 `app`을 직접 보고, 상대가 알아야
  하는 타입(교환 record·공개 스키마)을 `app`에 둔다. 이 간선의 폭이 늘면 두 기능을 합쳐야 한다는 신호다.
- 기능 여럿이 **도메인** 하나를 이루고, 도메인마다 Gradle 모듈(`apps/api/modules/<모듈>`)이다([ADR-042](ADR.md)). 기능의 도메인은
  그 기능 폴더가 든 모듈이다. 모듈 순서는 [`settings.gradle.kts`](../apps/api/settings.gradle.kts), 모듈이 쓰는 모듈은 각 모듈의
  `build.gradle.kts`에 있고 여기에 옮겨 적지 않는다. 순서는 아래 모듈부터 적고, 모듈은 순서에서 자기보다 앞의 모듈만 쓴다. 그래서
  도메인 사이 화살표는 한 방향이고 돌아오지 않는다. 앞의 도메인이 뒤의 도메인에 무언가를 시켜야 하면 앞의 도메인이 자기 `app`에
  Port를 두고 뒤의 도메인이 구현한다. 뒤의 도메인은 앞의 도메인의 `app`을 바로 본다. 새 기능은 도메인 모듈 하나에 넣는다.
- 모듈은 자기 `build.gradle.kts`에 적은 모듈의 클래스만 보므로, 적지 않은 모듈을 쓰면 컴파일이 실패한다. 상수 하나만 읽어도
  마찬가지다. 순서를 지키는지, 적은 모듈을 실제로 쓰는지, 패키지 하나가 한 모듈에만 있는지는 `DomainBoundaryTest`가 본다.
- `platform`(배관)과 `integration`(외부 연동)도 모듈이다. 배관은 다른 모듈을 쓰지 않고, 외부 연동은 배관만 쓰며, 도메인 모듈은 둘 다
  쓸 수 있다. 모든 도메인을 알아야 하는 클래스(여러 도메인의 Port를 구현하는 `operation`, 문서 전체를 다듬는
  `openapi`)는 실행 모듈에 둔다.
- Port 구현은 제공하는 쪽에 두고 구현 기술을 이름 앞에 단다(`PostgresPracticeRepository`). `Impl` 접미사는
  쓰지 않는다. Port 시그니처에 제공자 패키지의 타입이 보이면 아직 안 끊긴 것이다.
- Port 하나는 한 쪽만 구현한다. Port 안의 질문들이 서로 다른 기능의 데이터를 물으면 답하는 쪽의 소유를 따라 Port를 나눈다
  (예: 사용자 조회와 동의 여부를 가른 `PendingConsentGate`).
- 모듈 사이 순환은 Gradle이 막고, 한 모듈 안의 패키지 사이 순환은 `PackageCycleTest`가 막는다. 공유 타입을 위한
  커널 패키지를 따로 만들지 않고 각자 제 역할의 패키지에 둔다. 한 패키지 안의 클래스 순환은
  `ClassCycleTest`가 모든 패키지에서 막는다. 배포물은 실행 모듈이 만드는 jar 하나다.

### 테이블 주인

DB 테이블마다 주인이 하나다. 주인은 기능(`<모듈>/<이름>`)이거나 배관의 조각(`platform/<이름>`)이거나 실행 모듈의 `operation`이다. 주인만 그 테이블을 SQL·JPQL·Schema
Entity로 읽고 쓴다. 다른 기능이 그 데이터를 쓰려면 위 규칙대로 주인의 `app` 층을 본다.

`TableOwnerTest`가 아래 표를 읽어 main 소스(`apps/api/src/main`과 `apps/api/modules/<모듈>/src/main`)의 SQL 문자열·JPQL·`@Table`과 대조한다. 테이블을 새로 만들면 이 표에도
주인을 적는다. 지금 어긋난 곳은 `apps/api/src/test/resources/`의 두 목록에 있고, 줄 하나는 (파일, 테이블) 하나다.

- `table-owner-write-exceptions.txt`: 주인이 아닌 기능이 그 테이블에 **쓰는** 곳. 쓰기는 주인만 한다([ADR-040](ADR.md)). 이 목록은
  비었고 줄을 더하지 않는다.
- `table-owner-read-only.txt`: 주인이 아닌 기능이 그 테이블을 **읽기만** 하는 곳. 줄을 더하지 않는다. 다른 기능의 테이블 한 행을
  잠그는 조회와 한 기능의 테이블만 읽는 조회는 그 기능의 Port로 옮기며 줄인다. 자기 테이블과 남의 테이블을 한 문장으로 읽어야
  하는 조회와 운영 지표는 남는다.

한 파일이 그 테이블을 쓰기도 하고 읽기도 하면 쓰기 목록의 줄이다. 쓰는 문장을 주인에게 옮기고 읽는 문장만 남으면 그 줄을 읽기
전용 목록으로 옮긴다. 읽기 전용 목록에 새로 생기는 줄은 이렇게 내려온 줄뿐이다. 무엇을 쓰기로 세는지(잠금, 변수로 붙이는 표
이름)와 두 목록의 상한은 `TableOwnerTest`에 있다. 어긋난 곳을 고쳤으면 그 줄과 테스트의 상한을 함께 줄인다.

한 계정의 자료를 여러 기능의 테이블에서 고치는 일(탈퇴, 만 14세 미만 계정 닫기)은 각 기능이 `account/auth/app`의
`AccountErasure`를 구현해 자기 테이블을 고친다. 계정을 닫는 순서는 `AccountErasureSequence`와 `AccountErasureStep`에만 있다.
구현은 트랜잭션을 열지 않는다(`AccountErasureStructureTest`, `AccountErasureRollbackIT`). 테이블마다의 결과와 문장의 순서는
`AccountLifecycleFreezeIT`가 기준 파일(`apps/api/src/test/resources/frozen/account-lifecycle/`)로 고정한다. 테이블을 새로 만들어
사람을 가리키게 하면 그 테스트의 심는 자료에도 더한다. 만 14세 미만 계정 닫기는 탈퇴 순서 뒤에 계정 행을 지우고, 남은 행은 외래 키(`ON DELETE CASCADE`)가 함께 지운다.
그래서 `users`에서 외래 키로 닿는 표의 외래 키는 `ON DELETE CASCADE`나(계정 행보다 오래 남아야 하면) `SET NULL`로 만든다.
외래 키 없이 사람을 가리키는 칸은 주인의 `AccountErasure#eraseWithAccountRow`가 지운다. 빠지면 같은 테스트가 실패한다.

연습 삭제(묶음 하나를 여러 기능의 테이블에서 고치는 일)도 같다. 순서는 `coaching/practice/app`의 `PracticeGroupErasureSequence`와
`PracticeGroupErasureStep`에만 있고, 각 기능이 `PracticeGroupErasurePart`를 구현해 자기 테이블을 고친다. 영상은 video의
`PracticeGroupVideos`, 보관 계정은 auth의 `DeletedPracticeAccount`가 맡는다. 지키는 테스트는 위와 같다.

상태 칸을 바꾸는 문장은 그 상태의 파일 한 곳에 모으고, 허용되는 길은 주인의 `domain`에 표로 둔다. 다른 기능은 주인의 `app`에
있는 전이 Port를 부른다. 조건은 SQL에 그대로 둔다([CONTRACT §5-2](../apps/api/CONTRACT.md)). 모은 상태의 목록과 대조하는 규칙은
`StateTransitionTest`에 있다(회차의 단계, AI 작업의 상태, 계정의 상태, 구독의 상태, 카드 등록 창의 상태).

| 주인 | 테이블 |
|---|---|
| `account/auth` | `users`, `user_identities`, `refresh_tokens`, `user_active_days` |
| `account/profile` | `user_profiles`, `user_profile_directions`, `user_signup_attributions`, `user_discovery_answers`, `user_airbridge_device_lookups` |
| `account/consent` | `consent_documents`, `user_consents` |
| `account/transfer` | `guest_transfer_codes` |
| `account/portfolio` | `portfolios`, `portfolio_credits`, `portfolio_photos` |
| `notification/push` | `push_tokens`, `push_tickets`, `push_opens`, `practice_reminder_sends` |
| `library/video` | `videos`, `video_transcripts`, `upload_intents` |
| `coaching/practice` | `practices`, `practice_deletion_marks`, `deleted_practice_videos`, `practice_migration_entries`, `coaching_rewards` |
| `coaching/analysis` | `analyses`, `summaries`, `transcripts`, `anomalies` |
| `coaching/coach` | `coach_conversations`, `coach_messages`, `coach_notes`, `note_ratings`, `actor_journals` |
| `coaching/memory` | `actor_memories` |
| `coaching/feedback` | `practice_feedback` |
| `reading/reading` | `scripts`, `script_lines`, `script_characters`, `script_imports`, `script_uploads`, `script_cocreations`, `reading_sessions`, `reading_recordings`, `reading_session_ratings`, `reading_recording_retranscripts`, `reading_pronunciation_reports`, `reading_voice_cache`, `reading_voice_usage`, `reading_examples`, `line_memorization` |
| `community/challenge` | `challenges`, `challenge_entries`, `entry_likes`, `entry_comments`, `entry_reports`, `entry_saves`, `entry_ai_reports`, `entry_view_events`, `entry_ranking_snapshots`, `notifications`, `notification_pushes`, `user_blocks` |
| `community/community` | `community_posts`, `community_comments`, `community_post_likes`, `community_post_images`, `community_post_videos`, `community_partner_recruitments`, `community_anonymous_aliases`, `community_reports`, `community_blocks`, `community_categories` |
| `community/message` | `direct_conversations`, `direct_messages` |
| `billing/billing` | `billing_subscriptions`, `billing_checkouts`, `billing_payments`, `billing_pro_grants`, `billing_store_reads` |
| `billing/invite` | `invite_codes`, `invite_redemptions` |
| `content/ads` | `ads`, `ad_events`, `ad_serves`, `ad_settings`, `ad_slot_switches` |
| `content/poster` | `app_posters` |
| `content/audition` | `audition_postings` |
| `content/blog` | `blog_posts` |
| `content/support` | `support_inquiries` |
| `content/appversion` | `app_min_versions` |
| `operation` | `ai_jobs`, `external_operations`, `account_cleanup_operations` |

### 연습 화면의 전환

연습 하나는 **Practice Stage** 여섯을 지난다(`준비 → 막힘 선택 → 업로드 → 분석 → 대화 → 연습 노트`).
"단계"라는 말이 이 제품에서 다섯 가지를 뜻해서 아래 이름으로 가르고, 수식 없이 "단계"라고만 쓰지 않는다.

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| Practice Stage | 연습 하나가 지나가는 화면의 단계. 사람이 "지금 어디까지 왔나"로 읽는 단위다. | 단계(수식 없이), 모드, step, phase |
| Setup Step | 준비 화면 안에서 채우는 순서(영상 올리기 · 장면 적기 · 질문 받기). 화면이 바뀌지 않는다. | 단계(수식 없이), stage |
| Blockage Selection | 무엇에 막혔는지 고르는 갈래(큰 갈래 · 세부 · 서술). 값과 건너뛰기는 [practice.start](specs/practice/start.md). | 단계, 막힘 단계 |
| Analysis Status | 서버가 영상 분석의 진행을 말하는 값. 화면과 1:1이 아니다 — 실패는 화면을 바꾸지만 시작 전과 분석 중은 같은 화면이다. | 단계, 상태(수식 없이) |
| Upload Stage | 영상을 스토리지에 올리는 내부 구간(올릴 자리 받기 · 올리기 · 마무리). 사람에게 보이지 않고 실패 메시지를 가른다. 업로드 화면 하나에 셋이 다 들어간다. | 단계, 업로드 단계 |

- **모바일**은 라우트로 나뉘지만 라우트 이름이 Practice Stage와 1:1이 아니다 →
  [PRACTICE-FLOW.md](../apps/mobile/docs/PRACTICE-FLOW.md)의 화면 표.

진행 표시를 만들 때 Practice Stage와 Setup Step을 섞지 않는다.

## 데이터 흐름

```
웹·앱 ── /v2/* ──▶ Spring Boot(apps/api) ──▶ PostgreSQL (스키마는 Flyway가 소유)
  │                   │
  │                   ├──▶ Gemini   영상 관찰·받아쓰기·직접 영상 코칭 (integration/observation)
  │                   ├──▶ OpenAI   2층 분류·대화, 3층 노트 문장 (integration/llm)
  │                   └──▶ R2       영상·사진·녹음 객체, S3 API (integration/storage)
  └── 업로드 예약으로 받은 URL로 R2에 직접 올림
```

- 비동기 AI 작업(`ai_jobs`)의 상태와 lease → [공통 규칙 「공통 상태」](specs/common.md#공통-상태).
- 코치 답변과 연습 노트는 요청 안에서 만든다 → [practice.coach 「상태」](specs/practice/coach.md#상태).
- 옛 연습 흐름의 호환 원장 `external_operations` → [CONTRACT](../apps/api/CONTRACT.md) §5-7.
- 바깥 호출과 DB 트랜잭션의 경계 → [CONTRACT](../apps/api/CONTRACT.md) §5-4.
- 코칭의 층(1층 영상 기록 · 2층 대화 · 3층 연습 노트) → [specs/practice/](specs/practice/README.md).
- 웹·앱의 API 타입은 API가 낸 `apps/api/spec/openapi.json`에서 생성한다 →
  [계약 변경 절차](../apps/api/CONTRACT.md#계약-변경-절차).

## 상태 관리

- **web** → [`useResource`](../apps/web/src/lib/react/use-resource.ts) 머리 주석(공용으로 담는 것과 화면에 남기는 것), 호출은
  [`apiFetch`](../apps/web/src/lib/api/v2/client.ts).
- **mobile** → [apps/mobile/CLAUDE.md](../apps/mobile/CLAUDE.md) 「백엔드 호출·상태」.
- **server** — 사용자에게 보존을 약속하는 데이터의 정본은 PostgreSQL이다 → [ADR-008](ADR.md).

## 용어

기능 영역의 용어는 각 [스펙 영역](specs/README.md) README의 「용어」에 있다. 여기에는 영역을 가로지르는 구조 용어만 둔다.

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| 기능 | `apps/api`의 `com.acttub.actingapi.<모듈>.<이름>` 패키지 하나. 층(`domain`·`app`·`adapter`·`schema`)을 거느린다. | 도메인(패키지 하나를 가리킬 때) |
| 도메인 | 기능 여럿을 묶은 단위. 도메인마다 Gradle 모듈이고, 도메인 사이 화살표는 한 방향이다(「api 층 규칙」). | 바운디드 컨텍스트, 서비스 |
| Domain Model | 비즈니스 규칙과 그 규칙이 다루는 값을 담은 객체. 프레임워크(스프링·JPA·Jackson)를 모르므로 스프링 컨텍스트나 DB 없이 세울 수 있다. 저장 형태(Schema Entity·SQL 행)나 전송 형태(요청·응답 DTO)와 별개이고, 그 사이의 변환은 어댑터가 한다. | 엔티티, 도메인 객체(수식 없이), VO |
| Port | 한 기능이 바깥에 요구하는 것을 **쓰는 쪽**이 선언한 인터페이스. 쓰는 쪽이 배관일 수도 있다 — 요청 게이트가 사용자 조회를 요구하면 배관이 Port를 선언하고 기능이 구현한다. 이름 규칙은 「api 층 규칙」. | 인터페이스(수식 없이), 추상화, DAO |
| Schema Entity | 테이블 모양을 그대로 나타내는 JPA 영속 객체. 런타임 읽기·쓰기와 스키마 검증에 함께 쓴다. 코드가 JPA로 읽고 쓰지 않는 테이블은 스키마 검증만을 위해 매핑하지 않는다. 은퇴 목록과 관계 매핑 규칙은 [CONTRACT](../apps/api/CONTRACT.md) §5-1. | 도메인 모델, 엔티티(수식 없이) |
| External Operation | 외부 호출(LLM·파일 저장소·영상 분석)을 수반해 한 트랜잭션 안에서 끝낼 수 없는 처리. 저장은 종류에 따라 AI Job 또는 정리 장부(`account_cleanup_operations`)다. | 작업, 잡, 태스크, job |
| AI Job | 뒤에서 도는 AI 요청 하나. `ai_jobs` 큐의 한 행이고 종류는 `AiJobKind`다. 코치 대화는 동기 요청이라 여기 속하지 않는다. 한국어로는 "AI 작업"이다. | 잡, 태스크, 백그라운드 작업(수식 없이) |
| Lease | 워커가 작업을 점유했다는 표식. 만료·회수·완료 거절 규칙은 원장마다 다르다 → [공통 규칙 「공통 상태」](specs/common.md#공통-상태)(`ai_jobs`), [CONTRACT](../apps/api/CONTRACT.md) §5-7(`external_operations`). | 락, 점유권, lock |
| Admissions | 대학 입시 공고 카탈로그. 인증의 admission control과 무관하다. | admission(단수형), 입장, 입장 제어 |

실패는 상태 코드의 다른 이름이 아니라, 받는 쪽이 할 일과 운영자에게 알릴지를 가르는 분류다(`platform/observability`).

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| Expected Rejection (예상된 거절) | 요청이 규칙에 맞지 않아 서버가 거절한 것. 받는 쪽이 고칠 수 있거나(입력·토큰·동의) 정상적인 갈래다(없음·이미 있음·잠시 뒤). 운영자에게 알리지 않는다. | 클라이언트 오류, 4xx(수식 없이), 에러 |
| External Failure (바깥 의존 실패) | 네트워크를 건너는 호출(LLM·영상 분석·오브젝트 스토리지·로그인 제공자·푸시·DB)이 실패하거나 쓸 수 없는 답을 준 것. 받는 쪽은 잠시 뒤 다시 시도하고, 운영자에게 알린다. 같은 프로세스 안에서 도는 것(ffmpeg)의 실패는 여기 속하지 않는다. | 외부 오류, 인프라 장애, 502(수식 없이) |
| Unexpected Failure (예상 밖 실패) | 위 둘 어디에도 속하지 않는 실패 — 코드 결함, 깨진 불변식, 빠진 설정. 받는 쪽은 메시지만 받는다. 운영자에게 알린다. | 버그, 500(수식 없이), 서버 오류 |
