# 아키텍처

api 의 폴더 배치·층 규칙과 테이블 주인의 정본이고, 데이터가 지나는 길을 한 번에 보는 지도다.

## 디렉토리 구조

앱의 자리는 루트 [CLAUDE.md](../CLAUDE.md) 「앱 경계」에 있고, 폴더 안의 목록은 트리가 정본이다. api 기능은
`apps/api/modules/<모듈>/src/main/java/com/acttub/actingapi/<모듈>/<기능>/<층>`에 있다. 메인 클래스, 모든 도메인을 아는
클래스(`openapi`·`operation`), 기동 웜업(`warmup`), 리소스, 시험은 실행 모듈 `apps/api/src`에 있다.

## api 층 규칙

기능(도메인 모듈 아래 `<모듈>/<이름>`)마다 넣을 것이 실재하는 층만 둔다([ADR-020](ADR.md)).

| 층 | 두는 것 |
|---|---|
| `domain` | Domain Model(아래 「용어」) |
| `app` | 서비스와 Port |
| `adapter` | Port 구현과 입출력(web·db·storage·sched …) |
| `schema` | Schema Entity |

- 기능끼리는 쓰는 쪽이 필요한 것을 자기 `app`에 Port로 선언하는 것이 기본이다. 두 기능이 서로를 소비하면 한 방향으로만
  상대 `app`을 직접 본다. 이 간선의 폭이 늘면 두 기능을 합쳐야 한다는 신호다([ADR-019](ADR.md)).
- 기능 여럿이 **도메인** 하나를 이루고, 도메인마다 Gradle 모듈이다. 모듈은 [`settings.gradle.kts`](../apps/api/settings.gradle.kts)의
  순서에서 자기보다 앞의 모듈만 쓰고, 앞의 도메인이 뒤의 도메인에 일을 시키려면 자기 `app`에 Port를 둔다
  ([ADR-042](ADR.md), `DomainBoundaryTest`).
- Port 구현은 제공하는 쪽에 두고 구현 기술을 이름 앞에 단다(`PostgresPracticeRepository`). `Impl` 접미사는
  쓰지 않는다. Port 시그니처에 제공자 패키지의 타입이 보이면 아직 안 끊긴 것이다.
- Port 안의 질문들이 서로 다른 기능의 데이터를 물으면 답하는 쪽의 소유를 따라 Port를 나눈다
  (예: 사용자 조회와 동의 여부를 가른 `PendingConsentGate`).
- 기능 하나가 크면 층 안에서 폴더로 나눈다. `reading/reading`의 대본 쪽(`app/script`·`domain/script`)은 바깥의 회차·녹음·목소리
  코드를 쓸 수 있고, 바깥은 대본 쪽을 쓰지 않는다(`ScriptPackageTest`).
- 공유 타입을 위한 커널 패키지를 따로 만들지 않고 각자 제 역할의 패키지에 둔다.

## 테이블 주인

DB 테이블마다 주인이 하나이고 아래 표가 정본이다. 다른 기능이 그 데이터를 쓰려면 주인의 `app` 층을 본다.

주인이 아닌 기능이 읽기만 하는 곳(`apps/api/src/test/resources/table-owner-read-only.txt`) 가운데 다른 기능의 테이블 한 행을
잠그는 조회와 한 기능의 테이블만 읽는 조회는 그 기능의 Port로 옮기며 줄인다. 자기 테이블과 남의 테이블을 한 문장으로 읽어야
하는 조회와 운영 지표는 남는다.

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
| 기능 | `apps/api`의 `com.acttub.actingapi.<모듈>.<이름>` 패키지 하나. 층(`domain`·`app`·`adapter`·`schema`)을 거느린다. | 도메인(패키지 하나를 가리킬 때) |
| 도메인 | 기능 여럿을 묶은 단위. 도메인마다 Gradle 모듈이고, 도메인 사이 화살표는 한 방향이다(「api 층 규칙」). | 바운디드 컨텍스트, 서비스 |
| Domain Model | 비즈니스 규칙과 그 규칙이 다루는 값을 담은 객체. 프레임워크(스프링·JPA·Jackson)를 모르므로 스프링 컨텍스트나 DB 없이 세울 수 있다. 저장 형태(Schema Entity·SQL 행)나 전송 형태(요청·응답 DTO)와 별개이고, 그 사이의 변환은 어댑터가 한다. | 엔티티, 도메인 객체(수식 없이), VO |
| Port | 한 기능이 바깥에 요구하는 것을 **쓰는 쪽**이 선언한 인터페이스. 쓰는 쪽이 배관일 수도 있다 — 요청 게이트가 사용자 조회를 요구하면 배관이 Port를 선언하고 기능이 구현한다. 이름 규칙은 「api 층 규칙」. | 인터페이스(수식 없이), 추상화, DAO |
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
