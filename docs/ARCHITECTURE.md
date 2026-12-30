# 아키텍처

api 의 폴더 배치·층 규칙과 테이블 주인의 정본이고, 데이터가 지나는 길을 한 번에 보는 지도다.

## 디렉토리 구조

앱의 자리는 루트 [CLAUDE.md](../CLAUDE.md) 「앱 경계」에 있고, 폴더 안의 목록은 트리가 정본이다. api 기능은
`apps/api/modules/<모듈>/src/main/java/com/acttub/actingapi/<모듈>/<기능>`에 있다. 메인 클래스, 모든 도메인을 아는
클래스(`openapi`·`operation`), 기동 웜업(`warmup`), 리소스, 시험은 실행 모듈 `apps/api/src`에 있다.

## api 층 규칙

한 기능의 코드는 `<모듈>/<이름>` 패키지 하나에 두고 층으로 나누지 않는다([ADR-043](ADR.md)). `PackageLayerTest`가 아래
[기능별 패키지 구조](#기능별-패키지-구조)를 실제 패키지와 대조한다.

- 다른 기능이 쓰는 타입만 `public`으로 열고 DB 저장소와 엔티티는 패키지 안에 둔다. 서비스는 같은 기능의 Spring Data 저장소를 직접 부른다.
- 서비스·컨트롤러·컴포넌트·예약 작업은 일반 클래스로 만들고 생성자로 의존 객체를 받는다. 요청·응답·조회 행은 `record`로 둔다.
  순수 규칙(`*Rules`과 그 안의 타입)은 Spring·Hibernate·JPA·Jakarta Validation·Jackson·Swagger에 의존하지 않는다.
- 고치는 문장은 `@Query`와 `@Modifying(flushAutomatically = true, clearAutomatically = true)`로, 네이티브 조회는 `@NativeQuery`로
  쓴다. 이 방법으로 표현할 수 없는 PostgreSQL 전용 문장만 별도 도구를 쓸 수 있다.
- Port는 바깥 서비스, 모듈 사이 약속, 다른 기능에 내주는 창구에만 둔다. 창구는 필요한 메서드만 공개한다(예: `SharedVideos`). 구현은
  제공하는 쪽에 두고, 이름에 `Impl` 접미사를 쓰지 않으며, 인자와 결과에 제공자 내부의 저장소나 엔티티를 쓰지 않는다.
- 두 기능이 서로의 일을 필요로 하면 한쪽에 Port를 선언하고 상대가 구현해 참조 방향을 하나로 맞춘다([ADR-019](ADR.md)).
- **도메인**마다 Gradle 모듈이 하나다. 모듈은 [`settings.gradle.kts`](../apps/api/settings.gradle.kts)의 순서에서 자기보다 앞의 모듈만
  쓰고, 앞의 도메인이 뒤의 도메인에 일을 시키려면 앞의 도메인에 Port를 둔다([ADR-042](ADR.md), `DomainBoundaryTest`).
- Port 안의 질문들이 서로 다른 기능의 데이터를 물으면 답하는 쪽의 소유를 따라 Port를 나눈다
  (예: 사용자 조회와 동의 여부를 가른 `PendingConsentGate`).
- `reading/reading`의 대본 쪽은 회차·녹음·목소리의 코드를 쓸 수 있고, 반대 방향은 쓰지 않는다(`ScriptPackageTest`).
- 공유 타입을 위한 커널 패키지를 따로 만들지 않고 각자 제 역할의 패키지에 둔다.

#### 기능별 패키지 구조

도메인 모듈 아래의 패키지를 `<모듈>/<기능>`으로 적는다. 같은 기능 이름을 여러 모듈에 쓰지 않는다.
기능을 추가하거나 옮기거나 지울 때 이 목록도 함께 고친다. 배관·외부 연동과 실행 모듈은 목록에서 뺀다.

- `account/auth`
- `account/consent`
- `account/portfolio`
- `account/profile`
- `account/transfer`

- `entitlement/entitlement`

- `library/video`

- `coaching/analysis`
- `coaching/coach`
- `coaching/feedback`
- `coaching/memory`
- `coaching/practice`
- `coaching/report`

- `reading/reading`

- `notification/push`

- `community/challenge`
- `community/community`
- `community/message`

- `content/admin`
- `content/admissions`
- `content/ads`
- `content/appconfig`
- `content/appversion`
- `content/audition`
- `content/blog`
- `content/poster`
- `content/support`

- `billing/billing`
- `billing/invite`

## 테이블 주인

DB 테이블마다 주인이 하나이고 아래 표가 정본이다. 다른 기능이 그 데이터를 쓰려면 주인이 공개한 창구를 부른다.

주인이 아닌 기능이 읽기만 하는 곳은 `apps/api/src/test/resources/inventory/<모듈>/<기능>/table-owner-read-only.txt`에 기록하고 줄을
더하지 않는다. 다른 기능의 테이블 한 행을 잠그는 조회와 한 기능의 테이블만 읽는 조회는 주인의 창구로 옮기며 줄인다. 여러 기능의
테이블을 한 문장으로 읽어야 하는 조회와 운영 지표는 남는다.

상태 칸을 바꾸는 문장은 그 상태의 파일 한 곳에 모으고, 허용되는 길은 주인의 순수 규칙에 표로 둔다. 다른 기능은 주인의
전이 Port를 부른다. 조건은 SQL에 그대로 둔다([CONTRACT §5-2](../apps/api/CONTRACT.md)). 모은 상태의 목록과 대조하는 규칙은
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
| `billing/billing` | `billing_subscriptions`, `billing_checkouts`, `billing_payments`, `billing_pro_grants` |
| `billing/invite` | `invite_codes`, `invite_redemptions` |
| `content/ads` | `ads`, `ad_events`, `ad_serves`, `ad_settings`, `ad_slot_switches` |
| `content/poster` | `app_posters` |
| `content/audition` | `audition_postings` |
| `content/blog` | `blog_posts` |
| `content/support` | `support_inquiries` |
| `content/appversion` | `app_min_versions` |
| `operation` | `ai_jobs`, `external_operations`, `account_cleanup_operations` |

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
- 바깥 호출과 DB 트랜잭션의 경계 → [CONTRACT](../apps/api/CONTRACT.md) §5-4.
- 코칭의 층(1층 영상 기록 · 2층 대화 · 3층 연습 노트) → [specs/practice/](specs/practice/README.md).

## 용어

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| 기능 | `apps/api`의 `com.acttub.actingapi.<모듈>.<이름>` 패키지 하나. 규칙·서비스·저장소·컨트롤러를 같은 패키지에 둔다. | 도메인(패키지 하나를 가리킬 때) |
| 도메인 | 하나 이상의 기능을 묶은 단위. 도메인마다 Gradle 모듈이고, 도메인 사이 화살표는 한 방향이다(「api 층 규칙」). | 바운디드 컨텍스트, 서비스 |
| Domain Model | 비즈니스 규칙과 그 규칙이 다루는 값을 담은 객체. 프레임워크(스프링·JPA·Jackson)를 모르므로 스프링 컨텍스트나 DB 없이 세울 수 있다. 저장 형태(Schema Entity·SQL 행)나 전송 형태(요청·응답 DTO)와 별개이고, 그 사이의 변환은 해당 기능이 맡는다. | 엔티티, 도메인 객체(수식 없이), VO |
| Port | 기능이 바깥과 주고받는 약속을 담은 인터페이스. 기본은 쓰는 쪽이 선언하며, 모듈 순서에 따라 제공하는 쪽이 창구를 선언하기도 한다. 쓰는 쪽이 배관일 수도 있다 — 요청 게이트가 사용자 조회를 요구하면 배관이 Port를 선언하고 기능이 구현한다. 이름 규칙은 「api 층 규칙」. | 인터페이스(수식 없이), 추상화, DAO |
| Schema Entity | 테이블 모양을 그대로 나타내는 JPA 영속 객체. 런타임 읽기·쓰기와 스키마 검증에 함께 쓴다. 코드가 아직 JPA로 읽고 쓰지 않는 테이블도 매핑하고, 매핑하지 않는 테이블은 `EntityMappingIT`의 목록에만 둔다. 은퇴 목록과 관계 매핑 규칙은 [CONTRACT](../apps/api/CONTRACT.md) §5-1. | 도메인 모델, 엔티티(수식 없이) |
| External Operation | 외부 호출(LLM·파일 저장소·영상 분석)을 수반해 한 트랜잭션 안에서 끝낼 수 없는 처리. 저장은 종류에 따라 AI Job 또는 정리 장부(`account_cleanup_operations`)다. | 작업, 잡, 태스크, job |
| AI Job | 뒤에서 도는 AI 요청 하나. `ai_jobs` 큐의 한 행이고 종류는 `AiJobKind`다. 코치 대화는 동기 요청이라 여기 속하지 않는다. 한국어로는 "AI 작업"이다. | 잡, 태스크, 백그라운드 작업(수식 없이) |
| Lease | 워커가 작업을 점유했다는 표식. 만료·회수·완료 거절 규칙은 [공통 규칙 「공통 상태」](specs/common.md#공통-상태)(`ai_jobs`)에 있다. | 락, 점유권, lock |
| Admissions | 대학 입시 공고 카탈로그. 인증의 admission control과 무관하다. | admission(단수형), 입장, 입장 제어 |

실패는 상태 코드의 다른 이름이 아니라, 받는 쪽이 할 일과 운영자에게 알릴지를 가르는 분류다(`platform/observability`).

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| Expected Rejection (예상된 거절) | 요청이 규칙에 맞지 않아 서버가 거절한 것. 받는 쪽이 고칠 수 있거나(입력·토큰·동의) 정상적인 갈래다(없음·이미 있음·잠시 뒤). 운영자에게 알리지 않는다. | 클라이언트 오류, 4xx(수식 없이), 에러 |
| External Failure (바깥 의존 실패) | 네트워크를 건너는 호출(LLM·영상 분석·오브젝트 스토리지·로그인 제공자·푸시·DB)이 실패하거나 쓸 수 없는 답을 준 것. 받는 쪽은 잠시 뒤 다시 시도하고, 운영자에게 알린다. 같은 프로세스 안에서 도는 것(ffmpeg)의 실패는 여기 속하지 않는다. | 외부 오류, 인프라 장애, 502(수식 없이) |
| Unexpected Failure (예상 밖 실패) | 위 둘 어디에도 속하지 않는 실패 — 코드 결함, 깨진 불변식, 빠진 설정. 받는 쪽은 메시지만 받는다. 운영자에게 알린다. | 버그, 500(수식 없이), 서버 오류 |
