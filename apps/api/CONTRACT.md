# CONTRACT — acting-api 가 지키는 계약

이 백엔드가 **지금 지켜야 하는 규칙**이다. 리뷰 지적의 수용·기각, 완료 판정에 그대로 쓴다.

소스 참조는 **`파일:심볼` 형식**이다. 라인 번호를 쓰지 않는다 — `dev` 가 전진하면 라인은 전부
어긋나고, 가리키던 심볼이 사라져도 문서만 봐서는 알 수 없다.

> **지운 번호.** §1·§2·§3·§8-2·§8-3·§9~§12 는 비워 두고 다시 쓰지 않는다. 코드·문서가 번호로 인용하는 절은
> `.github/scripts/doc-refs.py` 가 제목과 맞춘다. §1·§3·§9~§12 는 이관 사양(`SOMA-287`)의 이관 절차 장이었다(`SOMA-403`
> 6단계에서 폐기, 원문은 [docs/archive/soma287/SPEC.md](https://github.com/acttub/acttub-platform/blob/c2b76b09/docs/archive/soma287/SPEC.md)).
> §2(기술 스택 표)는 `build.gradle.kts` 를 옮겨 적은 것이라 지웠고 남길 두 규칙은 [§5](#5-영속-계층-규칙) 머리로 옮겼다. §8-2·§8-3 의
> 경위는 팀 위키 `research/2026-11-24-api-contract-history` 에 있다.

**기능의 행동(누가 무엇을 할 수 있는지, 오류 코드, 한도, 응답의 뜻, 상태 전이)은 [docs/specs/](../../docs/specs/README.md)가
정본이다.** 이 문서는 백엔드 공통 규칙(영속·트랜잭션·락, 스키마, 오류 계약의 모양, 검증)과 기능 절마다의
구현 규칙만 둔다. 기능 절(§6-5 이후)은 첫 줄에 정본 스펙을 가리킨다. 둘 다 대응하는 Java 테스트가 판정한다.
`spec/openapi.json`은 springdoc이
만드는 요청·응답 스키마 산출물이자 웹·앱 타입 생성원이다. 오류와 상태 전이 전체를 표현하지
않으므로, 스키마가 같아도 행동 계약의 검증은 별도로 필요하다.

## 계약 변경 절차

API의 요청·응답·오류·상태 전이를 바꿀 때 아래 순서를 따른다.

1. 변경할 행동 계약과 대응 테스트를 확인하고 백엔드 코드를 수정한다.
2. `apps/api`에서 다음 명령으로 OpenAPI 스냅샷을 재생성한다.

   ```sh
   UPDATE_OPENAPI_SNAPSHOT=1 ./gradlew test --tests '*OpenApiSnapshotIT*'
   ```

   갱신 모드는 파일을 쓴 뒤 **의도적으로 실패**한다. 커밋된 자기 스냅샷과 비교하는 검사이므로
   생성된 diff가 의도한 변경만 담는지 검토하고, 갱신 변수 없이 같은 테스트를 다시 실행한다.
3. 루트에서 `pnpm --filter web generate:v2-schema`로 웹 타입을, `apps/mobile`에서 `npm run generate:v2-schema`로
   앱 타입을 생성한 뒤 웹 소비자를 수정한다. 두 `v2-schema.d.ts`는 생성 명령으로만 갱신한다. 앱은 손으로 쓴 타입이 남아 있어
   요청·응답 타입과 모든 호출부를 직접 검색해 호환성을 확인한다.
4. 백엔드 코드 → OpenAPI → 웹·앱 타입 → 웹 수정과 필요한 모바일 수정을 한 PR에 담는다.

**호환 배포:** DB·API 축소는 여러 배포에 나누며, 소비 중인 컬럼·필드를 한 배포에서 제거하지 않는다.
단계(expand → contract)와 릴리스 순서는 [DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)을 따른다.

**완료 기준:** 행동 계약 테스트와 갱신 변수 없는 스냅샷 검사가 통과했고, 생성물 diff 및
웹·모바일의 모든 영향받는 소비자를 확인했다. 축소 변경은 구·신 버전의 호환 배포 순서가 정해졌다.

## 4. datetime 포맷

**전 엔드포인트가 `Z` + 마이크로초 6자리다.**

Jackson 설정: `WRITE_DATES_AS_TIMESTAMPS=false`, `Instant` 또는 `OffsetDateTime`
(**`LocalDateTime` 금지**), 소수 자릿수 **6자리 고정**(기본은 나노초까지 갈 수 있다).
`JacksonContractTest` 가 못 박는다.

## 5. 영속 계층 규칙

웹은 Spring Web MVC 와 virtual threads 로 돈다(`spring.threads.virtual.enabled`, `HealthAndBootIT` 가 확인한다). WebFlux 는 쓰지 않는다.
dev·운영 홈서버의 DB(`deploy/home/compose.yml`)와 테스트 DB(`PostgresContainerSupport`)는 **PostgreSQL 18** 계열로 맞춘다. PG18 은
NOT NULL 을 `pg_constraint` 로 물질화하는 등 카탈로그가 달라, 다른 메이저에서 통과한 스키마 검증이 운영을 보증하지 않는다.

### 5-1. 운영 DB 접근은 JPA 로 일원화한다

외부 seam은 기존 `app` Port이고, Postgres Adapter가 그 Port를 계속 구현한다. Adapter 내부는
Spring Data repository·JPQL·HQL·projection으로 구현하고, HQL로 같은 문장을 낼 수 없는 연산만
`EntityManager` native SQL로 둔다(§5-2). 기능 영역마다 옮겼고, 남은 native SQL은 모두 옮기지 않기로 한 자리다. 옮기는 법과
native가 남은 자리의 목록은 §5-9에 있다. 서비스·Domain Model은 Spring Data interface,
Schema Entity, JPA 타입을 알지 않는다.

Schema Entity는 Java 코드가 JPA로 읽고 쓰는 테이블을 매핑한다. 저장소가 아직 native SQL로만 읽고 쓰는 테이블의 매핑은
그 테이블을 JPA로 옮길 때까지 둔다(2026-11-24 결정). 그때까지 이 매핑은 `ddl-auto: validate`로
기동 때 스키마를 검증하고, 옮길 때 출발점이 된다. `push_tokens`도
`ddl-auto: validate` 대상이다. 명시적으로 은퇴한 매핑은 아래 목록으로 한정하며,
`EntityMappingIT`가 나머지 테이블·컬럼의 매핑과 검증 대상의 비공허성을 확인한다.

- `upload_intents`(예약 장부): 옛 올리기 저장소(`feature/upload`)를 내렸다. 여러 저장소가 native SQL로만 읽고 쓰므로(읽고
  쓰는 곳은 `git grep -l -w upload_intents -- src/main/java modules`) 테이블과 값 CHECK는 그대로 둔다.
- `users.nickname`: 이름은 `user_profiles.name`이 정본이다. V9가 옛 값을 복사했고 Schema Entity는
  이 컬럼을 매핑하지 않는다. 다만 native SQL 세 곳이 이 값을 읽는다. `PostgresBillingRepository`는 프로필 이름이
  없을 때 대신 읽는다. `PostgresJournalRepository`는 배역 이름이 배우의 닉네임과 같으면 배역을 비우려고 읽는다.
  `PostgresBillingAdminReader`는 운영 화면의 구독자·Pro 부여 목록에 따로 싣는다. **탈퇴의 파기는 이 컬럼에
  NULL을 쓴다** — 복사 뒤에도 옛 값이 남아 있고 탈퇴는 이름을 지체 없이 파기해야 하기 때문이다
  (`PostgresAuthAccountErasure#eraseEmail`). 그래서 물리 삭제는 두 릴리스에 걸친다: 세 읽기와 그 쓰기를 걷어낸
  릴리스 다음에 `DROP COLUMN` 한다. 읽기나 쓰기가 남아 있는 동안 `LegacyStorageCompatibilityIT`의 제거
  대상에는 넣지 않는다.

구형 `reports`, `summaries`의 다섯 칸, `users.role`, `practice_sessions.subtext`, `ads`의 옛 칸(`academy_registration_no`·`course_name`·`tuition`),
`videos`의 크기 두 칸, `evening_reminder_sends`, `handoff_confirmations`, `coaching_handoffs.branch_kind`·`handoff_json`,
`coach_sessions.conversation_summary`는 코드가 읽고 쓰지 않게 된 릴리스 다음에 V96~V99가 지웠다. 지우기 전 운영 값은 R2
`acttub-db-backups` 버킷의 `archive/2026-11-25-dropped-tables/`에 CSV로 남겼다(`users.role`은 값별 행 수만, 값이 없던
`videos`의 크기 두 칸과 `coach_sessions.conversation_summary`는 빼고). 조회 방법은 그 폴더의 `README.md`에 있고, 이 폴더는
30일 자동 삭제 규칙 밖이다.

옛 연습 흐름의 다섯 표(`practice_sessions`·`coach_sessions`·`coach_turns`·`coaching_handoffs`·`practice_reports`)와 옛 기억 표
(`actor_memory_entries`)는 화면이 보이던 남은 자료를 V109가 옮기고(§6-15 「데이터 전환」) 코드가 읽지 않게 된 릴리스 다음에 V110이
지웠다. V110은 옮기지 않은 옛 연습·옛 대화·옛 기억 칸이 남아 있으면 지우지 않고 멈춘다. 요약·받아쓰기·옛 작업 장부(`summaries`·
`transcripts`·`external_operations`)는 남고 옛 연습을 가리키던 외래 키만 떨어졌다(옛 연습은 같은 id 로 `practices` 에 있다). 지우기 전
운영 값은 같은 버킷의 `archive/soma-1197-dropped-legacy-practice/`에 표마다 CSV로 남겼다.

다음 은퇴 대상도 같은 순서를 따른다: 코드를 걷어내고 `LegacyStorageCompatibilityIT`가 그 구조를 지운
격리 테스트 DB에서 기동과 현재 기능을 검증한 뒤, 그 상태가 운영에 나간 다음 릴리스에 DROP 마이그레이션을 넣는다
([DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)).

목록의 나머지 DB 구조와 과거 값은 그대로 보존한다. 물리 축소는 호환 코드의 dev·운영 배포와
실제 데이터·외부 소비·백업/복원 확인 후 별도 릴리스에서 진행한다. 동결 마이그레이션과
fingerprint는 바꾸지 않으며 `LegacyStorageCompatibilityIT`가 현재 스키마의 과거 값 보존과
구형 구조를 제거한 격리 테스트 DB의 기동·현재 기능을 검증한다. `transcripts`, 소비 중인
관찰·대화 요약·종료 사유, 보존 정책이 미정인 메타데이터는 이 목록에 포함하지 않는다.

모든 운영 DB 접근은 Spring Data JPA와 `EntityManager`를 사용하며,
운영 `JdbcTemplate`·`NamedParameterJdbcTemplate`·`DataSource` 직접 접근은 없다. 테스트 fixture와
JPA 밖 독립 검증에는 `JdbcTemplate`을 허용한다.

Schema Entity는 스키마 검증과 런타임 영속화를 함께 맡는다. 자기 feature의 Adapter와 영속 내부
repository만 Schema Entity를 사용할 수 있고, app·domain과 다른 feature에서는 접근하지 않는다.
테이블마다 주인이 하나이고 주인만 그 테이블을 SQL·JPQL·Schema Entity로 읽고 쓴다. 주인 표와 지금 어긋난 곳은
[ARCHITECTURE 「테이블 주인」](../../docs/ARCHITECTURE.md#테이블-주인)에 있다.

**관계 매핑은 FK ID + 명시적 JOIN이 기본이다.** 같은 feature 안에서 같은 객체 탐색이 서로 다른
운영 경로 둘 이상에 반복되고 명시적 JOIN보다 단순해지는 것이 증명된 경우에만 lazy 단방향 관계를
허용한다. 그때는 명시적 fetch 계획과 쿼리 수 회귀 검사가 필요하다. 양방향 관계, JPA cascade,
orphan removal은 금지하고 DB FK와 `ON DELETE CASCADE`를 유지한다.

### 5-2. PostgreSQL 의미가 필요한 연산은 한 문장 그대로 지킨다

`UPDATE/INSERT … RETURNING`, `ON CONFLICT`, `DISTINCT ON`, 특정 행 잠금, 컬럼식 증감,
JSON 연산, 상관 서브쿼리 조건부 갱신은 Spring Data `save()`나 조회 후 쓰기로 풀지 않는다.
HQL 한 문장이 같은 SQL 을 내면 HQL 로 쓰고, 내지 못하면 custom native SQL 로 둔다(§5-9).

- `@Modifying` 은 rowcount 만 반환하므로 **RETURNING 계열을 대체할 수 없다.**
- `save()` 는 upsert가 아니며, 조회 후 쓰기는 **동시성 winner 판정을 깨뜨린다.**
- `ON CONFLICT DO UPDATE` 와 `DO NOTHING` 은 의미가 다르므로 기존 문장과 판정을 그대로 옮긴다.
- JPA 로 거는 쓰기 잠금(`PESSIMISTIC_WRITE`)은 네이티브 SQL 처럼 `FOR UPDATE` 로 나간다. Hibernate 7.4 의 PostgreSQL 방언은
  `FOR NO KEY UPDATE` 를 내서 FK 로 그 행을 가리키는 자식 행 INSERT 를 막지 않으므로, `platform/persistence/ForUpdatePostgreSQLDialect`
  가 바꾼다(`application.yml` 의 `hibernate.dialect`). `PessimisticWriteLockIT` 가 실제로 나가는 문장과 막는 범위를 지킨다.
- 반환 행은 data-modifying CTE(`WITH changed AS (… RETURNING …) SELECT …`)와
  `EntityManager.createNativeQuery(sql, Tuple.class)`의 **별칭 기반 `Tuple`**로 매핑한다.
  0행·1행·복합 행, DB 생성 UUID, transaction rollback, 행 잠금은
  `src/test/java/com/acttub/actingapi/platform/schema/EntityManagerNativeSqlIT:updateReturningMapsZeroOneAndCompositeRowsByAlias`와
  같은 파일의 `pushUpsertReturnsDatabaseGeneratedIdAndRebindsTheSameRow`가 PostgreSQL 18에서 증명한다.
- 수동 `Object[]` 행 매핑과 직접 JDBC fallback은 허용하지 않는다.
- native bulk SQL 앞에 필요한 변경은 `flush`하고, 뒤에 같은 Schema Entity를 계속 쓰면
  `clear` 후 재조회한다.

### 5-3. 엔티티 매핑 함정

1. **값 목록은 text 컬럼 + CHECK 다** (SOMA-462). 네이티브 Postgres enum 열아홉을 걷어낸 이유는
   [ADR-023](../../docs/ADR.md)이다. 예외로 결제(V64)·광고(V66) 표는 CHECK 없이 앱 코드(`BillingRules`·`AdRules`)와 저장소
   문장이 값을 지킨다. 두 표 모두 Schema Entity 가 값을 문자열로 매핑한다.

   **`@Enumerated(EnumType.STRING)` 은 여전히 금지다.** 이유가 바뀌었을 뿐이다 — 그것은
   Java enum **상수 이름**을 저장하는데, DB 값은 소문자이고 `IntentImpact` 는 **한글**
   (`"반전"`/`"약화"`/`"국소"`)이다. 값 자체가 계약이라 이름으로 바꿔 쓸 수 없다.

   **매핑 방법**: 종마다 `AttributeConverter`(`platform/schema` 의 `PgEnum`·`PgEnumConverter`).
   컬럼이 text 라 커스텀 `JdbcType` 은 더 필요 없다 — 값 바인딩을 위해 두었던
   `PgEnumJdbcType` 과, 기동할 때 `pg_enum` 카탈로그를 대조하던 `PgEnumCatalogVerifier` 는
   대조할 타입이 없어져 함께 은퇴했다. **값 무결성의 그물은 이제 둘이다** — DB 의 CHECK 와,
   모르는 값을 읽을 때 예외를 던지는 `PgEnumConverter#convertToEntityAttribute`.
2. **앱이 만드는 PK 는 UUID 다**(`AppGeneratedUuidEntity`). 그 밖의 PK 모양의 예: `push_tokens.id`는 DB default가 생성하고,
   회원당 하나인 `user_profiles`·`portfolios` 는 PK 가 `user_id` 로 **FK 겸 PK** 다. 날짜가 붙는 장부(`user_active_days`·
   `practice_reminder_sends`·`reading_voice_usage`)는 `@IdClass` 복합 키, `reading_voice_cache` 는 해시,
   `anomalies` 는 BIGSERIAL(5번)이다. `audition_postings` 도 bigint identity 다(§6-26).
   Spring Data `save()` 는 `@Id` 가 non-null 이면 `merge()` 를 호출해 불필요한 SELECT 가
   붙는다. → 앱 생성 PK 는 `Persistable<UUID>` 구현(`AppGeneratedUuidEntity`), 그리고
   **INSERT 전 SELECT 가 없음을 검증**한다
   (`src/test/java/com/acttub/actingapi/platform/schema/EntityMappingIT:allActiveAppGeneratedIdsUsePersistOnSave`).
   push token은 `save()`하지 않고 native upsert의 `RETURNING`으로 DB 생성 ID를 받는다
   (`src/test/java/com/acttub/actingapi/platform/schema/EntityManagerNativeSqlIT:pushUpsertReturnsDatabaseGeneratedIdAndRebindsTheSameRow`).
3. **`server_default` vs 앱 측 default 이원화.** JPA 에는 "앱 측 default" 개념이 없다. 필드
   초기화값을 주면 항상 INSERT 에 실려 `server_default` 가 발동하지 않는다. 컬럼별로 판정한다.
   활성 매핑의 `summaries.observations_json`/`.uncertainties_json`은 DB 기본값이 있고
   null 로 두면 NOT NULL 위반이다.
4. **활성 JSONB 매핑**의 예 — `summaries.raw`/`.observations_json`/`.uncertainties_json`, `analyses.record`,
   `external_operations.response_payload`(NULL 허용).
   **JSON null(`'null'::jsonb`)과 SQL NULL 을 구분한다.** External Operation 행의 아직 없는
   응답은 SQL NULL이고, 옛 큐 워커의 claim·release·fail·resume·sweep가 이전 응답을 비운 값은 Python
   SQLAlchemy JSONB `None`과 같은 JSON null이다. 완료 응답은 JSON 객체다.
5. **DB 가 매기는 bigint PK** — 활성 매핑에서는 `AnomalyEntity.id`(BIGSERIAL)와 `AuditionPostingEntity.id`(identity)다.
   `IDENTITY` 전략은 JDBC 배치 INSERT 를 막는다. 공고는 HQL upsert 로만 넣고 그 문장은 id 를 싣지 않는다.
6. **부분 인덱스와 CHECK 제약**은 Hibernate 가 만들 수도 검증할 수도 없다. Flyway 가 DDL 을
   소유해야 하는 결정적 이유다.
   **개수도 목록도 문서에 박지 않는다** — `FlywayBaselineTest` 가 커밋된 fingerprint
   (`baseline-schema-fingerprint.txt`)에서 세어 따라간다. 지금 무엇이 걸려 있는지는 거기서
   본다: `grep -o 'ck_[a-z_]*' src/test/resources/baseline-schema-fingerprint.txt | sort -u`.
   ⚠ **픽스처를 쓰기 전에 그 표를 본다.** `ck_practices_blockage_branch` 는
   `blockage_kind`×`sub_branch` 조합을 묶고, `actor_memories` 에는 값의 공백·길이·
   칸 조합을 묶는 제약이 걸려 있다 — **임의의 값을 넣으면 INSERT 가 거부된다.**
7. **`community_reports.target_id` 는 의도적으로 FK 가 없다** — 글과 댓글 양쪽을 가리킨다.
   (`CommunityReportEntity` 가 매핑한다 — SOMA-873 에서 게시판과 함께 되살렸다.)

### 5-4. 트랜잭션 경계

1. **외부 호출(S3·LLM — Gemini·OpenAI 양쪽)을 트랜잭션 안에 넣지 않는다.**
   `claim → (수십 초) → complete` 흐름에서 커넥션이 점유된다. `claim`/`complete`/`fail`/
   `release` 는 각각 별도 트랜잭션 메서드다. `TransactionBoundaryTest` 가 지킨다.
2. **내부 헬퍼에 `@Transactional` 을 붙이지 않는다.** 호출자 트랜잭션에 참여하는 것이
   의도다. self-invocation 함정과 겹친다.
3. **기존 `TransactionTemplate` 경계와 `REQUIRES_NEW` propagation을 유지한다.** SOMA-460에서
   경계를 `@Transactional`로 함께 다시 쓰지 않는다. JDBC autocommit 단일 DML을 EntityManager로
   옮기면 같은 의미의 가장 좁은 `TransactionTemplate` 경계를 추가한다.
4. **native bulk UPDATE 뒤에 같은 트랜잭션에서 읽은 managed Schema Entity를 믿지 않는다.**
   `flush`로 실행 순서를 고정하고, bulk 뒤에는 `clear`·재조회해 1차 캐시의 낡은 값을 버린다.

### 5-5. Flyway 가 스키마를 소유한다

**정본이다.** Hibernate 는 `ddl-auto: validate` 로만 쓴다(`create`·`update` 금지). 스키마 변경은 Flyway 마이그레이션으로 들어가고, API 이미지는 실행 jar를 포함한다 —
마이그레이션이 **앱 기동의 일부**다. 배포 중에는 직전 판 API 가 새 마이그레이션 위에서 잠깐 함께 돌므로, 마이그레이션이
지킬 호환 규칙은 [DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)을 따른다.

**`V1__baseline.sql` 에 스키마 전체(테이블 + enum 타입 + 인덱스 + 제약 + 초기 커뮤니티
데이터)가 동결돼 있다.** enum 타입 열아홉은 V4 가 지우지만 **V1 은 여전히 그것을 만든다** —
동결이라 고칠 수 없고, 빈 DB 는 V1 → … → V4 를 차례로 밟아 결국 같은 자리에 닿는다.

- **빈 DB**: V1 을 실행해 스키마를 재구축한다. 이것이 없으면 신규 환경·재해 복구가 불가능하다
- **기존 DB(dev·운영)**: 같은 V1 버전으로 `baseline` 을 기록만 한다. DDL 은 실행하지 않는다

애플리케이션의 `baseline-on-migrate`는 비활성으로 유지한다. 기존 DB의 최초 baseline은
명시적인 배포 작업이며, 신규·재해복구 DB는 V1부터 마이그레이션을 적용한다.

🔥 **V1 은 동결이다. 스키마 변경은 거기 있는 가장 큰 번호 다음으로 새 파일을 만든다.** 두 경로의 이력이 다르기
때문이다 — dev·운영은 `<< Flyway Baseline >>`(type=BASELINE)이라 **checksum 이 없고**, 신규
환경은 V1 을 SQL 로 밟아 checksum 을 갖는다. **V1 을 고치면 dev·운영은 멀쩡한데 신규 환경만
`checksum mismatch` 로 기동하지 못한다** — 재해복구가 필요한 순간에야 드러난다. 관측이 아니라
재현한 것이고, `FlywayBaselineTest.baselineIsFrozen` 이 checksum 을 못박아 막는다.

**"스키마 diff 0" 기준에서 `flyway_schema_history` 테이블은 명시적으로 제외한다** — baseline
자체가 이 테이블을 만들기 때문에, 제외하지 않으면 기준이 항상 실패한다.

**기대값 fixture 는 `baseline-schema-fingerprint.txt` 이고, 재생성은 손이 아니라
`apps/api/scripts/regen-fingerprint.sh` 가 한다**(Docker 만 필요). 스키마가 바뀌는 PR 마다
돌려 결과를 함께 커밋한다.

**앞으로 가는 길이 뚫려 있는지는 따로 본다.** dev·운영에서 **V1 은 기록만 됐고**(BASELINE 이력),
실제로 실행된 것은 그 뒤 마이그레이션들이다. `FlywayForwardMigrationTest` 가 그 경로(BASELINE
이력만 있는 DB)에 커밋하지 않는 프로브를 **다음 빈 번호로**(`FlywaySupport.nextFreeVersion()`)
얹어 확인하고, **baseline 이 마이그레이션보다 높으면 조용히 건너뛰는 것**을 반증으로 함께 보인다.

**표 잠금을 기다리는 시간은 기본으로 묶여 있다.** `db/migration/beforeEachMigrate.sql`(Flyway SQL 콜백)이
마이그레이션마다 **그 트랜잭션 안에서** `SET LOCAL lock_timeout` 을 먼저 실행한다(값은 그 파일). 잠금을 못 얻은
`ALTER TABLE` 은 기다리는 동안 그 표의 모든 읽기·쓰기를 뒤에 세우기 때문이다. 백업의 `pg_dump` 나 긴 읽기
트랜잭션이 표를 쥐고 있으면 마이그레이션은 기다리지 않고 실패하고, 새 API 가 기동하지 못해 배포가 멈추며 옛 API 가
계속 응답한다. 잠금이 풀린 뒤 배포를 다시 돌린다. 파일에 따로 쓰지 않는다. 더 길게 기다려야 하는 마이그레이션만
그 파일 안에서 `SET LOCAL lock_timeout` 으로 덮는다. `SET LOCAL` 이라 커밋과 함께 사라져 앱 연결 풀에 남지 않고,
트랜잭션 밖에서 도는 마이그레이션(`CREATE INDEX CONCURRENTLY` 같은)에는 걸리지 않는다. `FlywayLockTimeoutTest` 가
지킨다.

### 5-6. `DATABASE_URL` 변환

배포가 주는 값은 `postgresql://user:pass@host:5432/db` 형태다. **Spring/Hikari 는
`jdbc:postgresql://…` 를 요구한다.**

**환경변수 이름은 유지하고**(로컬 설정과 서버 Compose의 주입 계약을 보존하기 위해), URI 를
JDBC URL·username·password 로 변환한다 — `platform/config/DatabaseUrl` 과
`DatabaseUrlEnvironmentPostProcessor`. **실제 배포 형식의 URL 로 부팅하는 테스트**를 둔다
(`HealthAndBootIT`) — 없으면 dev·운영이 동시에 기동 실패한다.

### 5-7. `external_operations` lease 상태 전이 — 고정 계약

하나라도 다르면 재분석 횟수와 최종 `error_code` 가 달라진다.

| 상황 | 동작 |
|---|---|
| lease 만료됐지만 아직 재선점 안 됨 | **완료 허용** |
| lease token 이 이미 재선점됨 | 완료 실패 + 전체 롤백 |
| `release` (일시적 사유) | **`attempt_count` 유지** — 되돌리지 않는다 |
| timeout / parse 오류 / unsupported media | **즉시 `FAILED`** |
| S3·ETag·기타 미분류 오류 | **`PENDING` 재큐** → 3회 소비 후 sweep 이 `FAILED` |

최대 시도 횟수는 3 이다. 이 계약은 `ai_jobs` 장부도 같다 — 구현은 `operation/PostgresAiJobLedger` 와
`coaching/analysis/app/AnalysisWorker`, 실 DB 검증은 `AiJobLedgerIT` 다. 이 계약을 처음 지키던 옛 `external_operations`
선점(`ExternalOperationClaimer`)과 그 검증(`ExternalOperationIT`)은 옛 큐 워커와 함께 지웠다(SOMA-1140).

`ai_jobs` 장부에는 lease 연장(`AiJobLedger.extendLease`)이 하나 더 있다. 토큰이 그대로인 `running` 작업의 시한만 뒤로 밀고
상태·시도 수·토큰은 그대로 둔다. 조건이 맞지 않으면 아무것도 바꾸지 않고 거짓을 돌려준다. 아직 어느 워커도 부르지 않는다(SOMA-1385 에서
더한다).

옛 표의 모니터링 메타데이터 컬럼(`waiting_since`·`execution_started_at`·`monitoring_*`·실패 분류)은 그대로 둔다. 지금은
아무도 읽거나 쓰지 않는다. 실행 횟수·종료 사건 카운터는 옛 큐 워커와 함께, 상태 표본 게이지와 하루 한도의 옛 표 셈은
SOMA-1330 에서 지웠다. 이전 앱으로 복구할 때 추가 컬럼을 삭제하지 않는다.

### 5-8. 네이티브 SQL 작성 규칙 (실측)

**네이티브 SQL 을 쓰는 모든 곳에 적용된다.**

**① 상태 컬럼에 캐스팅을 붙이지 않는다** (SOMA-462 에서 뒤집힌 규칙이다).

```sql
-- 통과: 컬럼이 text 다
WHERE status = 'running'
-- 실패: 그런 타입이 이제 없다
WHERE status = 'running'::operation_status_t
```

컬럼이 네이티브 enum 이던 시절에는 `'running'::operation_status_t` 로 **써야만** 했고
(`operation_status_t = character varying` 비교를 Postgres 가 거부했다), 읽을 때는 반대로
`kind::text` 를 붙였다. 지금은 양쪽 다 불필요하고, 남아 있으면 타입이 없어 실패한다.
파라미터도 그냥 `?` 로 둔다 — `setString` 이 맞는 타입이다.

**② `Instant` 는 JDBC 파라미터로 바인딩할 수 없다.**

```
PSQLException: Can't infer the SQL type to use for an instance of java.time.Instant.
```

`timestamptz` 컬럼에는 **`OffsetDateTime`** 을 넘긴다(`instant.atOffset(ZoneOffset.UTC)`).
Jackson 직렬화에서는 `Instant` 가 문제없지만 pgjdbc 바인딩에서는 실패한다 — 두 층을 구분한다.

**③ 응답 순서가 뜻을 가지는 곳은 `CASE` 로 못박는다.**

```sql
-- 사전순으로 갈린다: ai_analysis, privacy, terms
ORDER BY consent_documents.type
-- 뜻대로: 약관 · 개인정보 · AI 분석
ORDER BY CASE latest.type WHEN 'terms' THEN 1 WHEN 'privacy' THEN 2 WHEN 'ai_analysis' THEN 3 END
```

컬럼이 enum 이던 시절에는 **선언 순서**가 정렬 순서였고, 그 순서에 뜻이 실려 있었다.
text 가 되면서 사전순으로 갈리므로, 순서가 화면에 보이는 두 곳은 `CASE` 로 옛 순서를
고정했다 — 동의 문서 목록(`PostgresConsentRepository#listLatestDocuments`)과 배우 기억
항목(`PostgresActorMemoryStore#list`). **어긋나도 예외가 나지 않는다** — 순서만 조용히 바뀐다.

⚠ `DISTINCT ON` 이 붙은 질의는 `ORDER BY` 선행 표현식이 자기와 같기를 요구한다. 안쪽에
`CASE` 를 넣으면 `SELECT DISTINCT ON expressions must match initial ORDER BY expressions` 로
거부당하므로, **바깥 질의로 감싸고 거기서 정렬한다.** 안쪽 정렬은 "종류마다 어느 판을
고르는가"를, 바깥 정렬은 "고른 것을 어떤 순서로 보이는가"를 정한다.

**④ DML `RETURNING`은 data-modifying CTE + alias `Tuple`로 읽는다.**

```sql
WITH changed AS (
    UPDATE ...
    RETURNING id, status
)
SELECT id, status FROM changed
```

Hibernate native query는 위 문장을 `Tuple.class`로 실행하고 `row.get("id", UUID.class)`처럼
별칭으로 읽는다. 0행은 빈 목록이고 1행·복합 행도 같은 경로다. 컬럼 순서에 결합하는
`Object[]`는 쓰지 않는다. native bulk 앞의 pending 변경은 `flush`, 뒤의 managed entity는
`clear`·재조회한다
(`src/test/java/com/acttub/actingapi/platform/schema/EntityManagerNativeSqlIT:explicitFlushAndClearPreserveNativeMutationOrderingAndVisibility`).

### 5-9. native SQL 을 JPA 로 옮기는 법

기능 영역(`<모듈>/<이름>`) 하나씩 옮긴다. 옮기는 PR 은 그 영역의 저장소만 고치고 스키마·FK·마이그레이션·API 응답은 바꾸지 않는다.
첫 사례는 `account/transfer` 다(`PostgresTransferCodeRepository`·`GuestTransferCodeJpaRepository`). 매핑을 새로 만든 사례는
`content/support`(UUID PK, `RETURNING` 나누기)·`content/audition`(identity PK, `ON CONFLICT … DO UPDATE`)·`content/blog`
(`INSERT … ON CONFLICT DO NOTHING RETURNING` 나누기)·`content/poster`(`text[]` 칸)이다. native 를
남긴 첫 사례는 `account/portfolio`(다른 기능의 `users` 행 잠금, 지금은 `AccountRowLock` Port 로 잠근다)이고, `DELETE … RETURNING` 을 잠가 읽기와 id 로 지우기로 나눈
첫 사례이기도 하다. `community/community` 는 다른 기능의 표를 조인하는 조회(글·댓글 목록과 하나 읽기)를 native 로 남기고 자기 표만
쓰는 문장을 옮긴 사례다(`CommunityRepositoryIT`). `coaching/memory` 는 문장 대부분이 다른 기능의 표를 함께 봐서 자기 표 둘만
쓰는 문장(칸 읽기·지우기·이관)만 옮겼다(`ActorMemoryRepositoryIT`). `coaching/practice` 는 `practices` 한 표만 쓰는 문장을 옮기고
회차를 화면에 싣는 조회와 작업·영상·사용자를 쓰는 문장을 남겼다(`PracticeRepositoryIT`). `coaching/coach` 는 대화·턴·노트·평가·일지의
자기 표만 쓰는 문장을 옮기고 회차·영상·분석·사용자를 함께 보는 문장과 옛 표를 읽는 문장을 남겼다. 요청이 많은 경로(코치 시작·답·
대화 읽기)는 요청 하나가 보내는 문장과 새로 여는 트랜잭션의 수까지 고정한 사례다(`ConversationRepositoryIT`).

**옮기기 전에 지금 동작을 테스트로 고정한다.** 고정 테스트는 native 구현에서 먼저 통과시키고, 옮긴 뒤 고치지 않고 그대로
통과해야 한다. 이미 있는 통합 테스트가 덮는 것은 다시 만들지 않는다. 문장마다 실제 PostgreSQL 에서 다음을 본다
(예: `TransferCodeRepositoryIT`).

1. 같은 입력에 같은 결과. 경계값(시한과 같은 시각, 없는 id, 0행)과 시각의 정밀도를 넣는다.
2. 잠금 세기. 바깥 연결이 그 행을 `FOR KEY SHARE` 로 먼저 잡고 잠그는 메서드를 부른다. `FOR UPDATE` 는 그 뒤에서
   기다리고, 기다리는 문장이 `pg_stat_activity` 에 남는다.
3. 경합. 같은 행을 다투는 두 요청, 유일성이 걸린 동시 INSERT 처럼 승자를 DB 가 정하는 자리.
4. 포트 메서드마다 나가는 문장의 수와 종류. 테스트 공용 기록기 `support.SqlRecorder` 로 잡는다. 클래스마다 기록기를 따로
   두면 Spring 테스트 컨텍스트가 그만큼 새로 뜬다. 조건부 갱신이 읽고 쓰는 두 문장으로 풀리면
   여기서 드러난다. 문장이 많으면 "종류 표 [잠금]" 으로 줄여 견주면 별칭·열 목록 차이에 흔들리지 않는다
   (`PortfolioRepositoryIT`). UPDATE 의 잠금 세기는 PostgreSQL 이 고친 칸으로 정한다. 부분·표현식이 아닌 유니크 인덱스의 칸
   값을 바꾸면 `FOR UPDATE`, 그 밖에는 `FOR NO KEY UPDATE` 다(`BlogRepositoryIT`·`PosterRepositoryIT`).
   포트가 영향 행 수를 내지 않으면 같은 트랜잭션 안에서 `pg_stat_xact_user_tables` 의 넣은·고친·지운
   행 수를 부르기 앞뒤로 읽어 차이를 본다. 그 뷰에는 그 연결이 아직 내보내지 않은 앞 트랜잭션의 수도 섞여 있다
   (`AuditionRepositoryIT`). 요청이 많은 경로는 요청 하나(MockMvc)가 보내는 문장과 새로 여는 트랜잭션의 수도 고정한다. 트랜잭션은
   테스트 설정에 `TransactionExecutionListener` 빈을 두면 Spring Boot 가 트랜잭션 관리자에 붙이므로, `afterBegin` 에서
   `isNewTransaction()` 인 것을 스레드별로 센다(`CoachStoreFixture`).
5. 설정(properties·`@Import`)이 다른 `@SpringBootTest` 마다 Spring 컨텍스트가 하나씩 더 떠 테스트 JVM 힙을 차지한다. 한 영역의 고정
   테스트는 설정을 한 곳에 두어 컨텍스트 하나를 함께 쓴다(`@ChallengeStoreTest`, `@CoachStoreTest`).

**매핑을 새로 만들 때**: 엔티티를 `<모듈>/<이름>/schema` 에 두고, `ActingApiApplication` 의 `@EntityScan` 목록과
`PackageLayerTest` 의 층 목록에 더하고, `EntityMappingIT` 의 대기 목록에서 뺀 뒤 옮긴다. 앱이 만드는 UUID
PK 는 `AppGeneratedUuidEntity` 를 잇고 `allActiveAppGeneratedIdsUsePersistOnSave` 에 더한다. DB 가 매기는 identity PK 는
`@GeneratedValue(strategy = IDENTITY)` 이고 HQL insert 가 id 를 빼고 낸다. `text[]` 칸은 `String[]` 에
`@JdbcTypeCode(SqlTypes.ARRAY)`·`columnDefinition = "text[]"` 로 매핑하고 원소 순서를 지킨다(`AppPosterEntity`).

**모양마다 옮기는 법**

- 매개변수: 시각은 `Instant` 를 그대로 넘긴다. §5-8 ② 의 `OffsetDateTime` 변환은 native 에만 필요하다. 나노초는 native 와
  같게 마이크로초로 반올림된다. native 의 `CAST(:x AS text) IS NULL OR x = CAST(:x AS text)` 는 JPQL `:x is null or c.x = :x`
  로 쓰면 null 도 그대로 된다. `CASE WHEN :flag THEN …` 의 boolean 매개변수는 HQL 이 술어로 받지 않아 `case when :flag = true then …`
  으로 쓴다(`revision + case …` 같은 열 증감은 한 문장 그대로다). `LIMIT :n` 은 Spring Data `Limit` 으로 넘기고 `fetch first ? rows only` 로 나간다. native 의
  `now()` 는 HQL `instant` 로 쓴다. `current_timestamp` 로 나가 같은 트랜잭션 시작 시각이 된다(`PortfolioRepositoryIT`).
- 읽기: 칸 몇 개만 읽는 조회는 `select new <저장소>$<record>(…)` 로 record(클래스 기반 DTO)에 받는다
  (`ScriptLineJpaRepository.Reading`). Spring Data 인터페이스 프로젝션은 칸을 읽을 때마다 프록시를 거쳐 CPU 를 쓴다. 대본 310줄의
  회차 상세에서 호출 하나의 CPU 가 record 의 약 4배였다(SOMA-1195). 배열 칸도 생성자에 `UUID[]` 그대로 온다. 이름만 아는
  함수(`regexp_replace` 등)는 형이 `Object` 라 생성자를 못 찾으니 `cast(… as String)` 으로 감싼다(`cast(… as varchar)` 로
  나간다). jsonb 를 글로 읽던 `CAST(칸 AS text)` 는 `@JdbcTypeCode(SqlTypes.JSON)` 을 붙인
  `String` 칸으로 같은 글이 온다(SQL NULL 은 `null`, JSON null 은 글자 `null`, `ReadingExampleEntity`). 서브쿼리의 `ORDER BY …
  LIMIT 1` 은 HQL `order by … limit 1` 로 쓰고 `fetch first 1 rows only` 로 나간다.
- 잠금: `@Lock(LockModeType.PESSIMISTIC_WRITE)` 나 `find(…, PESSIMISTIC_WRITE)`. §5-2 의 방언 덕에 `for update of <별칭>` 으로
  나간다. 잠그는 조회에는 잠글 표 하나만 둔다. 조인이 있으면 Hibernate 가 잠금 절을 빼거나(left join) select 절에 칸이 나온
  표를 잠근다(inner join. 대본과 줄을 조인해 줄의 칸만 고르면 `for update of <줄 별칭>` 이다). 그래서 한 표를 잠그면서
  조인한 다른 표의 칸을 읽는 문장(`… JOIN … FOR UPDATE OF s`)은 HQL 로 같게 나오지 않는다. 그 칸을 select 절 서브쿼리로
  읽으면 잠금 절 생성이 `AssertionError` 다(Hibernate 7.4.15). where 절 서브쿼리는 된다. 이런 문장은 native 로 둔다
  (`PostgresMemorizationRepository#set`). FK 로 늘 맞는 조인이 잠그는 조회에 붙어 있고 그 칸을 쓰지 않으면 조인을 빼고 자기
  표만 잠근다(`PostgresCommunityRepository#deleteComment` 는 작성자 이름을 읽던 `users`·`user_profiles` 조인을 뺐다). 다른
  기능의 표를 잠그는 문장은 §5-1 의 주인 규칙에 따라 그 기능의 Port 를 부르거나 native 로 둔다.
  Port 가 없어 native 로 두면 목록에 `남김:` 줄을 쓰고, `table-owner-read-only.txt` 의 그 줄은 남는다
  (`DeletedPracticeVideoPurge` 의 `videos` 행 잠금).
- 배열: native 의 `:x = ANY(칸)` 은 HQL 에 없다(`any(…)` 는 `bool_or` 집계로 풀린다). `array_contains(칸, :x)` 는 매개변수를
  `varchar` 배열로 감싸 `text[] @> varchar[]` 연산자가 없다고 실패한다. `array_position(칸, :x) > 0` 이 같은 행을 고른다. 칸에
  NULL 원소가 없을 때만 같다(`PostgresPosterRepository#live`).
- `UNION ALL`: HQL 에 있다. 정렬이 합친 전체에 걸려야 하면 하위 조회로 감싼다 — 감싸지 않은 `… union all … order by` 는
  정렬을 마지막 갈래의 괄호 안에 넣어 낸다. 갈래 안의 `cast(null as UUID)` 는 Hibernate 7.4 가 해석하지 못하므로
  (`NoSuchElementException`) 맨 `null` 을 쓴다(SQL 에서 앞 갈래의 형을 따른다). converter 로 매핑한 칸을 문자열 칸과 견줄 때는
  `cast(칸 as String)` 이 `cast(… as varchar)` 로 나간다. 빈 목록을 받은 `in :목록` 은
  `1=0` 으로 나가 0행이고 문장은 그대로 나간다. FROM 없는 `select (하위 조회) + (하위 조회)` 도 된다.
- 넣는 값의 하위 조회·null 매개변수: HQL `insert … values (…, coalesce(:x, (select … from 같은엔티티 r where r.id = :root)), …)` 는
  그대로 나간다(`PracticeJpaRepository#insert`). native 의 `CAST(:x AS uuid)`·`CAST(:x AS text)` 는 HQL 이 칸 형을 알아 필요 없다.
  `CASE WHEN CAST(:b AS boolean) IS NULL … WHEN CAST(:b AS boolean) …` 는 `case when :b is null … when :b = true …` 로 쓰고
  매개변수가 두 번 묶인다. `bpchar` 칸은 `@JdbcTypeCode(SqlTypes.CHAR)` 와 `columnDefinition = "char(n)"` 을 함께 준다.
- 조건부 UPDATE·DELETE: `@Modifying @Query` JPQL 한 문장으로 옮기고 영향 행 수를 그대로 쓴다. 같은 표의 다른 행을 보는
  `NOT EXISTS` 상관 서브쿼리도 HQL UPDATE 안에 그대로 나간다. 엔티티를 읽고 고쳐 저장하거나
  Spring Data `deleteBy…` 로 바꾸지 않는다. 읽고 쓰는 두 문장이 되면 경합에서 뜻이 달라진다. `@Modifying` 에는
  `flushAutomatically = true, clearAutomatically = true` 를 붙인다(§5-4 ④).
- `ON CONFLICT`: HQL `insert … values … on conflict [대상] do nothing | do update set … = excluded.…` 는 원본과 같은 꼴로
  나간다. `on conflict on constraint <이름>` 도 그대로 나간다. 대상 없는 `on conflict do nothing` 도 그대로 나가서 부분·표현식 유니크 인덱스 어느 쪽과 겹쳐도 0행이다. `do update set`
  의 오른쪽에 엔티티 칸 이름을 그대로 쓰면 이미 있는 행의 값이다(`case when status = excluded.status then updatedAt else
  excluded.updatedAt end`, `LineMemorizationJpaRepository#upsert`). 엔티티에서
  `insertable = false` 인 칸도 HQL insert 로 값을 넣는다. `insert … select … on conflict do update` 는 Hibernate 가 풀지 못한다.
- `RETURNING`·데이터를 바꾸는 CTE: HQL 에 없다. UPDATE 는 JPQL UPDATE 뒤 같은 트랜잭션에서 다시 읽는다(고친 행은 이
  트랜잭션이 잡고 있다). 영향 행 수가 0 이면 다시 읽지 않는다. 문장이 하나 는다(`PostgresSupportInquiryStore#setStatus`,
  두 운영자 경합은 `SupportInquiryStoreIT`). `INSERT … ON CONFLICT DO NOTHING RETURNING`(데이터를 바꾸는 CTE 로 감싼 꼴 포함)도
  같다. 앱이 정한 id 로 HQL insert 를 하고 영향 행 수가 1 이면 같은 트랜잭션에서 그 id 로 다시 읽는다(`PostgresBlogRepository`).
  같은 키를 함께 넣는 경합(뒤의 것이 앞의 커밋을 기다렸다가 0행)과, 함께 같은 값으로 고치는 경합(`NOT EXISTS` 는 둘 다 지나고 뒤의
  것이 유니크 위반)은 전후 같다(`BlogRepositoryIT`·`PosterRepositoryIT`). 고치는 경합의 유니크 위반은 저장소가 그 제약 이름으로
  알아보고 0행과 같게 돌려준다(`platform/persistence/UniqueViolation`). DELETE … RETURNING 을 "키를 읽고 같은 조건으로 지우기"로 나누지 않는다. 사이에 들어온 행을 키
  없이 지운다. 잠가 읽은 행을 id 로 지우거나 native 로 둔다. 잠가 읽기는 읽은 행을 다른 트랜잭션의 지우기·고치기에서 지킬 뿐이라,
  조건에 맞는 행이 새로 들어올 수 있으면 그것을 따로 막아야 한다. `PostgresPortfolioRepository#beginPhoto` 는 앞서 잡은 부모
  행(`portfolios`)의 `FOR UPDATE` 가 자식 INSERT 의 FK 잠금을 막아서 이 꼴로 옮겼다(`PortfolioRepositoryIT` 가 기다리는 INSERT 로
  보인다). 주기 작업의 치우기처럼 읽은 뒤에 조건에 든 행을 다음 차례가 다시 고르는 곳은 따로 막지 않는다
  (`PostgresCommunityImageRepository#sweepUnattached`). 읽은 행이 없으면 지우지 않고, 있으면 문장이 하나 는다. 남길 id 목록을
  `not in :목록` 으로 거를 때 목록이 비면 거르지 않는 조회를 따로 부른다(`PostgresCommunityRepository#replaceImages`).
- 한 문장으로 두는 집계 조회: `LEFT JOIN LATERAL (… ORDER BY … LIMIT 1)` 은 HQL `left join lateral (… order by … limit 1) 별칭`,
  `string_agg(x, 구분자 ORDER BY y)` 는 `listagg(x, :sep) within group (order by y)`, `count(*) FILTER (WHERE …)`·`count(DISTINCT x)`·
  `ILIKE … ESCAPE`·select 절의 `exists (…)` 는 그대로 쓴다. 서브쿼리가 고르는 칸과 조인 유도 표의 칸에는 `as 이름` 을 붙인다
  (`ScriptJpaRepository#overview`·`#cards`, `ReadingSessionJpaRepository` 의 카드 조회). 요청이 많은 경로의 조회는 이렇게 옮겨
  문장 수를 그대로 둔다 — 행마다 저장소 메서드를 부르는 꼴로 풀지 않는다.
- `UPDATE … FROM 다른 표` 는 where 절 서브쿼리로 쓴다(`ScriptUploadJpaRepository#linkToScript`). `DELETE … USING` 은 `in (서브쿼리)`
  로 쓴다(`LineMemorizationJpaRepository#deleteOfScript`).
- HQL 에 없어 native 로 두는 문장: `SET LOCAL …`·`SET CONSTRAINTS …`, 조인한 표 가운데 하나만 잠그는 `FOR UPDATE OF 별칭`,
  `DISTINCT ON`, 두 표를 한 문장으로 고치는 CTE, 새 행이 들어오는 것을 잠금으로 막지 못하는 자리의 `DELETE … RETURNING`
  (`PostgresScriptRepository#delete`).
- 작업을 집는 문장(`UPDATE … WHERE id = (SELECT … ORDER BY … LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING …`): 잠가 읽기와 임대
  적기 두 문장으로 나눈다. 잠가 읽기는 `@Lock(PESSIMISTIC_WRITE)` 에 `@QueryHints(@QueryHint(name =
  "jakarta.persistence.lock.timeout", value = "-2"))` 와 `Limit.of(1)` 을 주면 `… fetch first ? rows only for update of <별칭>
  skip locked` 로 나간다. 잠근 행은 트랜잭션이 끝날 때까지 다른 워커가 건너뛰므로 읽은 값(시도 수)에서 계산한 값이 방금 쓴
  값이다. 집을 것이 있을 때 문장이 하나 늘고 없을 때는 같다(`PostgresPronunciationReportRepository#claimNext`, 선점과 두 워커
  경합은 `PronunciationReportRepositoryIT`).
- 배열 칸: 칸에 값이 들었는지 보는 `x = ANY(배열 칸)` 은 HQL 에 없다. `array_contains(배열 칸, x)` 로 쓰면 `배열 칸@>array[x]`
  로 나가고 고르는 행이 같다(x 가 NULL 이면 둘 다 고르지 않는다). 두 배열이 겹치는지 보는 `&&` 는 `array_overlaps` 로 그대로
  나간다(`ReadingRecordingJpaRepository#myLineText`). `text[]` 칸에 문자열 매개변수를 견줄 때는 `array_position` 을 쓴다
  (`AppPosterJpaRepository`).
  그 칸에 `array_contains` 를 쓰면 `text[] @> varchar[]` 연산자가 없어 실패한다. `array_position` 은 값이 없을 때 NULL 이
  아니라 0 을 돌려준다(`coalesce(array_position(…),0)`). 그래서 "아직 없으면" 은 `= 0` 으로 쓴다. `array_append(칸, x)` 는
  `칸||?` 로 나간다(`ChallengeEntryJpaRepository#appendShareFrameKey`, `EntryShareFrameStoreIT`).
- 권고 잠금 `SELECT 1 FROM pg_advisory_xact_lock(…)`: FROM 절의 함수는 HQL 이 받지 않는다. `select pg_advisory_xact_lock(…)` 로
  쓰면 같은 잠금이다(`ReadingVoiceCacheJpaRepository#lockUntilCommit`). FROM 없는 `select exists (…) and not exists (…)` 와 행 값
  비교 `(a, b) < (c, d)` 는 그대로 나간다.
- JSON 을 만들고 고치는 연산: Hibernate 의 JSON 함수는 tech preview 라 앱 설정에서 꺼져 있다. native 로 둔다. 값 하나를 통째로
  넣는 것(`CAST(:x AS jsonb)`)은 JSON 칸에 `JsonNode` 매개변수를 넘기는 HQL 로 같다. Java `null` 은 SQL NULL 이 되므로 JSON
  null 을 넣던 자리는 `JsonNodeFactory.instance.nullNode()` 를 넘긴다(`PostgresPracticeAnalysisStore#complete`, `AnalysisStoreIT`). 칸을 `String` 으로
  매핑했으면 글 매개변수를 그대로 넘긴다(`ReadingPronunciationReportJpaRepository#complete`). 이때 JSON null 은 글자 `null` 을 넘기면
  된다(`CoachNoteJpaRepository#insert`, `CoachNoteRepositoryIT` 가 `jsonb_typeof` 로 본다). `on conflict … do update set 칸 = '[]'` 처럼
  JSON 칸에 글 리터럴을 대입하는 것도 그대로 나간다.
- 읽기 잠금: `@Lock(PESSIMISTIC_READ)` 는 `for share of <별칭>` 으로 나간다(`ChallengeEntryJpaRepository#lockForRead`). 잠금
  절은 스칼라 투영(`select new …`)에도 붙고, 건너뛰는 잠금도 같다(`ChallengeEntryJpaRepository#lockExhaustedModeration`,
  잡힌 행을 건너뛰는 것은 `EntryModerationStoreIT`).
- 값 목록 칸(변환기가 붙은 enum): 조건에 `e.status <> DELETED` 처럼 상수 이름을 따옴표 없이 쓰면 `status<>'deleted'` 글자로
  나간다. `case … then <상수>` 처럼 형을 짐작할 수 없는 자리에는 매개변수로 넘긴다.
- 있는지 확인: Spring Data `existsBy…` 는 `select <id> … fetch first ? rows only` 로 나가 native 의 `SELECT 1 … LIMIT 1` 과
  고르는 칸이 다르다. 요청이 많은 경로에서는 `@Query("select 1 from …")` 에 `Limit.of(1)` 을 넘겨 같은 꼴로 낸다
  (`NotificationJpaRepository#anyInGroup`).
- 같은 트랜잭션에 그 표를 고치는 native SQL 이 남아 있으면 엔티티가 아니라 값(스칼라 투영)으로 읽는다. 영속성 컨텍스트에 둔
  엔티티는 native 가 고친 뒤 낡은 값을 돌려준다(§5-4 ④, `ChallengeEntryJpaRepository`).
- `UPDATE … FROM (창 함수 서브쿼리)`: HQL 에 `update … from` 이 없다. 상관 서브쿼리로 쓰면 행마다 창 함수를 다시 계산하는
  다른 문장이 되므로 native 로 둔다(`ChallengeSettlement#confirm` 의 순위 매기기).

**native 로 남기는 기준**: HQL 로 쓸 수 없거나, HQL 로 쓰면 나가는 SQL 의 모양·잠금 세기·문장 수·경합 결과가 달라지고 고정
테스트가 그 차이를 받아들이지 못할 때. 남길 때는 옮겨 본 결과(무엇이 달라졌는지)를 PR 에 적는다. §5-1 에서 매핑을 내린 표(옛 연습
흐름의 다섯 표, `upload_intents`)를 쓰는 문장도 남긴다 — 옮기려고 매핑을 되살리지 않는다(`PostgresVideoRepository` 의 예약 장부).

**native 가 남은 자리의 목록**은 `src/test/resources/native-sql-files.txt` 하나다. `NativeSqlInventoryTest` 가 코드와
대조한다. 파일마다 자리 수를 적고, 까닭이 없는 줄은 아직 옮기지 않은 자리라 그 합은 줄기만 한다. 옮기지 않기로 한 자리는
`남김:` 과 까닭을 붙인 줄로 둔다. 영역을 옮기면 그 줄을 빼고 테스트의 상한을 내린다.

## 6. 계약 보존 체크리스트

| # | 항목 | 조치 |
|---|---|---|
| 1 | 오류 포맷 `{"detail": <str>}` | Spring 기본 `ProblemDetail` 을 **반드시** 오버라이드. 본문 모양이 틀린 422 만 `detail` 이 **배열**이고 규칙에 걸린 422 는 코드 문자열이다. `detail` 옆에 형제 필드를 싣는 오류는 **둘뿐**이다(§6-2) |
| 2 | unknown key 정책 | **전역 `FAIL_ON_UNKNOWN_PROPERTIES=true` + 허용 DTO 에만 `@JsonIgnoreProperties(ignoreUnknown = true)`**(§6-3). 반대 방향은 표현 불가 |
| 3 | null 필드 **포함** | `@JsonInclude(NON_NULL)` **전역 사용 금지**(§6-1) |
| 4 | datetime | 전 엔드포인트 `Z` + 마이크로초 6자리(§4). **JDBC 바인딩은 `OffsetDateTime`**(§5-8) |
| 5 | 상태값 표기 | text 컬럼 + CHECK. 종마다 `AttributeConverter`, **`@Enumerated` 금지**(§5-3-1) |
| 6 | refresh 회전 | 소진 토큰 재사용의 전 세션 무효화는 의도된 동작이다 — [account.login 「상태」](../../docs/specs/account/login.md#상태) |
| 7 | 404 | [common.md 「오류 응답」](../../docs/specs/common.md#오류-응답) |
| 8 | S3 presign | **주소는 `S3_ENDPOINT`(Cloudflare R2)이고 경로 방식으로 붙는다.** 비면 AWS 리전 엔드포인트에 고정한다(글로벌 엔드포인트는 신규 버킷에 307) |
| 9 | ffmpeg | 동시 실행 1개 락, 600초 타임아웃, 실패·부재 시 원본 폴백 |
| 10 | 제약명 문자열 의존 | **`consent_documents` 유니크 위반** 판정을 `PSQLException.getServerErrorMessage().getConstraint()` 로 한다. 그래서 `org.postgresql:postgresql` 이 `runtimeOnly` 가 아니라 `api`(`modules/platform/build.gradle.kts`)다 |
| 11 | (은퇴) 테이블 락 획득 순서 | 옛 연습 원장·리포트 원장의 순서였고 두 원장과 함께 지웠다. 번호는 테스트 주석의 `§6 #N` 인용 때문에 당기지 않는다 |
| 12 | canonical JSON | 멱등 replay 는 키 정렬 + 공백 없음 + 한글 raw UTF-8 |
| 13 | `X-Request-Id` 응답 헤더 | 바디만 맞추면 놓친다 |
| 14 | v1 경로 404 | `/summarize`, `/coach/start`, `/coach/reply`, `/report`, `/report/history/{id}` 5개 |
| 15 | 숫자 파싱 | `size_bytes: 12.0`(정수형 float) → **201**, `12.5` → **422** |
| 16 | 게시판은 회원 전용 | `/v2/community/**` 는 SOMA-873 에서 되살아났고 게이트(동의·프로필)를 지난 회원만 쓴다. 0.1.0 전에는 인증이 선택인 유일한 경로였지만 이제 헤더가 없으면 401, 탈퇴한 계정의 토큰은 403 이다([community](../../docs/specs/community/README.md)). 글 사진(V87)은 포트폴리오 사진과 같은 서명 올리기 길이이고 객체 삭제는 정리 장부가 맡는다 |
| 17 | 미처리 예외 500 | `{"detail":"internal_server_error"}` |
| 18 | 5xx `ApiException` | `ApiException.external(...)`·`ApiException.unexpected(...)` 팩토리로만 원인과 함께 만든다 |
| 19 | 클라이언트 판 426 | `ClientVersionFilter` 가 토큰 검증보다 먼저 낸다(§6-5). 행동은 [common.md 「클라이언트 판과 강제 업데이트」](../../docs/specs/common.md#클라이언트-판과-강제-업데이트) |
| 20 | 회원 게이트 | 어느 단계인지는 핸들러의 접근 등급 표시(`@Access`)가 정한다(§6-5). 규칙은 [common.md 「게이트와 보호 기능」](../../docs/specs/common.md#게이트와-보호-기능) |
| 21 | 로그인은 계정을 만들지 않는다 | 계정·신원·동의 행은 가입 제출의 **한 트랜잭션**에서 생긴다(§6-6). 행동은 [account.login](../../docs/specs/account/login.md#규칙제약) |
| 22 | 제공자 장애는 처음 온 사람에게만 | 행동은 [account.login 「예외」](../../docs/specs/account/login.md#예외)(§6-7) |
| 23 | 탈퇴는 200 과 최초 탈퇴 시각 | 탈퇴한 계정의 토큰을 받는 예외 자리는 `CurrentUserService` 다(§6-5). 바깥 호출이 실패해도 200 이고 정리 장부가 다시 시도한다(§6-8). 행동은 [account.withdraw](../../docs/specs/account/withdraw.md#상태) |
| 24 | 저장하는 비밀에는 키 판 접두사 | `uid_hash`·토큰 암호문·정리 장부의 payload 는 `k1:`(전용 키)·`d1:`(`JWT_SECRET` 파생) 로 시작한다. 읽을 때 접두사로 키를 고른다. **접두사 없는 값은 없다**(§6-8) |
| 25 | 게스트의 게이트는 다른 규칙 | 회원의 규칙과 합치지 않는다(`GuestFeature`, §6-9). 규칙은 [account.guest](../../docs/specs/account/guest.md#규칙제약) |
| 26 | 옮겨진 게스트의 사유가 먼저 | 규칙은 [account.guest 「상태」](../../docs/specs/account/guest.md#상태)(§6-9) |
| 27 | 이관은 한 트랜잭션 | 도메인마다의 "주인 바꾸기" 포트는 **자기 트랜잭션을 열지 않는다.** 도중에 실패하면 어느 행의 주인도 바뀌지 않는다(§6-9) |
| 28 | 로그아웃은 멱등 | 행동은 [account.logout](../../docs/specs/account/logout.md#규칙제약)과 [account.notification](../../docs/specs/account/notification.md#규칙제약)(§6-10) |
| 29 | 포트폴리오 공개 조회는 같은 404 | 행동(같은 404, IP 한도, `X-Robots-Tag`)은 [account.portfolio](../../docs/specs/account/portfolio.md#입력출력)(§6-11). IP 의 열쇠는 §6-13 |
| 30 | slug 는 꺼도 남는다 | 글자 규칙은 §6-11. 껐다 켜도 같은 주소라는 행동은 [account.portfolio](../../docs/specs/account/portfolio.md#규칙제약) |
| 31 | 매일 도는 일은 멱등이고 서로를 막지 않는다 | 한 가지가 실패해도 나머지는 돈다(§6-12). 쓰인 이관 코드를 지우는 때는 [account.guest 「상태」](../../docs/specs/account/guest.md#상태) |
| 32 | 회원 자료는 활성 계정에만 쓴다 | 프로필·알림 토글·사진·포트폴리오·푸시 토큰을 쓰는 트랜잭션은 **탈퇴와 같은 `users` 행을 잡고** 상태를 다시 본다. 게이트를 지난 뒤 탈퇴가 끝났으면 쓰지 않는다(응답은 [common.md 「탈퇴와 겹친 쓰기」](../../docs/specs/common.md#탈퇴와-겹친-쓰기))(§6-8) |
| 33 | 객체 키를 DB 에서 먼저 잃지 않는다 | 사진 키를 덮거나 행을 지우는 트랜잭션이 `object_delete` 를 **같은 트랜잭션에서** 정리 장부에 남긴다. 저장소 삭제가 실패해도 요청은 끝나고 장부가 다시 시도한다(§6-8·§6-11) |
| 34 | IP 제한의 열쇠는 방문자 주소다 | `platform/security/ClientAddress` 한 자리가 구한다. **신뢰하는 프록시가 붙인** `X-Forwarded-For` 만 믿고 오른쪽부터 읽는다(§6-13) |

### 6-1. nullable — "null 로 보낼 것" 과 "키를 생략할 것" 이 다르다

두 동작이 있다. **required 인데 `null` 값을 실어 보내는** 필드(예: `AuthUser.email`)와 **optional 인데 항상 포함하는**
필드(예: `Video.purged_at`)다. 같은 이름의 필드가 엔드포인트마다 다르게 동작한다. DTO 를 분리하거나 직렬화를 수동 제어한다.

⚠ **대상 목록을 문서에 적지 않는다** — 도메인이 늘면 낡는다. 스펙에서 뽑는다: 각 컴포넌트의 `required` 에 있으면서
`anyOf` 에 `type: null` 이 섞인 속성이 그 집합이다.

```sh
jq -r '.components.schemas | to_entries[] | .key as $s | .value as $v | ($v.required // [])[]
  | select(($v.properties[.].anyOf // []) | any(.type == "null")) | "\($s).\(.)"' spec/openapi.json
```

`default` 가 붙은 필드는 **`anyOf [T, null]` 과 겹치지 않는다** — default 가 있으면 nullable 로
선언되지 않는다. 대부분 컬렉션 기본값(`[]`)이나 불리언이다.

### 6-2. 오류 계약은 대부분 `openapi.json` 에 없다

스펙이 명시하는 도메인 오류는 셋뿐이다 — `POST /v2/consents`의
`409 consent_document_outdated`, 그리고 `POST /v2/auth/login`·`/v2/auth/signup`의
`409 account_exists_with_different_provider`(본문에 `providers`). 그 밖에 스펙에 적힌 오류는 자동 생성된
validation 422 와 `GET /v2/blog/posts/{slug}` 의 404 뿐이다. 실제 오류는 그보다 훨씬 많다.

**오류 본문은 `detail` 하나다. 형제 필드를 싣는 오류는 둘뿐이다**(`ApiException#with`):

| 오류 | 형제 필드 | 쓰임 |
|---|---|---|
| `403 consent_required` | `pending_consents` — 로그인 응답과 같은 `ConsentDocument` 모양, 전문 포함 | 앱이 그 목록으로 동의 화면을 그린다 |
| `409 account_exists_with_different_provider` | `providers` — 기존 계정의 제공자 이름 | "이미 OO로 가입한 이메일이에요" |

셋째를 더하기 전에 이 표부터 고친다. 홈서버를 끄는 동안 앞단의 점검 Worker가 내는 503 `maintenance`도 `message`·`until`을
싣지만 API가 내는 오류가 아니라 이 표에 없다([common 「점검」](../../docs/specs/common.md#점검)).

**422 는 두 모양이다.** 본문의 모양이 틀린 것(필수 키 빠짐·타입·값 목록 밖·길이 상한)은 `detail` 이
**배열**이고, 규칙에 걸린 것은 다른 오류와 같이 **코드 문자열 하나**다. 선례는 `request_fingerprint_mismatch` 다. 어떤 규칙
코드가 있는지는 각 스펙의 「입력·출력」 표가 정하고, 코드 전체의 집합은 `ErrorContractInventoryTest` 가 판정한다(아래 "숫자를
완료 조건으로 쓰지 않는다"). (네이버 로그인에 `authorization_code`·`code_verifier` 가 빠진 것은 본문의 모양이 틀린 것이라
**배열**이다 — 애플의 `authorization_code_required` 와 다르다.) 클라이언트는 `detail` 이 문자열이면 사유로 가르고 배열이면
자기 버그로 다룬다.

불규칙에 주의한다 — 대부분 snake_case(`upload_not_found`)인데 일부는 공백 포함 문장이다:
`invalid or missing access token`, `rate limit exceeded`, `request is still processing`.

미처리 예외의 500 응답은 `{"detail":"internal_server_error"}`다. 5xx
`ApiException`은 분류와 원인을 빠뜨리지 않도록 `ApiException.external(...)`·
`ApiException.unexpected(...)` 팩토리로만 만든다. 일반 생성자에 500 이상을 넣으면
`IllegalArgumentException`으로 거부한다. 4xx 응답은 기존 생성자를 그대로 쓴다.

**실패 보고.** 실패는 HTTP 상태 코드와 따로 Expected Rejection·External Failure·Unexpected Failure로 가른다(뜻은
[ARCHITECTURE 「용어」](../../docs/ARCHITECTURE.md#용어), 이유는 ADR-025). Expected Rejection 은 보고하지 않고, 나머지
둘은 `platform/observability` 의 Port `FailureReporter.report(...)` 로 보고한다. HTTP 실패는 `ApiErrorAdvice` 가,
예외를 삼키는 워커·어댑터는 그 자리에서 이 Port 를 직접 부른다. Sentry 를 아는 구현은 `SentryFailureReporter`
하나다. 우리가 만든 바깥 의존 예외는 표시 인터페이스 `ExternalFailure` 를 구현하고, `FailureClassifier` 가 원인
예외를 따라가며 그 표시와 남이 만든 네트워크·DB 예외(목록은 그 클래스)를 External Failure 로, 나머지를
Unexpected Failure 로 가른다. `SentryFailureReporter` 는 보고 자리와 예외 클래스가 같은 반복을 프로세스
메모리에서 `SUPPRESSION_WINDOW`(10분) 동안 억제한다 — 재시작하면 초기화되고 인스턴스끼리 공유하지 않는다.
검증은 `FailureClassifierTest`·`SentryFailureReporterTest`·`ApiErrorAdviceTest` 다.

**숫자를 완료 조건으로 쓰지 않는다** — 추출 방식에 따라 흔들린다(동적 502, admin 기본 401,
멀티라인 detail). 인벤토리의 **집합 동등성**으로 판정한다. `ErrorContractInventoryTest` 가 그
자리이며 **지점 수까지 센다.** 운영 경로(`/v2/admin/**`)는 `ADMIN_OPS_TOKEN` 이 있을 때만 등록되므로
(`AdminService.ENABLED_WHEN`) 커밋된 `openapi.json` 에 없고, 그 경로 목록은 `AdminEndpointIT` 가 따로 센다.

⚠ **커버리지를 문자열 유무로 세지 마라.** 짧은 오류 문장이 그것을 품은 더 긴 문장에 부분 일치로 가려(옛
`report already exists`), 덮이지 않은 계약이 덮인 것처럼 보인 적이 있다.

### 6-3. unknown key 정책 — 전역 reject + DTO 별 예외

요청 바디는 전역으로 unknown key 를 거부하고, 로그인·로그아웃·갱신(`AuthDtos`)과 동의 변경(`ConsentDtos`) 요청만 허용한다.
0.1.0 에서 더한 요청 바디(리딩의 등록·수정 포함)는 전부 닫혀 있다.

**전역 `fail-on-unknown-properties: true` + 허용할 DTO 에만
`@JsonIgnoreProperties(ignoreUnknown = true)`.** 지금 허용하는 DTO 는 `git grep -n 'ignoreUnknown = true' -- src/main/java modules` 로 찾는다.

**반대 방향(전역 허용 + DTO 별 거부)은 Jackson 이 표현하지 못한다** — 실제로 시도해 실패했다.
`ignoreUnknown = false` 는 "거부하라" 가 아니라 **"전역 설정을 따르라"** 는 뜻이라 기본값과 다를
바 없고, 예외가 나지 않는다. Spring Boot 기본값은 `false`(무시)라서, **그 기본을 쓰면 거부해야
할 나머지를 닫을 수단이 없다.**

**개수를 박지 말고 코드에서 확인한다** — 이관 중에 이 집합이 7→5 로 바뀐 적이 있다.

`openapi.json` 의 `additionalProperties: false` 는 DTO 마다 붙인 `@Schema(additionalProperties = FALSE)` 에서 나온다. 런타임의
거부와 따로 붙이므로 둘이 어긋날 수 있다 — `SynthesizeRequest`(`POST /v2/reading/voice`)는 런타임에는 모르는 키를 거부하지만
스펙에는 열려 있다. 응답 컴포넌트도 대부분 닫혀 있지만 이 어노테이션이 빠진 것(`LoginResponse` 등)은 열려 있다. 열린 것은
`openapi.json` 에서 `additionalProperties: false` 가 없는 object 스키마로 찾는다.

### 6-4. 관리용 모니터링 경로

`MANAGEMENT_SERVER_PORT`의 기본값은 -1(리스너 비활성)이며, 별도 관리 포트를 켰을 때도
`MONITORING_TOKEN`이 없거나 맞지 않으면 수집을 허용하지 않는다. 관리 토큰은 사용자 인증을
대체하지 않으며, 일반 API 포트와 웹 프록시를 통해 관리 지표나 DB health를 읽을 수 없다.
포트 판정에는 요청의 Host·Forwarded 헤더를 신뢰하지 않는다.

관리 리스너는 인증된 `GET /actuator/prometheus`와 `GET /actuator/health/db`만 제공한다.
기존 `/health`의 응답과 인증 규칙은 유지하고 DB 연결은 별도 관리 health에서 판정한다. `/health`는 준비 완료일 때만
200이고, 서버가 켜져 웜업(`warmup/WarmupRunner`)이 끝나기 전과 꺼지는 중에는 본문 없는 503이다.
관리 포트에서 비즈니스 API·OpenAPI·환경변수 조회를 제공하지 않는다.

HTTP 지표의 경로는 라우트 템플릿 등 범위가 정해진 값만 사용한다. 사용자·세션·External Operation
식별자, 원문 URL, 요청 본문, 토큰은 label로 넣지 않는다. 코치·리포트의 진행 중 HTTP 시간은
서버가 요청을 처리하기 시작한 때부터 응답 처리가 끝날 때까지이며, DB의 `running` 나이나 모델
호출 시간과 구분한다. 관리 경로와 장시간 처리 경로는 일반 API 지연 집계에서 제외한다.

오류 건수와 비율은 처음 관측된 라우트·상태 코드의 첫 요청 묶음도 집계해야 한다.
상태 코드 갈래와 일반/장시간 처리 갈래로 나눈 HTTP 집계 계수를 요청 전에 0으로 준비하고,
라우트별 응답시간 histogram과 구분한다. 상세 라우트의 첫 표본에만 `increase()`를 적용해
새 오류가 사라지는 상태를 허용하지 않는다.

### 6-5. 클라이언트 판과 회원 게이트

> 제품 규칙의 정본: [common.md](../../docs/specs/common.md) 「게이트와 보호 기능」·「클라이언트 판과 강제 업데이트」(판정 순서, 게이트 밖 경로 표, 426 문장, `account_deactivated` 의 예외), [account.consent](../../docs/specs/account/consent.md)·[account.profile](../../docs/specs/account/profile.md)(동의·프로필 게이트가 세는 것)

- **426** 은 `platform/security/ClientVersionFilter` 가 토큰 검증보다 먼저 낸다. 헤더를 보지 않는 경로는
  `ClientVersionFilter#shouldNotFilter` 한 곳에 있다. 경로 템플릿을 붙이는 `RoutePatternFilter` 는 이 필터보다 앞이라
  426 요청도 지표 `uri`·로그 `route` 에 부른 경로가 남는다.
- **버전 헤더를 로그·지표에 싣는 값**은 `platform/observability/ClientLabel` 이 줄인다 — `app`·`web` 에 숫자 마디 버전이
  붙은 꼴만 그대로, 그 밖은 `other`, 없으면 `none`. 받은 글자를 그대로 싣지 않는다. 요청 로그의 `client` 칸은 이 값이다.
  이 꼴만으로는 값 종류가 묶이지 않으므로(수조 가지, 헤더는 로그인 없이 누구나 보낸다) `acttub.http.requests.by.client`
  지표는 `HttpRequestMetrics` 가 프로세스마다 처음 본 값을 `CLIENT_LIMIT` 가지까지만 제 이름으로 세고, 그 뒤의 새 값은
  `other` 로 센다(§6-4 의 범위가 정해진 label).
- **회원 게이트**는 핸들러의 접근 등급 표시(`platform/security/Access`, 등급은 `AccessLevel`)와 `AccessGate` 다.
  `ConsentGateInterceptor` 가 표시를 읽어 그 단계를 세우고, 경로를 적는 표는 없다. 컨트롤러에 붙인 표시가 그 핸들러 전부의
  등급이고 메서드의 표시가 이긴다. 표시는 핸들러가 받는다고 적은 메서드에만 적용하고, Spring 이 GET 핸들러에 맡기는 `HEAD` 와
  핸들러 없는 `OPTIONS` 는 `/v2` 아래에서 보호 기능으로 닫는다. 표시가 없는 핸들러는 `HandlerAccessLevelTest` 가 실패시킨다. common.md 의 표와 표시는
  같이 바꾼다. 핸들러마다의 판정(동의 게이트, 토큰 검증, 버전 헤더)은 `src/test/resources/handler-access-table.txt` 에 있고
  `HandlerAccessTableTest` 가 코드와 대조한다. 회원과 웹 게스트(§6-9)는 같은 `AccessGate#gatedUser` 가 주체를 보고 가른다.
- 공개 조회에서 `Authorization` 을 검증하지 않는 자리는 `AccessTokenFilter#shouldNotFilter` 다. 제공자가 부르는
  `/v2/auth/providers/*/disconnect` 도 여기서 뺀다 — 카카오는 `Authorization: KakaoAK <어드민 키>` 를 싣는데, 그것을
  액세스 토큰으로 검증하면 알림이 전부 401 이 된다.
- `account_deactivated` 의 `DELETE /v2/me` 예외는 `CurrentUserService` 에 있다.
- **고지**(동의 문서와 가르는 규칙은 account.consent): 개인정보 처리방침은 `consent_documents` 의 행이 아니라 배포에 든 고정 파일
  (`consent-docs/privacy_policy.md`)이고 `GET /v2/consents/notices` 가 전문을 내준다. 판을 올리는 절차는
  `consent-docs/README.md` 다.

### 6-6. 로그인과 가입 제출

> 제품 규칙의 정본: [account.login](../../docs/specs/account/login.md)(로그인 응답의 두 갈래, 계정을 찾는 순서, 자격 값, 가입 토큰의 수명과 내용, 가입 제출, 분당 한도, 리프레시 30일)

- **자격 칸**(`platform/web/CredentialField`)은 로그인의 `provider` 말고 전부(`id_token`·`authorization_code`·
  `code_verifier`·`redirect_uri`·`state`), 가입 제출의 `signup_token`, 갱신·로그아웃의 `refresh_token`, 옮기기의
  `code`, 푸시 토큰의 `token`, PG 심사 로그인의 `password` 다. 이 표시가 하나라도 붙은 요청 본문의 422 배열은: 빠진 칸의 `input`(본문 전체가
  실리는 자리)에 **선언된 칸 가운데 자격 값이 아닌 것만** 싣고(이름을 잘못 쓴 `idToken` 같은 모르는 키도 뺀다),
  자격 칸 자체와 모르는 키의 `input` 은 `"[redacted]"` 다(`RequestBodyTreeValidator`, `CredentialInputContractIT`).
- **가입 토큰**(`account/auth/app/SignupTokens`)은 JWE `dir`+`A256GCM` 이다. 키는 `JWT_SECRET` 에서 용도를 못박아
  뽑는다.
- `POST /v2/auth/signup` 은 계정·신원·동의 행을 **한 트랜잭션**에서 만든다. 결정의 확인이 먼저라 빠진 것이 있으면
  어떤 행도 생기지 않는다.
- **접속일**(`user_active_days`, V41)은 리프레시 토큰을 저장하는 두 자리(`PostgresAuthRepository#issueRefresh`·`#rotate`)가
  **같은 트랜잭션**에서 `ON CONFLICT DO NOTHING` 으로 남긴다. 탈퇴한 계정은 고르지 않지만 `users` 행을 잠그지 않는다 —
  갱신은 토큰 행을, 탈퇴는 `users` 행을 먼저 잡으므로 여기서 `users` 를 잠그면 서로 기다린다. 대신 탈퇴가 토큰을
  폐기한 **뒤에** 접속일을 지운다(§6-8): 같은 토큰을 잡은 갱신이 먼저 커밋되면 그 줄까지 지워진다.
- 로그인과 가입 제출의 IP 한도는 키가 다르다.

### 6-7. 제공자와 연결 끊기 알림

> 제품 규칙의 정본: [account.login](../../docs/specs/account/login.md)(켜 둔 제공자와 400·503, 제공자 목록, 이메일 검증 근거, 네이버·애플의 토큰 교환, 연결 끊기 알림의 응답·401·503)

- **켜 둔 제공자**(`integration/oidc/ProviderRegistry`): `AUTH_ENABLED_PROVIDERS`(기본 `google,apple`). 언제 켜는지는
  [account.login](../../docs/specs/account/login.md#규칙제약).
- 카카오의 이메일 검증은 사용자 정보 API(어드민 키, `target_id` = `sub`)로 묻는다. 네이버의 `@naver.com` 판정은
  `account/auth/domain/NaverEmail` 이다.
- **네이버는 서버가 코드를 교환한다**(SOMA-528 결정 I-5): `POST https://nid.naver.com/oauth2/token` 에
  client secret 과 함께 보내 받은 `id_token` 을 JWKS(`https://nid.naver.com/oauth2/jwks`, 발급자
  `https://nid.naver.com`, `aud` = 우리 Client ID)로 검증한다. 함께 받은 refresh token 은 암호화해
  `user_identities.naver_token_encrypted` 에 두고 로그인마다 새 값으로 바꾼다.
- **애플 authorization code**: 이메일 겹침 409 를 먼저 가르므로 409 로 끝날 요청에는 코드를 쓰지 않는다. 바꿔 온
  값은 가입 토큰에 실려 가입 제출 때 `apple_token_encrypted` 로 저장된다. 교환과 폐기의 `client_id` 는 ID 토큰의
  `aud` 다. 토큰이 없는 기존 애플 회원의 채우기가 실패하면 애플의 무응답은 삼키지 않고 보고한다
  (`AuthService.keepProviderToken` — 계속 못 채우면 탈퇴 때 폐기할 토큰이 없다). 이미 쓰인 코드 같은 예상된 거절은
  보고하지 않는다.
- **애플 팀 이전**(SOMA-1245, V113): 보내는 팀이 받은 이전용 ID 는 `user_identities.apple_transfer_sub`(값이 있으면 유일), 받는 팀
  sub 로 바꾼 시각은 `apple_transferred_at` 이다. 받기·바꾸기는 `account/auth/app/AppleTransferService` 가 하고 운영자가
  `/v2/admin/apple-transfer/*` 로 한 묶음씩 부른다(경로는 `AdminService.ENABLED_WHEN` 을 지려고 content 에 있다). 애플 호출은
  `integration/oidc/AppleUserMigrationClient` 뒤에 있고 행 하나가 트랜잭션 하나다(§5-4). 사용자별 거절(`AppleMigrationRejected`)은
  사유별로 세기만 하고, 무응답은 세고 보고하며, 키 설정 오류는 그 묶음을 503 으로 멈춘다. 새 sub 가 다른 애플 신원에 있으면 덮지
  않는다. 로그인의 이전용 ID 연결은 `AuthRepository#adoptTransferredAppleIdentity` 이고, 그 로그인의 코드로 애플 토큰을 받는 팀
  토큰으로 바꾼다(`keepProviderToken`). 일괄로 바꾼 신원은 보내는 팀 토큰을 그대로 둔다. 탈퇴는 이전용 ID 도 비운다.
- **연결 끊기 알림**(`POST /v2/auth/providers/{naver|kakao}/disconnect`): 응답 코드는 제공자가 정한다 — 카카오는
  사용자 정보가 없어도 200 으로 답하라고 하고 다른 응답은 발송 실패로 본다.
  - 네이버(개발가이드 §4.4): 폼으로 `clientId`·`encryptUniqueId`·`timestamp`·`signature`. 키는
    `MD5(client secret)` 앞 16바이트, 서명은 `HmacSHA256("clientId=…&encryptUniqueId=…&timestamp=…")` 의
    URL-safe Base64, 식별자는 `base64(iv + AES128/CBC/PKCS5)` 다. MD5·CBC 는 네이버가 정한 규격이다.
  - 카카오(연결 해제 웹훅): `app_id`·`user_id`·`referrer_type` 과 헤더
    `Authorization: KakaoAK <기본 어드민 키>`. 이 웹훅에는 서명이 없어 **어드민 키의 일치가 검증의 전부다.**
  - ⚠ 값을 **본문에서 직접 푼다.** `RequestBodyCachingFilter` 가 본문을 미리 읽어 두기 때문에 컨테이너가 폼
    값을 파싱하지 못한다(`getParameter` 에는 쿼리 문자열만 남는다). MockMvc 는 이 차이를 가리므로
    `ProviderDisconnectCallbackIT` 는 실제 포트로 부른다.
- 바깥 호출은 전부 `integration/oidc` 의 포트(`AppleTokenClient`·`KakaoUserClient`·`NaverTokenClient`) 뒤에
  있고 테스트는 스텁으로 바꾼다. 코드·토큰·제공자 ID 는 로그에도 예외 메시지에도 싣지 않는다.

### 6-8. 탈퇴

> 제품 규칙의 정본: [account.withdraw](../../docs/specs/account/withdraw.md)(응답, 파기·가명처리·남기는 것, 보관 동의, 제공자 해제, 신원 해시의 쓰임), [common.md](../../docs/specs/common.md) 「탈퇴·삭제」

- **한 트랜잭션**(`PostgresProfileRepository#withdraw` 가 연다)에서 파기와 상태 전환을 한다. 순서는
  `account/auth/app` 의 `AccountErasureSequence#close` 와 `AccountErasureStep` 에만 있고, 테이블은 주인 기능이
  `AccountErasure` 를 구현해 고친다(ADR-040). 구현은 트랜잭션을 열지 않는다. 구현은 주인 기능의 `adapter/db`(작업 장부는 `operation`)에 있고
  (`Postgres…AccountErasure`, 계정 행은 `PostgresAccountDeactivation`). 객체 삭제는 주인마다 자기 자리에서 행을 지우거나
  키를 비우기 전에 키를 읽어 정리 장부에 올린다(주인마다 장부 한 행). 요청이 내는
  문장의 순서와 테이블마다의 결과는 `AccountLifecycleFreezeIT` 의 기준 파일이 고정하고, 구현 하나가 실패하면 전부 되돌아가는
  것은 `AccountErasureRollbackIT` 가 본다. 무엇을 지우고 남기는지는
  [account.withdraw](../../docs/specs/account/withdraw.md#규칙제약)와 영역 표(연습·리딩·챌린지)가 정본이다. 구현만의 것:
  `users.nickname=NULL`(I-3 예외), 진행 중 `external_operations`·`ai_jobs` 의 lease 떼기(0.1.0 작업은 결과 본문도
  비운다), 0.1.0 영상의 `purged_at`, `practice_feedback` 의 시트 재전송 예약(`sheet_seq`),
  챌린지 자료 정리(`PostgresChallengeAccountErasure` — 밀린 마감 집계를 먼저 한다(`PendingSettlement`, 구현 `PostgresChallengeWithdrawal`), §6-20).
- **신원 행은 지우지 않는다.** `uid_hash` 만 남긴다(`ck_user_identities_uid_or_hash`). 값은 `platform/security/AccountSecrets#identityHash`
  가 만들고(조회 후보는 `#identityHashCandidates`), 운영 셸로 같은 값을 내는 계산은
  [RETENTION-REVOCATION 2단계](../../docs/deploy/RETENTION-REVOCATION.md#2-옛-계정을-해시로-찾는다--본인-확인)에 있다. 둘이 같음을
  `AccountSecretsTest` 가 고정한다.
- **영상 객체**는 옛 예약 장부(`upload_intents`)와 0.1.0 보관함(`videos`)의 키를 함께 모은다(`VideoRetention`, 구현
  `PostgresVideoRetention`. 탈퇴 3년 뒤의 파기도 이것을 부른다) — 보관함 영상의
  **포스터**(`videos.poster_key`, V23)도 함께다. 포스터 워커는 붙일 때 같은 `users` 행을 잡으므로 탈퇴가 키를 모은 뒤에
  붙는 포스터는 없다([practice.library](../../docs/specs/practice/library.md)). 남길지는 [account.withdraw](../../docs/specs/account/withdraw.md#규칙제약)가 정하고 `MediaRetention#granted`(구현은 `account/consent` 의 `PostgresMediaRetention`)가 판정한다.
- **리딩 자료는 같은 트랜잭션에서 행째 지운다**(`PostgresReadingAccountErasure`, §6-14). 회차 평가
  (`reading_session_ratings`)도 회차와 함께 행째 지운다 — 노트 평가처럼 한 줄만 비우고 남기지 않는다. 보관 동의가
  있으면 녹음 행을 남기고 `reading_session_id`·`line_id` 를 NULL 로 비운 채 `user_id` 를 유지해 3년 파기가 지우고,
  없으면 행(음성과 **전사**)을 지우고 객체 키를 장부(`reading_recording_delete`)에 올린다. 지우기 전에 그
  사람의 `scripts`·`reading_sessions` 행을 `FOR UPDATE` 로 잡는다 — 리딩의 쓰기가 같은 행을 잡으므로 겹쳐도
  순서가 정해진다(먼저 온 쓰기는 함께 지워지고, 늦게 온 쓰기는 없는 행을 보고 404 다).
- **탈퇴와 겹친 쓰기**: 게이트의 계정 상태 확인은 요청의 앞머리에서 끝나므로, 회원 자료를 쓰는 트랜잭션
  (프로필 저장·알림 토글·프로필 사진·포트폴리오·푸시 토큰 등록·연습 파트너 모집 글)은 **탈퇴가 잡는 것과 같은 `users` 행을
  `FOR UPDATE` 로 잡고 활성인지 다시 본다**(`PostgresProfileRepository#lockActive`,
  `PostgresPortfolioRepository#lockOrCreate`, `PostgresPushTokenRepository#register`,
  `PostgresPartnerRecruitmentRepository#create`). 잠그는 문장은 한 곳에 있다:
  `account/auth/app` 의 `AccountRowLock`(구현 `PostgresAccountDeactivation`, 계정을 닫는 쪽과 같은 문장)을 각 기능이 부른다.
  탈퇴한 계정의 행도 잠근 뒤 활성이 아님을 본다. 탈퇴는 `users` 행을 남기므로
  FK 는 뒤늦은 쓰기를 막지 못한다 — 이 확인이 없으면 파기한 이름·생년월일이 다시 차고 지운 포트폴리오 행이
  되살아난다. 쓰기가 먼저면 탈퇴가 그 뒤에 파기하고, 탈퇴가 먼저면 쓰지 않는다(응답은 [common.md 「탈퇴와 겹친 쓰기」](../../docs/specs/common.md#탈퇴와-겹친-쓰기)).
- **바깥 호출은 트랜잭션 밖이다**(`operation/AccountCleanup`). 탈퇴 트랜잭션은 해제에 쓸 값을
  **파기 전에** `account_cleanup_operations`(V11)로 옮겨 두기만 한다 — `object_delete`(객체 키 목록),
  `apple_revoke`(애플 토큰), `kakao_unlink`(회원번호), `naver_revoke`(refresh token), 그리고 `reading_recording_delete`
  (리딩 녹음 객체 키 목록, V13·§6-14 — 실행은 `object_delete` 와 같다), `revenuecat_delete`(app_user_id = 회원 id, V65 —
  RevenueCat REST v1 `DELETE /v1/subscribers/{app_user_id}`, 200·404 가 성공. `BILLING_REVENUECAT_ENABLED` 가 켜지고 비밀 키가
  있을 때만 올린다). 커밋 뒤 바로 한 번
  시도하고, 실패하면 5분에서 두 배씩(최대 12시간) 늘려 다시 시도한다. 성공하면 행을 값과 함께 지운다 —
  **끝난 것은 장부에 남지 않는다.**
- **7일이 지난 뒤는 종류가 가른다**(`AccountCleanupRepository.OBJECT_DELETE_KINDS`). **제공자 해제**
  (`apple_revoke`·`kakao_unlink`·`naver_revoke`·`revenuecat_delete`)는 포기하고 값과 함께 지운다(애플 폐기와 RevenueCat 삭제는 포기할 때 운영자에게 알린다) — 해제에 쓸 값을 그보다 오래 들고
  있지 않는다. **객체 삭제**(`object_delete`·`reading_recording_delete`)는 **성공할 때까지 대상 키를 지우지
  않는다**: `expires_at` 이 지나도 계속 집어 시도하고, 그때마다 `ObjectDeletionOverdue` 로 운영자에게 알린 뒤
  다음 알림을 7일 뒤로 미룬다(같은 작업을 일주일에 한 번보다 자주 알리지 않는다). 키를 먼저 버리면 그 객체를
  아는 곳이 없어 복구할 수 없다([account.withdraw 「상태」](../../docs/specs/account/withdraw.md#상태)).
- **`object_delete` 는 탈퇴만 쓰는 것이 아니다.** 객체 키를 DB 에서 덮거나 그 행을 지우는 자리는 전부 같은
  트랜잭션에서 장부에 남긴다(`PostgresObjectCleanupLedger`): 프로필 사진의 교체·삭제, **올리다 만 프로필 사진의
  주소를 다시 받을 때 덮이는 앞의 키**, 포트폴리오 사진의 삭제와 시한이 지난 올리기 찌꺼기, 게시판 글 사진(뗀 사진·지운 글·붙지 않은 올리기), 대본 원본 파일 삭제, 보관함 영상의 삭제·파일만 파기·만료된 미확정 업로드. 키를 먼저 잃으면
  저장소가 실패했을 때 그 객체를 아는 곳이 없어 탈퇴의 파기도 찾지 못한다. 저장소 삭제가 실패하면 장부가
  보고하며 다시 시도한다. 올리기 주소가 아직 살아 있는 객체는 **그 시한 뒤에** 지운다
  (`next_attempt_at`) — 먼저 지우면 그 뒤에 올라온 객체가 다시 남는다.
- 실패는 묻지 않는다: 시도가 실패할 때마다 `FailureReporter` 로 보고하고, **애플 폐기를 7일 뒤에도 못 하면
  `AppleRevocationAbandoned` 를 따로 보고한다**(App Store 필수). 값은 보고에 싣지 않는다.
- 이 장부는 `external_operations` 가 아니다(SOMA-528 결정 I-10). 그쪽은 연습 세션에 매여 있고 "최대 3회 뒤
  FAILED" 가 고정 계약이다(§5-7). 장부 통합은 연습 영역 재설계의 일이다.
- **키**(`platform/security/AccountSecrets`, 결정 I-11): `ACCOUNT_IDENTITY_HASH_KEY`·
  `ACCOUNT_TOKEN_ENCRYPTION_KEY`. 비어 있으면 `JWT_SECRET` 에서 용도를 못박아 파생하고 기동 때 경고한다.
  저장하는 값마다 어느 키로 만들었는지를 접두사로 붙인다(`k1:` 전용, `d1:` 파생). 암호화는 AES-256-GCM 이고
  값마다 새 nonce 다. 전용 키를 나중에 넣어도 그 전의 값이 읽힌다 — 신원 해시는 3년을 간다(ADR-029).
  운영자는 철회 요청의 본인 확인에서 두 키 모두로 해시를 계산해 대조한다(`identityHashCandidates`). 절차는
  [RETENTION-REVOCATION.md](../../docs/deploy/RETENTION-REVOCATION.md) 이고, 그 문서의 셸 계산과 서버의 해시가 같은
  값임을 `AccountSecretsTest` 가 고정한다.
- 탈퇴 3년 뒤의 파기(해시 행, 보관하던 영상)는 매일 도는 일이다(§6-12).
- **만 14세 미만 계정 닫기**(가입 게이트, [account.profile](../../docs/specs/account/profile.md#규칙제약))는 같은 트랜잭션에서
  `AccountErasureSequence#closeUnderage` 가 탈퇴 순서를 보관 동의와 무관하게 돌고, 각 주인의 `eraseWithAccountRow`(외래 키
  없이 그 계정을 가리키는 행, 지금은 `support_inquiries`) 뒤에 `users` 행을 지운다. 나머지 행은 외래 키가 지운다 —
  `users` 에서 외래 키로 닿는 표는 모두 `ON DELETE CASCADE` 이고(V104), 남아야 하는 행만 `SET NULL` 이다
  (`challenges.host_user_id`, 정리 장부의 `user_id`). 장부는 계정 id 없이 남아 커밋 뒤에 실행된다. 막는 외래 키가 생기면
  `AccountLifecycleFreezeIT#nothingBlocksDeletingTheAccountRow` 가 실패한다.

### 6-9. 웹 게스트와 이관

> 제품 규칙의 정본: [account.guest](../../docs/specs/account/guest.md)(게스트 만들기, 기능별 동의 문서, `member_only`·`guest_only`, 첫 동의의 나이 확인, 이관 코드, 옮기기와 기억 선택, `guest_transferred`), [account.consent](../../docs/specs/account/consent.md)(게스트의 조회), [practice.analyze](../../docs/specs/practice/analyze.md)(게스트 분석 하루 한도)

- 게스트 여부는 `AuthenticatedUser#guest` 가 요청마다 한 질의로 본다(신원이 전부 `guest`). `users` 에 컬럼을
  늘리지 않는다.
- **게스트의 게이트**(`platform/security/GuestFeature`): 경로가 속한 기능의 문서만 본다. 연습은
  `/v2/videos/**`·`/v2/practices/**`·`/v2/practice-feedback/**`·`/v2/me/practice-feedback/**`·`/v2/coach/**`·
  `/v2/me/memory/**`, 리딩은 `/v2/reading/**` 다(기능마다의 문서는 [account.guest](../../docs/specs/account/guest.md#규칙제약)).
  이 목록에 없는 경로가 `member_only` 다.
- **dev 분석 한도 예외**: `ACTTUB_GUEST_DAILY_ANALYSIS_LIMIT_ENABLED=false`이면 새 연습·재분석 모두 일일 횟수 제한 없이 처리한다. 환경별 값은 [DEPLOY-HOME §3](../../docs/deploy/DEPLOY-HOME.md#3-actions와-일상-배포)이 정한다. 기본값은 true이며 회원 정책과 요청 ID 멱등성은 유지한다.
- **게스트의 분석 하루 한도**(횟수는 `PracticeRules.GUEST_DAILY_ANALYSES`)는 작업 장부의 `analyze` 행을 센다. **세는 일과 작업을 만드는 일은 한 트랜잭션이다**
  (`PostgresPracticeRepository#overQuota`, §6-15): 그 게스트의 `users` 행을 잡은 채 세므로 겹쳐 온 분석 둘이 같은 수를
  보고 함께 지나가지 못한다. 같은 요청 ID 의 재전송은 한도보다 **먼저** 갈라 재생한다. 판정 순서는
  [practice.start](../../docs/specs/practice/start.md#규칙제약)다. 잠금 순서는 올린 영상·연습 행 → `users` 다(이관과 같은 방향).
- **이관 코드**(`POST /v2/guest/transfer-code`): 해시는 HMAC 이고 키는 `JWT_SECRET` 에서 용도를 못박아 뽑는다.
  다른 게스트의 살아 있는 코드와 해시가 겹치면 다시 뽑는다. **유일성은 DB 가 지킨다**
  (V12 의 부분 유니크 인덱스 둘 — 쓰지 않은 코드는 게스트마다 하나, 숫자마다 하나). 겹쳐 온 발급은 뒤의 INSERT 가
  앞의 커밋을 기다렸다가 `ON CONFLICT DO NOTHING` 의 0행으로 끝나고 다시 뽑으면서 앞의 코드를 지운다 — 둘 다 201
  이지만 살아 있는 코드는 하나다. 발급은 코드 행만 잠근다(`users` 행을 잡으면 옮기기와 순서가 엇갈려 교착한다).
- **옮기기의 틀린 시도 한도**는 **자리를 먼저 잡고 평가한다**(`FixedWindowRateLimiter#reserve`): 평가 중인 시도도
  자리를 차지하므로 겹쳐 보낸 추측 스무 개가 같은 수를 보고 함께 평가되지 못한다. 세지 않는 시도는 자리를 되돌려
  준다(무엇을 세는지는 [account.guest 「예외」](../../docs/specs/account/guest.md#예외)).
- **한 트랜잭션**(`account/transfer/app/GuestTransferService`): 코드 행을 `FOR UPDATE` 로 잡고(같은 코드를 든
  두 요청 가운데 하나만 받는다), 올린 영상·연습·작업 장부·배우 기억과 리딩 자료(대본·회차·녹음·암기 상태)·이탈 설문 이력·노트 평가의
  `user_id` 를 회원으로 바꾸고, 게스트를
  닫는다(`deactivated`, **신원 행 삭제**, 리프레시 폐기 — **행은 남긴다**), 코드를 쓴 것으로 적는다. 진행 중 작업은
  상태와 lease 를 건드리지 않아 돌던 워커가 그대로 끝낸다.
  - **순서는 올린 영상 → 연습 → 작업 장부 → 기억 → 리딩 → 이탈 설문 → 노트 평가다.** 앞의 셋은 새 연습을 만드는 쪽과 같은 방향이라(올린
    영상 행을 먼저 잡는다) 겹쳐 만들어진 연습과 작업을 놓치지 않는다. 기억을 작업 장부 **뒤**에 보는 것은 기억
    갱신 워커 때문이다 — 워커는 완료 트랜잭션에서 작업 행을 잡고 **그 행의 지금 주인**에게 기억을 쓴다
    (모델을 기다리기 전에 읽어 둔 자료의 주인을 믿지 않는다).
    이관이 작업 행을 잡은 뒤에 기억을 보면 저장 중이던 갱신이 끝난 뒤의 기억을 보고, 그 뒤의 갱신은 회원에게
    간다. 기억을 먼저 보면 닫힌 게스트에게 기억이 다시 생긴다.
  - 리딩은 기억 뒤다(`transfer/app/ReadingOwnership`, §6-14). 옮기기 전에 **게스트의 `users` 행을 `FOR UPDATE` 로
    잡는다** — 리딩의 쓰기가 같은 행을 잡고 활성인지 보므로, 옮기는 사이에 커밋된 대본이 닫힌 게스트에게 남지
    않는다. 게스트와 회원의 `request_id` 가 겹치면 게스트 쪽 값을 NULL 로 비우고 옮긴다.
  - 🔥 각 도메인의 주인 바꾸기 포트(`transfer/app/VideoOwnership`·`PracticeOwnership`·`MemoryOwnership`·`ExitSurveyOwnership`·`NoteRatingOwnership`·
    `platform/ledger/OperationOwnership`·`auth/app/GuestAccounts`·`transfer/app/ReadingOwnership`)는 **자기 `TransactionTemplate` 을 쓰지
    않는다.** 몇몇 저장소의 템플릿은 `REQUIRES_NEW` 라(§5-4) 거기에 얹으면 이관과 따로 커밋돼, 도중에 실패해도
    그 행만 회원에게 넘어간 채로 남는다 — 실제로 그렇게 새는 것을 `GuestTransferIT` 가 잡았다.
- **옮겨진 게스트의 표식**은 **쓰인 이관 코드 행**이다([account.guest 「상태」](../../docs/specs/account/guest.md#상태)). 그래서 탈퇴의
  파기는 **쓰지 않은** 코드만 지운다.

### 6-10. 알림 토글, 푸시 토큰, 로그아웃

> 제품 규칙의 정본: [account.notification](../../docs/specs/account/notification.md)(토글 셋과 `PATCH`, 토큰 등록·삭제, 발송, 연습 리마인드), [account.logout](../../docs/specs/account/logout.md)(멱등 204)

- **"셋 다 꺼짐" 확인과 저장은 한 트랜잭션이다**(`PostgresPushTokenRepository#register`): 토글 끄기·
  탈퇴와 같은 `users` 행을 잡아 줄을 선 뒤에 읽은 토글로 거른다. 따로 읽고 쓰면 끄는 도중에 끼어든 등록이
  살아남는다 — 다른 기기가 앱을 여는 것만으로 토큰이 되살아난다. 토큰 전부 삭제는 토글을 끄는 트랜잭션에서 한다.
- 발송(`PushService#onAnalysisComplete`)의 실패는 `FailureReporter` 로 간다. Expo 의 ticket 은 보낸 순서대로
  온다. 읽을 수 없는 답과 `DeviceNotRegistered` 밖의 ticket 오류는 종류만 실어 보고한다(`ExpoPushSender.tickets` —
  본문과 토큰은 싣지 않는다).
- **영수증 확인**(SOMA-1238, V112): `ExpoPushSender` 가 `status=ok` ticket 의 id 를 토큰 행에 묶어 `push_tickets` 에 남긴다(따로 커밋,
  실패는 `ExpoPushSender.recordTickets` 로 보고만). `PushReceiptScheduler`(기본 15분, `PUSH_RECEIPT_CHECK_ENABLED`·`PUSH_RECEIPT_CHECK_CRON`)가
  보낸 지 15분 지난 ticket 을 1000개씩 `FOR UPDATE SKIP LOCKED` 로 잡고 10분짜리 `claimed_until` 을 남긴 뒤, 트랜잭션 밖에서 getReceipts 를
  부른다. `DeviceNotRegistered` 면 그 토큰 행을 지우되 ticket 을 보낸 뒤 다시 등록된(`updated_at > sent_at`) 행은 남긴다. 그 밖의 영수증
  오류는 종류만 보고한다(`PushReceiptService.receipts`). 영수증이 나온 ticket 은 지우고, 안 나온 것과 조회 실패는 남겨 다시 읽고, 24시간
  지난 것은 지운다. ticket 은 토큰 행을 외래 키(`ON DELETE CASCADE`)로 가리켜 토큰 행이 지워지는 모든 길(로그아웃·탈퇴·토글·게스트 옮기기)에서
  함께 지워진다.
- **개인화 연습 알림**(`PracticeReminderScheduler` → `PracticeReminderService#sendDue`, V47, SOMA-720): `PRACTICE_REMINDER_ENABLED=true` 일 때만 선다.
  토큰 등록 때 `X-Acttub-Client` 의 앱 버전을 `push_tokens.app_version` 에 남기고(`ClientAppVersion`), 버전을 모르거나
  `EVENING_REMINDER_MIN_APP_VERSION`(기본 0.1.2)보다 낮은 토큰에는 보내지 않는다. 옛 저녁 8시 고정 알림(V25)은
  코드와 보내기 장부를 모두 지웠다(V98). 후보·연속 일수·이어 하기·숙제·올려 둔 영상(`pending_video`, data `video_id`)·넣어 둔 예시 아닌 대본(`unread_script`, data `script_id`)은 다른 기능의 표를 읽는 읽기 전용 네이티브 SQL이고(`PostgresPracticeReminderRepository`),
  종류별 7일 발송 횟수·최근 문구·후보의 단말은 자기 표만 읽어 Spring Data·HQL 이다. 보낼 자리는 `practice_reminder_sends(user_id, day, slot)` 를 HQL `insert … on conflict do nothing` 한 문장으로 먼저 선점하고
  영향 행 수가 1 인 쪽만 보내서 겹쳐 돌아도 한 번만 보낸다(`PushRepositoryIT`). 모델을 부르지 않는다.
  탈퇴·게스트 파기와 게스트 이전은 이 표의 행을 push 가 지운다(`PostgresPushAccountErasure`·`PostgresPushRecords`). 시각·연속 일수·문구 선택은 `PracticeReminderPolicy`·`ReminderContent`·`ReminderTemplates` 순수 코드다.

### 6-11. 포트폴리오

> 제품 규칙의 정본: [account.portfolio](../../docs/specs/account/portfolio.md)(입구와 응답, 값의 형태·상한·사유 코드, 사진, 공유 링크, 공개 조회)

- **사진은 프로필 사진과 같은 길**이다. 형식·크기 규칙은 `integration/storage/PhotoUploadType` 한 벌이다. 삭제는
  행을 지우면서 객체 삭제를 **같은 트랜잭션에서 정리 장부에 올리고** 커밋 뒤에 시도한다
  (`portfolio/app/PortfolioPhotoCleanup` — 구현은 `operation` 의 `PostgresObjectCleanupLedger`, §6-8).
- 상한과 순서는 **포트폴리오 행을 `FOR UPDATE` 로 잡은 채** 센다(`PostgresPortfolioRepository#lockOrCreate`).
- **공유 slug** 는 128비트 난수(base64url, `/`·`+`·`=` 없음)다. `url` 은 `SITE_URL` 로 만든다 — 주소를 코드에 박아 두지
  않는다(SOMA-528 결정 I-8). 응답의 뜻은 [account.portfolio](../../docs/specs/account/portfolio.md#규칙제약).
- 공개 조회는 프로필의 것을 `portfolio/app/PortfolioOwners` 포트로 받는다(구현은 `profile`).

### 6-12. 매일 도는 일

> 제품 규칙의 정본: 보관 기간과 대상은 [account.login](../../docs/specs/account/login.md#상태)(리프레시 토큰 30일), [account.guest](../../docs/specs/account/guest.md)(게스트 30일, 이관 코드 30일), [account.withdraw](../../docs/specs/account/withdraw.md)(탈퇴 3년, 해제 재시도), [practice.feedback](../../docs/specs/practice/feedback.md)(설문 연락처 90일, 시트 전송)

`account/profile/app/AccountHousekeeping#runDaily` — 한국 시간 새벽 4시 30분(`ACCOUNT_HOUSEKEEPING_CRON`).
설정이 없으면 켜져 있고 `ACCOUNT_HOUSEKEEPING_ENABLED=false` 로 끈다. **전부 멱등**이고 한 가지가 실패해도
나머지는 돈다(실패는 `AccountHousekeeping.<일 이름>` 으로 보고).

| 일 | 구현 규칙 |
|---|---|
| 리프레시 토큰 | 한 문장으로 지운다 — 회전된 옛 토큰이 새 토큰을 `replaced_by_id` 로 가리킨다 |
| 게스트 | 활성 게스트를 `ProfileService#withdraw` 로 파기한다. 리딩의 쓰기는 `scripts.created_at`, `reading_sessions.updated_at`, `reading_recordings.updated_at`, `line_memorization.updated_at` 로 센다(§6-14). 옮겨진 게스트는 이미 닫혀 있어 고르지 않는다 |
| 탈퇴 3년 | 해시 행 삭제와 영상 객체·리딩 녹음(행째 지우고 객체는 장부로, §6-14) 삭제의 장부 올리기는 한 트랜잭션이다 — 해시 보관 기간이 곧 영상 보관 기간이다(ADR-029). **고르는 기준은 신원이 아니라 `users.deactivated_at` 과 `users.retention_purged_at`(V12)이다** — 제공자의 연결 끊기로 마지막 신원이 먼저 지워진 회원에게는 해시 행이 없다. 파기를 마친 시각을 적으므로 다시 고르지 않는다 |
| 해제 재시도 | `AccountCleanup#runDue`(5분마다도 돈다, §6-8) |
| 이관 코드 | ⚠ 쓰인 코드는 `guest_transferred` 의 표식이라 그 게스트의 리프레시 토큰이 살 수 있는 30일 동안은 지우면 안 된다(§6-9) |

`coaching/feedback/app/ExitSurveySync#runDaily` — **이탈 설문의 매일 도는 일은 따로다**(`EXIT_SURVEY_SYNC_ENABLED`,
기본 하루). 시트가 죽어 있는 동안 계정 정리까지 멈추면 안 되기 때문이다. 순서는 **연락처 파기 → 시트 전송**이다 —
먼저 비워야 그날 안에 시트의 연락처까지 사라진다.

| 일 | 구현 규칙 |
|---|---|
| 설문 연락처 | 연락처를 비우고 `sheet_seq` 를 올린 뒤 `sheet_synced_at` 을 NULL 로 되돌린다(시트에서 연락처를 지우는 동작은 [practice.feedback](../../docs/specs/practice/feedback.md)) |
| 설문 시트 전송 | `sheet_synced_at` 이 NULL 인 행을 오래된 순으로 보낸다. 한 묶음에서 하나도 보내지 못하면 멈춘다(시트가 죽은 동안 같은 묶음을 영원히 돌지 않는다) |

### 6-13. 방문자 IP

IP 로 거는 제한(로그인·가입 제출·갱신, 게스트 만들기, 옮기기의 틀린 시도, 푸시 토큰 삭제, 웹 결제 페이지·결제 콜백, PG 심사 로그인·결제, 블로그 공개 읽기, 웹 문의하기, 포트폴리오 공개
조회, 참여작 공유 조회)의 열쇠는 **방문자 주소**이고 `platform/security/ClientAddress` 한 자리가 구한다. feature 는
`getRemoteAddr` 를 직접 읽지 않는다(`ClientAddressTest` 가 구조로 막는다).

- 배포 경로는 방문자 → Cloudflare → cloudflared → proxy → api 라서 api 가 보는 상대는 **언제나 proxy 컨테이너**다
  (`deploy/home/proxy/nginx.conf`). 공유 페이지(`/e/[id]`)를 서버에서 그리는 web 도 proxy 를 거쳐 api 를 부른다. 그것을
  열쇠로 쓰면 모든 방문자가 한 칸을 나눠 쓴다.
- **규칙**: 연결한 상대가 신뢰하는 프록시일 때만 `X-Forwarded-For` 를 보고, **오른쪽부터** 신뢰하는 프록시를
  건너뛴 첫 주소가 방문자다. 방문자가 위조해 보낸 값은 프록시가 덧붙인 진짜 주소의 왼쪽에 오므로 제한을 피하지도
  남의 주소를 막지도 못한다. 신뢰하지 않는 상대가 붙인 헤더는 보지 않는다. 주소가 아닌 값은 풀지 않고(이름 조회
  없음) 연결한 상대로 돌아간다 — 헤더가 없는 로컬 개발도 같다.
- 신뢰하는 프록시의 기본은 루프백과 사설 대역이다. `CLIENT_IP_TRUSTED_PROXIES`(쉼표로 가른 CIDR)로 바꾸고
  `none` 으로 끈다(언제나 연결한 상대).
- ⚠ **proxy 와 web 은 헤더를 그대로 넘긴다** — proxy(nginx)는 `X-Forwarded-For` 를 덧붙이지도 새로 만들지도 않고,
  공유 페이지를 그리는 web 은 받은 값을 그대로 싣는다(`apps/web/src/lib/api/v2/public-entry.ts`). 이 규칙은 **proxy·web 이
  Cloudflare 를 거친 요청만 받는다**는 배포 조건 위에 선다(Compose 는 둘의 포트를 밖으로 열지 않는다). 둘 중 하나를
  직접 여는 길을 만들면 그 길의 방문자는 헤더를 마음대로 쓴다.
- Tomcat `RemoteIpValve`(`server.forward-headers-strategy`)를 쓰지 않는다: scheme·host·port 까지 전달 헤더로
  덮어 모든 요청에 영향을 주는데, 이 서버는 그것들을 헤더로 판정하지 않는다(§6-4). `CF-Connecting-IP` 도 보지
  않는다 — Cloudflare 를 거친 요청에서는 `X-Forwarded-For` 의 맨 오른쪽과 같은 값이고, 출처를 둘로 두면 다른
  길에서 믿을 헤더만 늘어난다.

### 6-14. 대본 리딩 — 대본·회차·녹음·암기와 그 생애 (SOMA-546)

> 제품 규칙의 정본: [reading/](../../docs/specs/reading/README.md)(「리딩 자료의 이관·삭제·탈퇴」 표), [common.md](../../docs/specs/common.md)(「요청 재전송」, 「저장 직전 재확인」), [account.guest](../../docs/specs/account/guest.md#규칙제약)(게스트의 마지막 활동), [reading.script](../../docs/specs/reading/script.md)(등록·목록·검색·상세·수정·삭제, 사유 코드·한도·재전송, 카드 필드), [reading.cast](../../docs/specs/reading/cast.md)(내 배역, 목소리 프리셋), [reading.session](../../docs/specs/reading/session.md)(시작·재전송, 진행 저장의 판정 순서, 마지막 회차), [reading.recording](../../docs/specs/reading/recording.md)(올리기의 검사 순서·한도·총량·대체, 재생, 보관), [reading.memorization](../../docs/specs/reading/memorization.md)(갱신 판정, 조회), [reading.cloud-voice](../../docs/specs/reading/cloud-voice.md)(고품질 목소리)

- **경로**는 전부 `/v2/reading/**` 이고 게스트의 기능 표 `READING`(`platform/security/GuestFeature`, §6-9)에 든다.
  회원은 회원의 게이트(§6-5)를 지난다.
- **스키마(V13, V33, V34, V40, V42, V50, V51)**: `scripts`·`script_characters`(V42 가 성별·나이대 `gender`·`age_band` 를, V50 이 묶음 배역의
  함께 말하는 배역 `member_ids uuid[]` 를, V51 이 이름 없는 독백의 임시 배역 표시 `unnamed boolean` 을 더함 — 원소에 FK 가 없으니 배역 하나만 지우는 경로를 만들면 묶음도 함께 고친다)·`script_lines`·`reading_sessions`·`reading_recordings`·
  `line_memorization`, 나누기 요청 `script_imports`(V33), 원본 파일 `script_uploads`(V34), 회차 평가 `reading_session_ratings`(V40). 값 목록은 text + CHECK 이고 Java enum 은 `platform/schema` 에 있다.
  FK 에 `ON DELETE` 가 없다 — 삭제는 애플리케이션이 표대로 순서를 정해 지운다. `scripts.request_id`·
  `reading_sessions.request_id` 는 (user_id, request_id) 유일이고 이관 충돌 때만 NULL 이다.
  `uq_script_characters_script_name` 은 DEFERRABLE 이다 — 이름 수정이 두 배역의 이름을 맞바꿀 때 문장 사이에서
  잠시 겹치므로 수정 트랜잭션이 `SET CONSTRAINTS … DEFERRED` 로 커밋까지 미룬다.

**대본**

- `request_fingerprint` 는 정규화한 생성 본문의 SHA-256 이다(`ScriptService`). 사유 코드와 한도는
  `domain/ScriptRules` 한 곳이다.
- **등록·수정은 `users` 행을 `FOR UPDATE` 로 잡고 활성인지 본다**(`PostgresScriptRepository#lockActive`, §6-8 과 같은
  형태). 활성이 아니면 저장소가 `OwnerNotActive` 를 알리고 `ScriptService#activeOnly` 가 403 으로 바꾼다. 같은 회원의
  등록이 겹쳐도 여기서 줄을 서므로 개수 한도가 정확하다.
- **줄 고치기**(`PostgresScriptRepository#editLine`, ADR-035): 대본 행을 `FOR UPDATE` 로 잡은 뒤 그 줄 행도 잡고, 같은
  트랜잭션에서 `script_lines` 의 kind·character_id·text 만 바꾸고 `scripts.updated_at` 을 늘린다. 줄 id·ordinal 은 건드리지
  않아 회차·녹음·암기의 FK 가 그대로다. 대사↔배역 규칙은 `ck_script_lines_dialogue_has_character` 와 같은 판정을 저장소가
  먼저 해 422 `invalid_line` 으로 답한다.
- 검색은 `%`·`_`·`\` 를 풀어(`escapeLike`) `ILIKE … ESCAPE '\'` 로 찾는다(`PostgresScriptRepository`). 찾는 칸은 reading.script.
- **삭제**: 줄·회차·녹음·암기 행은 `PostgresScriptRepository#delete` 가 한 트랜잭션에서 지운다. 녹음 객체의 삭제는 행을
  지운 트랜잭션이 정리 장부(`reading_recording_delete`)에 올리고 커밋 뒤에 시도한다(`reading/app/
  ReadingRecordingCleanup`, 구현은 `operation` 의 `PostgresObjectCleanupLedger`).

**리딩 회차 (SOMA-546 RA2)**

- **시작**: `reading_sessions` 에는 지문 컬럼이 없어 저장된 속성 여섯과 대본을 비교해 재전송을 가른다.
  **한 트랜잭션에서 대본 행을 `FOR UPDATE` 로 잡고**(같은 대본의 시작이 여기서 줄을 선다) 새 회차를 만든다. 같은
  대본의 진행 중 회차는 건드리지 않아 여럿일 수 있고, 대본 상세의 `open_session_id` 는 그중 `started_at DESC, id DESC`
  첫 회차다. 회차 상태는 `in_progress`·`completed` 둘이다. `started_at`·`ended_at` 은 앱 시계다.
- **진행 저장**: 시간은 `GREATEST(저장값, 보낸 값)` 로 쓴다. 회차 행을 `FOR UPDATE` 로 잡은 채 하고, 계정 상태를 따로
  보지 않는다 — 이관·삭제가 먼저 끝났으면 행의 주인이 바뀌었거나 행이 없어 회차를 찾지 못하는 것으로 충분하다(응답은
  reading.session 「예외」, 규칙은 common.md 「저장 직전 재확인」).
- **대조(SOMA-593 B1)**: 진행 저장의 `said` 는 `domain/LineResult#merge` 가 `domain/LineMatch`(기기에 있던 규칙을
  옮긴 것)로 판정하고, 말한 것은 `reading_sessions.line_said`(V32, `{line_id: said}`)에 둔다. `line_results` 원소에 넣지
  않는 것은 전역 `fail-on-unknown-properties`(§6-3) 때문이다 — 옛 이미지로 되돌리면 모르는 키가 든 회차를 읽지 못해 500 이다.
  원문과 다르게 말한 대사(`domain/DifferentLine`, 어절은 `domain/WordDiff`)는 저장하지 않고 상세 조회·진행 저장마다
  구간의 대사 줄 원문으로 계산한다. 대사 번호는 표시값과 같은 `ReadingLayout#dialogueNo` 가 센다. 녹음의 `matched` 는 최종 저장 트랜잭션이 그 줄 원문으로 정한다(`RecordingRules#matched`). 기기가 음성 인식을 켰는데(`stt`) 받아쓴 글이 없던 녹음은 서버가 뒤에서 다시 받아써(`reading_recording_retranscripts`, V79) `transcript`·`matched` 를 나중에 채울 수 있다 — 소리가 기준보다 작으면 보내지 않고, 그사이 녹음이 바뀌었으면 건드리지 않는다. `transcript_source` 는 `stt` 그대로다.
- **회차 삭제**는 녹음 행을 지우고 객체 삭제를 같은 트랜잭션에서 장부(`reading_recording_delete`)에 올린다.
- 마지막 회차는 `ORDER BY started_at DESC, id DESC` 의 첫 행이다(`PostgresScriptRepository`·`PostgresSessionRepository`).
- **회차 평가**(`reading_session_ratings`, V40, SOMA-661) — 노트 평가(§6-15 `note_ratings`)와 같은 모양이다(행동은
  [reading.session](../../docs/specs/reading/session.md#규칙제약)). 한 행은 `uq_reading_session_ratings_session_user` 가 지키고,
  **멱등은 행의 `request_id` 가 한다** — 행이 덮어쓰이므로 지문 칸 없이 저장된 값과 견준다.
  - 쓰기는 **`users` 행(활성 확인, §6-8) → 대본 행 → 회차 행** 순서로 `FOR UPDATE` 로 잡는다(`reading/adapter/db/
    PostgresSessionRatingStore`). 대본 삭제가 대본 행을, 회차 삭제가 회차 행을 잡고 평가를 회차보다 먼저 지우므로 겹쳐도
    지워진 회차에 평가가 남지 않는다(FK 에 `ON DELETE` 가 없어 남으면 회차 삭제가 깨진다).
  - **삭제**: 회차 삭제(`PostgresSessionRepository#delete`)·대본 삭제(`PostgresScriptRepository#delete`)·탈퇴
    (`PostgresReadingAccountErasure`)가 회차보다 먼저 행째 지운다. 노트 평가와 달리 사람과 끊어 남기지 않는다 — 매달린
    회차가 남지 않기 때문이다. **이관**은 `PostgresReadingOwnership` 이 다른 리딩 표와 함께 주인만 바꾼다.
  - 회차 조회·시작 응답의 `my_rating` 은 `SessionController` 가 평가를 한 번 더 읽어 싣는다. 실 DB 검증은 `ReadingSessionRatingIT` 다.

**표시값 — 장면·자동 목소리·구간 이름·진행 K/N (SOMA-593)**

- 규칙은 `domain/ReadingLayout`(대사 번호·장면·구간 이름·K/N)과 `domain/VoiceAssignment`(자동 목소리) 두 곳이고, 서버는
  그 값을 대본·회차 응답에 싣는다. 뜻은 reading.session(장면·구간 이름·K/N)과 reading.cast(`voice`)다.
- 저장하지 않고 조회할 때 센다. 대본 상세는 이미 읽은 줄·배역으로 세서 질의가 늘지 않는다. 회차 목록·상세·시작 응답은
  그 대본의 줄(`id, kind`, 장면 머리 줄만 `text`)을 한 번 더 읽는다 — 목록은 카드 수와 상관없이 한 번이다
  (`PostgresSessionRepository#lines`). 상세·시작과 진행 저장은 같은 한 번에 구간 안 대사 줄의 `text` 도 읽는다(다르게
  말한 대사의 원문).
- K 는 `current_line_id` 의 대사 번호에서 센다. 시작(`start_line_id`)과 진행 저장이 구간 안 대사 줄만 받으므로 API 로는 늘
  대사 줄이다. FK 는 줄의 종류를 보지 않아, 대사가 아닌 줄이 들어 있으면 `ReadingLayout` 은 그 앞 대사로 센다.
- `voice` 는 저장값이 자리(M1~M5·F1~F5)일 때만 그 값을 쓰고 아니면 자동 값이다. 저장 검증은 여전히 길이만
  본다(`ScriptRules.VOICE_PRESET_MAX`). 자동 값(SOMA-670, SOMA-1265)은 `VoiceAssignment.assign` 이 배역의 `gender`(V42,
  NULL 허용, CHECK `ck_script_characters_gender`)로 정한다 — 그 성별의 자리 1→5 에서 고정값과 앞서 준 값을 건너뛰고, 성별을
  모르면 적은 쪽 성별의 자리나 건너뛰는 순환이다(규칙은 reading.cast). `age_band`(CHECK `ck_script_characters_age_band`)는
  저장·응답만 하고 배정에 쓰지 않는다. 앱이 같은 규칙을 그대로 따라 한다.
  성별·나이대는 나누기 작업만 쓴다: `ScriptSplitWorker` 가 배역 목록 답(`SplitResponse.rosterTraits`)이나 한 조각 대본의 답 끝
  「배역」 블록(`SplitResponse.traits`)을 읽고 `SplitDraft` 가 이름을 맞춰 `ScriptDraft.characterTraits` 로 넘기면
  (긴 대본은 그 뒤 성별을 모르는 배역만 `LateCastTraits` 대목으로 한 번 더 물어 빈 칸만 채운다, SOMA-937)
  `PostgresScriptRepository#create` 가 저장한다. 다른 경로의 대본은 NULL 이고 PATCH 로 고치는 칸은 없다.

**줄 단위 녹음 (SOMA-546 RA3)**

- **multipart 요청**이다(그 밖에는 운영 경로 `POST /v2/admin/blog-images` 뿐이다). 칸의 모양 검사는 핸들러가 직접 422 **배열**로 만든다 — JSON 본문의 검증기가 닿지
  않는 자리다(`RecordingController`). `RequestBodyCachingFilter` 는 multipart 를 캐시하지 않는다(컨테이너의 파트
  파싱이 원 스트림을 읽는다 — `ReadingRecordingUploadServerIT` 가 실제 서버로 본다). 컨테이너 상한은
  `spring.servlet.multipart.*`(값과 응답은 reading.recording)이고 넘으면 핸들러 전이라 413 은 advice(`ApiErrorAdvice`)가 낸다.
- 사전 확인은 잠그지 않는다. 변환은 `integration/media/AudioTranscoder`(ffmpeg), 객체 키는
  `reading/{user_id}/{session_id}/{line_id}/{request_id}.m4a` 다. **최종 저장은 회차 행을 `FOR UPDATE` 로 잡고**
  같은 확인을 다시 한 뒤 총량(저장된 `byte_size` 합)을 본다. 바깥 호출(변환·올림)은 트랜잭션 밖이다(§5-4).
- 최종 저장이 거절(404·422)하거나 재전송·작은 시도 번호로 끝나면 방금 올린 객체의 키를 **같은 트랜잭션에서** 장부
  (`reading_recording_delete`)에 올린다. 대체된 앞 객체도 같다. 단, 키에 요청 id가 들어 있어 같은 요청 id의 올리기가
  겹치면 키가 같으므로, 그 키를 가리키는 녹음 행(그 회차의 행이나 회차 연결이 빈 보관 행)이 있으면 올리지 않는다
  (`PostgresRecordingRepository.unstored`).
- 재생 주소는 `reading/app/RecordingPlayback` 이 조회마다 만든다.
- 저장소 포트 `ObjectStorage` 에 `upload(objectKey, mimeType, Path)` 가 생겼다(서버가 직접 올리는 유일한 객체).

**암기 표시 (SOMA-546 RA4)**

- **저장**은 `INSERT … ON CONFLICT (user_id, line_id) DO UPDATE` 한 문장이다. 같은 상태의 재전송은 CASE 로 옛
  `updated_at` 을 유지한다. 판정과 저장은 그 줄의 **대본 행을 `FOR UPDATE` 로 잡은** 트랜잭션 안이다
  (`PostgresMemorizationRepository`).

**생애 — 이관·삭제·탈퇴·파기 (SOMA-546 RA5)**

- 코드의 자리: 이관은 `account/transfer/app/ReadingOwnership.reassign`(구현 `PostgresReadingOwnership`, §6-9), 대본 삭제는 `PostgresScriptRepository#delete`,
  탈퇴·미이관 게스트 30일 파기는 `PostgresReadingAccountErasure` 하나(§6-8), 3년 파기는 영상과 같은
  `purgeRetained`(`users.retention_purged_at`)다.
- **쓰기가 잠그는 행**: 대본 등록·수정은 `users` 행, 회차 시작·암기 갱신은 대본 행, 진행 저장·녹음 저장은 회차 행,
  탈퇴는 `users` 와 그 사람의 대본·회차 행을 잡는다. 이관·탈퇴·삭제가 리딩 행을 잠근 뒤 진행하므로 둘이 겹쳐도
  순서가 정해진다.
- **게스트의 마지막 활동**은 `PostgresProfileRepository#idleGuests` 가 리딩의 쓰기 다섯까지 센다(§6-12).
- 보관 행은 회차·줄 연결이 없어 회차를 조인하는 모든 읽기(`PostgresSessionRepository#recordings`·대본의
  `recording_count`·녹음 삭제의 소유 확인)에서 자연히 빠진다 — 일반 API 에 보이지 않는 것은 별도 필터가 아니라
  구조가 그렇다.
- 대본·회차·녹음 삭제, 대체된 녹음, 탈퇴 파기가 모두 같은 장부 종류 `reading_recording_delete` 를 쓴다(§6-8).

**나누기 작업 (SOMA-593 C1)** — 제품 규칙의 정본: [reading.script](../../docs/specs/reading/script.md#규칙제약) 「나누기 작업」

- 나누는 방법은 `SCRIPT_SPLIT_MODE`(`ScriptSplitMode`: `llm`·`hybrid`·`rules`)가 고르고, 모드마다의 경로는 reading.script 가 정본이다. 아래의
  lease·모델 호출은 모델을 부르는 경로의 것이다.
- 코드의 자리: 접수·상태는 `reading/app/ScriptImportService`(원문 한도 → 예시 판별 → 동의(예시가 아닐 때만) → 지문), 저장소 `adapter/db/
  PostgresScriptImportRepository`(V33 `script_imports`), 워커 `app/ScriptSplitWorker`, 스케줄러 `adapter/sched/ScriptSplitScheduler`,
  순수 규칙은 `domain/`(`NumberedLine` 줄 번호·조각, `SplitResponse` 답 검사, `CharacterNames` 이름 바로잡기, `SplitDraft` 조립,
  `SampleScript` 예시, `ScriptText` 같은 글, `ScriptSplitRules` 숫자). 지시문은 `app/ScriptSplitPrompt`.
- **접수는 `users` 행을 `FOR UPDATE` 로 잡은 한 트랜잭션**에서 재전송 → 같은 글의 대본 → 같은 글의 진행 중 요청 → 대본 수 →
  하루 한도 순으로 보고 행을 만든다. LLM 길만 `ai_jobs`(kind `script_split`, `target_id` = `script_imports.id`) 행을 함께 만들고,
  **하루 한도는 그 장부의 오늘(Asia/Seoul) 행 수**다 — 예시·중복은 행이 없어 저절로 세지 않는다. 예시 대본은 같은 트랜잭션에서
  `ScriptRepository.create` 로 대본까지 만든다.
- **같은 글의 나누기 결과 재사용(다른 사람 것 포함)**: 같은 사용자 중복·진행 중 확인과 대본 수 한도를 지난 뒤, `allow_duplicate` 가 아니면
  `scripts.raw_hash` 가 같은 대본 중 ① `script_imports.script_id` 로 이어진 서버 나누기 결과(source `file`·`paste`·`typed`) ② `updated_at = created_at`
  (제목·배역·줄 편집이 모두 `updated_at` 을 올리므로 편집 흔적 없는 것) ③ 생성이 `SCRIPT_SPLIT_REUSE_MAX_AGE_DAYS`(기본 30일) 이내인 가장 최근 것의
  배역·줄(성별·나이대·묶음 배역·말·소리 낼 글)만 읽어 `ScriptRepository.create` 로 요청자 소유 새 대본을 만든다 — 제목·원문·source 는 요청자 것이고
  메모·회차·녹음·배역 목소리는 복사하지 않는다. 예시 대본처럼 `ai_jobs` 행 없이 `script_imports`(script_id 채움)만 만들어 하루 한도에 세지 않고 응답은 202,
  곧 `succeeded` 다. 로그 `script split reused: reused=true`. 끄기: `SCRIPT_SPLIT_REUSE_ENABLED=false`(기본 켬).
- 같은 글의 해시 `scripts.raw_hash`·`script_imports.raw_hash` 는 Java `ScriptText.hash` 가 정본이다. V33 이 기존 행을 같은 식의
  SQL 로 한 번 채웠고 `ReadingSchemaMigrationTest` 가 두 식의 일치를 실제 Postgres 로 대조한다. 공백류는 로케일에 기대지 않게
  목록으로 적었다.
- 워커의 lease 는 30분(최악 경로 = 호출 3시도×93초가 배역 목록·조각 두 묶음(16개씩)·재요청 2판으로 다섯 번 ≈ 24분), 선점·완료·
  실패는 `AiJobLedger`(§5-7)다. **lease 가 지난 `running` 도 다시 집는다**(`claimNext(…, reclaimExpired=true)`, 다른 `ai_jobs` 종류도 같다, §6-15) —
  집은 워커가 죽어도 작업이 영원히 running 으로 남지 않게. 완료가 요청의 request_id 로 멱등이라 두 번 돌아도 대본은 하나다.
  시도 셋(`MAX_ATTEMPTS`)을 다 쓴 채 lease 가 지난 작업은 스케줄러의 `sweep`(`ScriptSplitWorker.sweep` → `AiJobLedger.failExpired`)이
  `failed(max_attempts)` 로 닫고 `script_imports.failure=failed` 를 쓴다. 호출 하나는 연결 실패·429·5xx·미완료 답에 두 번 더
  보내고(1초·2초 뒤) 그래도 안 되면 `failure=failed` + `ledger.fail`(재큐 없음). 모델 호출은 `TextGenerator` 에
  `GenerationOptions(model=gpt-6-luna, effort=low, maxOutputTokens=128000, timeout=90초)` 로 넘긴다 — 옵션 호출의 기본 20초와 코치
  기본 모델은 그대로다. 조각은 작업당 16개(`ScriptSplitRules.PARALLEL_CALLS`)까지 동시에 보낸다.
- 완료는 `ScriptRepository.create(userId, 요청의 request_id, 요청의 지문, draft, 한도)` 라 같은 작업이 다시 돌아도 같은 대본이고,
  `OVER_LIMIT` 이면 `failure=script_limit`, `FINGERPRINT_MISMATCH`(같은 request_id 의 다른 대본이 이미 있음)면 `failure=failed`,
  계정이 닫혔으면 `cancelled` 다. 끝난 요청(성공·실패·sweep)은 `raw_text=''` 로 비운다. `script_id` 에 FK 를 두지 않아 대본 삭제가
  이 표를 모른다.
- 요청 플래그 `allow_duplicate`·`skip_script_check` 는 지문에 든다. 플래그의 뜻과 요청 모양(제목 길이, 보이는 글자가 없는 `raw_text`)은
  reading.script 가 정본이다.
- 동의 판정은 consent 의 `ReadingConsents`(구현 `PostgresReadingConsents`)가 답한다 — 개인정보 수집·이용 동의 v9 이상에 동의했으면
  (SOMA-726) 동의로 보고, 아니면 현재 `script_split` 문서의 마지막 결정을 본다. 고품질 목소리도 같은 Port 에 묻는다. 대본 올리기가
  자기 문장 안에서 행마다 읽는 같은 판정(`PostgresScriptImportRepository#splitDecision`·`#latestSplitDecision`)은 리딩에 남아 있고,
  둘이 같은 답을 내는지는 `ScriptUploadConsentParityIT` 가 본다. 예시 대본과 같은 글은 모델을 부르지 않으므로 동의를 보지 않고 바로 저장한다(게스트도).
  `ConsentDocument.askedAtEntry` 가 `script_split` 을 제외해 진입 게이트에 나오지 않는다. 게스트는 선택 문서를 결정할 수 없어
  (`ConsentService`, 403 `member_only`) 개인정보 v9 이상에 동의하지 않은 게스트의 나누기는 403 `script_split_consent_required` 다.
- 탈퇴는 `PostgresReadingAccountErasure` 이 `script_imports` 를 행째 지우고 진행 중 작업은 §6-15 의 `ai_jobs` 취소가 닫는다.
  `LlmStep.SCRIPT_SPLIT`·`SCRIPT_SPACING`·`SCRIPT_LANGUAGE`(SOMA-751)·`SCRIPT_CAST`(SOMA-937)·`SCRIPT_REVIEW`·`SCRIPT_SAME_SPEAKER`(SOMA-1019) 기록의 묶는 열쇠(`practiceSessionId` 자리)는 작업 id 다.
- 검증은 `ReadingImportIT`(HTTP·Postgres·장부, 모델만 가짜)와 `reading/domain/*Test`(순수 규칙), `ReadingSchemaMigrationTest`(V33) 다.
  실제 모델은 `ScriptSplitLiveTest`(`ACTTUB_SPLIT_LIVE_TEST=1` + `OPENAI_API_KEY` 가 있을 때만, 가짜 묶음 `src/test/resources/script-split/`)가
  본다 — 모델이 판마다 다르게 읽는 자리가 있어 묶음마다 90% 를 하한으로 둔다.

**원본 파일 (SOMA-593 C2)** — 제품 규칙의 정본: [reading.script](../../docs/specs/reading/script.md#규칙제약) 「원본 파일」

- 코드의 자리: `reading/app/ScriptUploadService`(올릴 자리·읽기·정리), 저장소 `adapter/db/PostgresScriptUploadRepository`(V34
  `script_uploads`), 스토리지 `adapter/storage/ObjectStorageScriptFiles`, 정리 스케줄러 `adapter/sched/ScriptUploadSweepScheduler`(매시
  15분, Asia/Seoul), 숫자와 객체 키는 `domain/ScriptFileRules`. 글자 뽑기는 `integration/document/DocumentText`(pdfbox·hwplib, 버전은 `build.gradle.kts`,
  둘 다 Apache-2.0)이고 docx·hwpx 는 zip 안 XML 을 StAX 로 직접 읽는다(DTD·외부 엔티티 끔, 풀린 XML 200MB 상한).
- 읽기는 트랜잭션 밖에서 객체를 임시 파일로 받아(§5-4) 뽑고 `raw_text` 를 한 문장으로 쓴다. 이미 읽은 행은 다시 받지 않는다.
  크기는 올릴 자리의 서명에 묶여 있고 읽기가 `head` 크기와 다시 견준다. PDF 는 내용 순서로 읽고 내용 캐시를 임시 파일에 둔다.
- 나누기 접수는 `upload_id` 면 저장된 글을 `raw_text` 로 써서 같은 순서를 탄다. 대본에 연결된 원본은 행의 글을 비웠으므로
  `PostgresScriptUploadRepository#find` 가 연결된 대본의 `scripts.raw_text` 를 돌려준다(그 글로 만든 대본이라 해시가 같다) — 그래서
  재전송·같은 글 판정이 글 길과 같다. `allow_duplicate` 이고 연결한 요청(`script_imports.upload_id`·`script_id` 가 같은 행의
  `request_id`)의 재전송이 아니면 422 `script_upload_used` 다. `script_imports.upload_id`(V34)를 함께 적고, 대본을
  만드는 두 자리(예시 대본의 접수, 워커의 완료)가 같은 트랜잭션에서 `script_uploads.script_id` 를 채우고 뽑은 글(`raw_text`)을 비운다(`linkUpload`).
- 삭제: 대본 삭제(`PostgresScriptRepository#delete`)와 탈퇴(`PostgresReadingAccountErasure`)가 행을 지우며 객체 키를 같은
  트랜잭션에서 장부 종류 `object_delete` 로 올리고 `next_attempt_at` 은 지운 행의 `expires_at` 최댓값이다(`reading/app/ScriptFileCleanup`,
  영상과 같은 이유 — 서명 주소가 살아 있는 동안 지우면 다시 올린 객체가 장부 밖에 남는다). 미연결 정리는 `kept_until` 이 빈 행은 `created_at`
  하루 전 것을, 찬 행은 `kept_until` 이 지났거나 판과 상관없이 가장 최근 `script_split` 결정이 granted 가 아닌 것
  (`PostgresScriptImportRepository#latestSplitDecision`)을 `FOR UPDATE SKIP LOCKED` 로 500개씩
  지우되 pending·running 나누기 작업이 쓰는 행은 남긴다. 스위치는 `SCRIPT_UPLOAD_SWEEP_ENABLED`(기본 켬, 테스트가 끈다).
- 실패 원본(V39): 읽기의 `Unreadable` 과 원본 탓인 나누기 실패(워커가 `keepFile` 로 가른다 — `KEPT_SPLIT_FAILURES` 와 모델 호출
  실패, 지문 불일치·한도는 빠진다)가 `recordFailure` 로 `failure` 를 적고, 같은
  문장에서 현재 판 결정이 granted 면 `kept_until` 을 채운다(`ck_script_uploads_kept_failure`: 시한은 이유가 있어야 한다). 나누기 실패는
  `PostgresScriptImportRepository#fail` 의 트랜잭션 안이다. 현재 문서 결정의 SQL 식은 `PostgresScriptImportRepository#splitDecision` 이고
  나누기 접수 게이트(`consent`)는 같은 규칙을 consent 의 `ReadingConsents` 에 묻는다. `saveText` 는 두 칸을 비운다.
- 읽기는 프로세스 전체 세마포어 하나(10초 기다림, 못 얻으면 429 `script_upload_busy`)를 잡고 같은 수의 일반 스레드 풀에서 받기·뽑기를
  하며(뽑기가 가상 스레드의 캐리어를 붙잡지 않게, SOMA-1405) 45초를 넘으면 끊고(interrupt, 뽑기는 읽을 때마다 끊김을 본다) 422
  `script_file_unreadable` 이다. 자리는 일이 실제로 끝날 때 돌려준다 — 끊어도 멈추지 않는 뽑기는 서버를 다시 띄울 때까지 읽기를 막으므로,
  새 라이브러리를 부르는 뽑기는 끊김을 보게 감싼다(hwplib 은 `StoppableHwpReader`, PDFBox 는 그리기 명령마다). 받기의 소켓 읽기는 일반
  스레드에서 끊기지 않아 가상 스레드에 두고 풀 스레드가 기다린다.
- 뽑기의 자원 상한: 표 칸까지 센 글자 수가 한도의 두 배를 넘으면 멈추고, zip 안 XML 은 풀린 200MB, hwp 는 hwplib 에 넘기기 전에
  압축 흐름을 상한 스트림으로 풀어 합 100MB 를 넘으면 읽지 않는다(hwplib 은 상한 없이 풀어 힙에 올린다). 게스트는 동의가 없어 행이 없으므로 이관은 이 표를 옮기지 않는다.
- 검증은 `ReadingUploadIT`(HTTP·Postgres·장부, 스토리지와 모델만 가짜)와 `DocumentTextTest`(형식별 표본) 다.

**고품질 목소리 (SOMA-500)** — 제품 규칙의 정본: [reading.cloud-voice](../../docs/specs/reading/cloud-voice.md)(두 경로의 입력·출력·오류, 한도, 동의)

- 고품질 음성은 모델·저장소 설정과 동의를 공통으로 지킨다. 무료 기간·Pro·무료 첫 리딩 판정, 일·월 한도, 호환 필드
  `daily_limit`·`daily_used` 의 뜻은 제품 정본을 따른다.
- Pro 성공 차감은 계정별 advisory transaction lock 안에서 월 합계를 재검사한다. 외부 합성·업로드는 트랜잭션 밖이다.
- 캐시 키는 `sha256(model + "\n" + voice + "\n" + text + "\n" + CACHE_FORMAT)`(`CloudVoiceService.hash`, `CACHE_FORMAT`=`wav2`) 이고 객체 키는 `reading-voice/{hash}.wav` 다. 캐시 적중은
  합성과 사용량 증가 없이 성공하고, 새 합성 성공만 일 사용량을 1 올린다(`PostgresCloudVoiceRepository`).
- 모델 호출에는 대사 원문 하나와 엔진의 목소리 이름만 싣는다(`GeminiVoiceEngine`·`S3ProVoiceEngine` 과 그 단계 어댑터).
  모델·목소리·키·단계는 엔진이 갖고, 캐시·사용량·붙들기는 `CloudVoiceService` 가 갖는다.
- V24 의 `reading_voice_cache(hash PK, model, voice, byte_size, created_at)` 와 V114 의 `stage`(만든 단계, 비어 있어도 된다)는
  사용자와 연결하지 않는다.
  `reading_voice_usage(user_id, day, lines, PK(user_id, day))` 는 탈퇴 때 바로 지운다(`PostgresReadingAccountErasure`).

**상대역 목소리 목록과 샘플 (SOMA-1265)** — 제품 규칙의 정본: [reading.cast](../../docs/specs/reading/cast.md)(「목소리 목록」, 자동 규칙)

- 목록 자료는 `src/main/resources/reading/voice-sets.json` 한 곳이고 샘플 파일은 같은 폴더의 `voice-samples/` 에 둔다. 부팅 때
  읽고 모양(목록 셋 — 고품질 엔진마다 `gemini`·`s3-pro` 와 기기 `device`, 성별마다 자리 다섯, 이름 두 말, 있는 샘플 파일, 알려진 스타일, 모든
  목록에서 같은 자리의 같은 스타일, 이 서버 엔진의 목록)이 틀리면 뜨지 않는다. 앱의 넣어 둔 목록은
  이 파일의 사본이고 앱 시험이 둘이 같은지 본다.
- 샘플 경로는 `/v2/public/**` 라 게이트·토큰 검증 밖이고, 앱 판과 무관한 정적 파일이라 `ClientVersionFilter` 도 보지 않는다(앱은 재생기에 주소만 넘긴다).
  목록에 적힌 파일만 준다. 파일을 바꿀 때는 이름을 바꾼다(하루 캐시).
- 자동 배정은 `VoiceAssignment` 하나가 하고 자리 번호 순서만 쓴다. 목록 자료를 읽지 않는다.

### 6-15. 연습 0.1.0 — 스키마(V14)와 영상 보관함 (SOMA-546)

> 제품 규칙의 정본: [practice/](../../docs/specs/practice/README.md)(「0.1.0 스키마 전환」, 「연습 자료의 이관·삭제·탈퇴」 표, 옛 경로를 내린 것), [practice.record](../../docs/specs/practice/record.md)(올리기 세 구간·한도·시한), [practice.library](../../docs/specs/practice/library.md)(보관함·상세·삭제·파일만 파기·포스터, 묶음 목록·속성), [practice.start](../../docs/specs/practice/start.md)(시작·재시도, 경험 판, 판정 순서), [practice.resume](../../docs/specs/practice/resume.md)(이어하기), [practice.analyze](../../docs/specs/practice/analyze.md)(상태·취소, 분석 조회, 게스트 하루 한도), [practice.coach](../../docs/specs/practice/coach.md)(대화 시작·답장·조회, `reply_limit`), [practice.note](../../docs/specs/practice/note.md)(노트·평가, `my_rating`), [practice.memory](../../docs/specs/practice/memory.md)(배우 기억), [practice.feedback](../../docs/specs/practice/feedback.md)(이탈 설문, 운영 피드백 조회)

- **넓히기만 한 V14**: 새 테이블 열(`videos`·`video_transcripts`·`practices`·`analyses`·`coach_conversations`·
  `coach_messages`·`coach_notes`·`actor_memories`·`practice_feedback`·`ai_jobs`)과, `upload_intents` 에 NULL 허용
  컬럼 셋(`request_id`·`request_fingerprint`·`video_id`), `users` 에 `exit_survey_asked_at`·`memory_epoch`. **옛
  테이블은 건드리지 않는다** — `practice_sessions`·`transcripts`·`summaries`·`anomalies`·`coach_sessions`·
  `coach_turns`·`coaching_handoffs`·`practice_reports`·`actor_memory_entries`·`external_operations` 는 V14 뒤에도
  구조가 그대로였다. 그 가운데 옛 연습 흐름의 다섯 표와 옛 기억 표는 V110 이 지웠다(§5-1).
  전환의 순서와 옛 테이블을 지우는 때는
  specs/practice 「0.1.0 스키마 전환」이 정본이다.
  - 값 목록은 text + CHECK 이고 Java enum 은 `platform/schema` 에 있다. 옛 테이블의 값 목록은 그대로 두고
    새 테이블이 자기 것을 갖는다 — `coach_conversations` 의 종료 사유에는 신형의 `system_failure` 가 하나 더 있다.
  - `ai_jobs.failure_reason` 에는 CHECK 를 두지 않는다(분류가 열린 목록이다 — 옛 `external_operations.error_code` 와 같다).
  - **부분 유일 인덱스 둘**: `uq_practices_open_root`(묶음당 closed 아닌 회차 하나 — 409 `practice_in_progress` 가
    여기서 나온다)와 `uq_upload_intents_user_request`(옛 행의 NULL 요청 id 들이 서로 부딪히지 않는다).
  - Schema Entity 없이 native SQL 만 쓰는 표는 `EntityMappingIT.AWAITING_MAPPING` 에 적는다.
- **보관함**(`/v2/videos/**`, `library/video`)
  - 예약 장부(`upload_intents`)가 요청 id·지문·객체 키·시한·확정 `video_id` 를 들고 있어 마무리 재전송이 같은 영상을
    돌려준다.
  - **총량 검사와 확정은 `users` 행을 `FOR UPDATE` 로 잡은 한 트랜잭션**이다 — 한도 직전에 겹쳐 온 확정 둘 가운데
    하나만 통과한다. **바깥 호출(저장소)은 그 트랜잭션 밖이다**(§5-4): 주소를 받고 올라온 객체를 확인하는 일은
    서비스가 한다.
  - 시한이 지난 마무리는 예약을 `expired` 로 닫으며 **미확정 객체의 삭제를 같은 트랜잭션에서 장부**(`object_delete`)에
    올린다.
  - 마무리 없이 시한이 지난 예약은 `video/adapter/sched/UploadIntentSweepScheduler` 가 60초마다(`UPLOAD_INTENT_SWEEP_INTERVAL_MS`)
    200개씩 `FOR UPDATE SKIP LOCKED` 로 잡아 같은 방식으로 닫는다. 같은 일을 겸하던 옛 분석 워커의 정리는 SOMA-1140 에서
    지웠다. 스위치는 포스터와 같이 `ANALYSIS_WORKER_ENABLED` 와
    `UPLOAD_INTENT_SWEEP_ENABLED`(테스트는 후자를 전역으로 끈다)다.
  - 목록의 커서는 저장 시각과 id 다.
  - 삭제는 참조 확인과 삭제를 **영상 행을 잠근 채** 한다(회차 시작과 겹쳐도 하나만 성공한다). 지운 영상과 포스터
    객체는 장부로 간다. 파일만 파기해도 `poster_key` 는 `object_key` 처럼 행에 남지만 객체는 없다.
  - 파일만 파기도 **영상 행을 잡은 뒤** 공개 참여작(`challenge_entries.visibility='public'`)을 본다. 참여와 공개 전환이 같은
    영상 행을 `FOR UPDATE` 로 잡고 파기 여부를 보므로(§6-17) 둘 중 먼저 잡은 쪽만 성공한다. 잠그기 전에 보면 그 사이 공개된
    참여작의 영상이 파기된다(`VideoRepositoryIT.purgeFileWaitsForAnEntryThatIsBeingPublished`).
  - **포스터**(`videos.poster_key`·`poster_attempts`, V23, SOMA-562): `video/app/VideoPosterWorker` 가 뒤에서
    `poster_key` 가 빈 영상을 하나씩 집는다. 스케줄러(`adapter/sched/VideoPosterScheduler`)는 10초마다
    (`VIDEO_POSTER_POLL_INTERVAL_MS`) 자기 스레드 하나에서 일감이 없을 때까지 비운다.
    - **한 번은 집기 · 받기 · 뽑기 · 올리기 · 붙이기다.** 집기는 `FOR UPDATE SKIP LOCKED` 로 한 행을 잡아
      `poster_attempts` 를 올리고 커밋한다 — 도중에 죽은 시도도 센다(`VideoRules.POSTER_MAX_ATTEMPTS`). 받기·ffmpeg·올리기는
      트랜잭션 밖이다(§5-4). 추출은 `integration/media/PosterFrameExtractor`(분석과 같은 `FfmpegLock`)이고, 키는 영상 옆
      `videos/{사용자}/{요청}.poster.jpg`(`VideoRules.posterKey`)라 다시 만들어도 같은 키에 덮어쓴다. 실패는
      `VideoPosterWorker.generate` 가 보고한다.
    - **붙이기는 주인의 `users` 행 → 영상 행 순서로 잡는다**(탈퇴·3년 파기와 같은 순서). 붙이지 못하면 올린 포스터의
      삭제를 같은 트랜잭션에서 장부에 올린다.
    - **스위치가 둘이고 둘 다 켜져야 돈다**: `ANALYSIS_WORKER_ENABLED`(분석·기억·챌린지 리포트 워커와 공유 — 격리 복원 때 함께 끄는 스위치는
      [DEPLOY-HOME §7](../../docs/deploy/DEPLOY-HOME.md#7-db와-호스트-복구))와 `VIDEO_POSTER_ENABLED`(포스터만). 테스트는 후자를 전역으로
      끄고 워커를 직접 부른다.
  - **챌린지 얼굴 모자이크**(`challenge_entries.face_mosaic`·`mosaic_status`·`mosaic_key`·`mosaic_attempts`, V54, SOMA-809):
    `challenge/app/EntryMosaicWorker` 가 포스터와 같은 모양(집기 · 받기 · 만들기 · 올리기 · 붙이기)으로 돈다. 만들기는
    `integration/media/FaceMosaicRenderer`(ffmpeg 로 30fps 프레임을 풀어 YuNet(`YuNetFaceDetector`, openpnp OpenCV)으로 얼굴을 찾고
    넓힌 상자를 픽셀 모자이크한 뒤 다시 압축)이다. 붙이기는 `users` → 참여작 → 영상(`FOR SHARE`) 순서로 잡고, 붙이지 못하면 사본을
    장부에 올린다. 공개 조건(`ChallengeVisibility.PUBLIC_ENTRY`)과 종료 집계는 `NOT face_mosaic OR mosaic_status='ready'` 를 더하고,
    다른 사람의 재생 주소는 `EntryCards` 가 모자이크본으로 바꾼다. 스위치는 `ANALYSIS_WORKER_ENABLED` 와
    `CHALLENGE_MOSAIC_ENABLED`(테스트는 후자를 전역으로 끈다).
  - **이관**은 `account/transfer/app/VideoOwnership`(구현 `library/video/adapter/db/PostgresVideoOwnership`)이 `videos` 와 **예약 장부**를 함께 옮긴다(§6-9의 순서에서 올린 영상 바로
    뒤다). 예약을 두고 가면 옛 게스트의 대기 업로드가 마무리될 자리를 잃는다.
- **회차**(`/v2/practices/**`, `coaching/practice` 의 0.1.0 코드)
  - 시작은 **회차 하나와 분석 작업 하나를 한 트랜잭션**에서 만든다.
  - **잠그는 순서가 규칙을 세운다**: 시작은 **영상 행**(보관함의 삭제·파기와 같은 행)을 잡고, 이어하기·재시도는
    **묶음의 첫 행**을 잡으며, 게스트의 하루 한도는 **사용자 행**을 잡고 센다(`PostgresPracticeRepository#overQuota`,
    `ai_jobs` 의 `analyze` 를 센다).
  - 경험 판은 `PracticeRules.threeLayers` 가 정한다.
  - 차수는 묶음 잠금과 `uq_practices_root_ordinal` 로 발급한다.
  - 취소는 작업의 **lease 를 지워** 늦은 완료와 재큐를 막는다.
  - **시작 때의 묶음 제목**(`PracticeCreateRequest.title`, SOMA-671)은 첫 행의 `practices.title` 에 회차와 같은 INSERT 로
    들어간다 — 묶음 속성 수정(`PATCH …/group`)과 같은 칸·같은 200자(`PracticeRules.GROUP_TITLE_MAX_CHARS`)이고, 앞뒤 공백을 떼며
    공백뿐이면 NULL 이다(`PracticeRules.title`). 이어하기는 제목을 받지 않고(DTO 에 칸이 없어 unknown key 422, §6-3) 새 행의
    title 은 NULL 이다. **지문에는 제목이 있을 때만 붙인다** — 제목 없는 요청의 지문이 이 변경 전과 같아야 배포를 걸친 재전송이
    `request_fingerprint_mismatch` 로 바뀌지 않는다.
  - **세션 목적**(`PracticeCreateRequest.session_purpose`, SOMA-719)은 `evaluate`·`stuck`·`character`·`concern` 중 하나이고, 첫 행의
    `practices.session_purpose`(V46, NULL 허용 + CHECK)에 회차와 같은 INSERT 로 들어간다. 다른 값·공백은 422 배열(`@Pattern`)이다.
    이어하기는 목적을 받지 않고 새 행에 묶음 첫 행의 목적을 COALESCE 로 물려준다. 지문에는 목적이 있을 때만 붙인다(제목과 같은 까닭).
    목적이 NULL 인 회차(옛 앱)는 코치가 지금 연습 루프 그대로다. 목적이 있으면 코치는 `coaching/coach/domain/PurposeRouter` 의 목적별
    단계표를 타고, 대화 응답 `CoachConversation.purpose` 에 답 버튼·AI가 본 장면·받아 적은 대사·결과 카드·인물 카드를 싣는다
    ([practice.coach 「목적별 코칭」](../../docs/specs/practice/coach.md#목적별-코칭-soma-719)).
  - **회차의 포스터**(`Practice.poster_url`, SOMA-671): 회차 SELECT 가 `videos` 를 LEFT JOIN 해 `purged_at IS NULL` 인 영상의
    `poster_key` 만 읽는다. 서명은 `practice/app/PracticePosters` 포트 →
    `adapter/storage/ObjectStoragePracticePosters` 이고 보관함과 같은 10분(`PracticeRules.POSTER_URL_TTL_SECONDS`)이다.
    서비스가 응답 직전에 채우므로 목록도 회차마다 쿼리를 더하지 않는다(서명은 바깥 호출이 아니다). 스토리지가 없는 기동은 null.
- **`ai_jobs` 장부**(`platform/ledger/AiJobLedger`, `operation/PostgresAiJobLedger`): 상태와 lease 의 뜻은
  [공통 규칙 「공통 상태」](../../docs/specs/common.md#공통-상태)가 정본이다. 종류는 `platform/schema/AiJobKind`.
  선점(`claimNext`)은 `pending` 과 lease 가 지난 `running` 을 `FOR UPDATE SKIP LOCKED` 로 집는다 — 네 종류의 워커가 모두
  `reclaimExpired=true` 로 부른다(SOMA-1105). 집은 워커가 죽어도 작업이 running 으로 남지 않는다. 시도 수는 선점마다 오르고
  `release` 는 `attempt_count` 를 되돌리지 않는다. 3회 뒤 `sweepMaxAttempts` 가 닫고, 시도를 다 쓴 채 lease 가 지난 `running` 은
  각 기능의 정리가 `failExpired` 로 닫는다. `failure_reason` 에는 CHECK 가 없다(분류가 열린 목록이다).
  이 표에 쓰는 것은 이 장부뿐이다. 다른 기능은 작업을 넣을 때 `enqueue`(기억 갱신은 활성 계정에만 넣고 기억 세대를 적는
  `enqueueForActiveAccount`), 대상을 지우거나 취소할 때 `cancel` 을 부른다. 셋 다 부르는 쪽의 트랜잭션에 참여해, 작업과 그 대상이
  함께 생기거나 함께 없다(`AiJobLedgerIT`). 탈퇴와 연습 삭제의 닫기는 §6-8·§6-15 의 자리가 한다.
- **분석 결과**(`analyses`, `coaching/analysis`): 워커는 **한 클래스**(`AnalysisWorker`)이고 저장소·빈도
  하나다 — 0.1.0 `PracticeAnalysisStore`
  (={`ai_jobs`} + `analyses`·`video_transcripts`). 옛 `external_operations` + `summaries` 저장소는 SOMA-1140 에서 지웠다. 영상을 내려받고 검증값을 견주고 실패를 분류하고 lease 를 다루는
  규칙이 한 벌이어야 하기 때문이다. 스케줄러는 등록된 워커를 모두 돌린다.
  - **완료는 한 트랜잭션이고 그 안에서 주인과 계정 상태를 다시 본다.** lease 가 재선점됐으면 완료가 거절되고
    트랜잭션이 통째로 되돌아간다.
  - 기록의 불변은 `ON CONFLICT DO NOTHING` 이 지킨다. 받아쓰기의 영상당 하나는 `uq_video_transcripts_video` 다.
  - 예약 장부에 **검증값이 없는 영상은 견주지 않는다** — 없는 것을 불일치로 보면 그 회차가 재큐만 되풀이하다 실패한다.
- **코치 대화**(`/v2/coach/**`, `coaching/coach` 의 0.1.0 코드)
  - 코치의 행동 규칙은 `CoachEngine`·`CoachPrompt` 가 그대로 갖고 있고(제품 규칙은 [practice.coach](../../docs/specs/practice/coach.md), 구현은 §7·§8), 새 저장소는 엔진이 쓰는
    `CoachSessionSnapshot` 을 `practices`·`analyses`·`videos`·`coach_*` 에서 만들어 건넨다.
  - 답장의 **바깥 호출(LLM)은 트랜잭션 밖**이고 저장할 때 대화 행을 잠가 `state_revision` 을 다시 본다(§5-4).
- **연습 노트**(`coach_notes`) — 생성기가 낸 **원문 전체**를 `legacy_report` 에 함께 둔다. 컬럼 이름은 옛 것이지만
  신형도 여기에 둔다. 옛 공개 필드를 읽던 화면이 그대로 쓰는 호환 응답의 재료다.
- **노트 평가**(`note_ratings`, V22, SOMA-558)
  - 한 행은 `uq_note_ratings_note_user` 가 지킨다(행동은 [practice.note](../../docs/specs/practice/note.md)). **멱등은 행의 `request_id` 가 한다** — 행이
    덮어쓰이므로 지문 칸을 따로 두지 않고 저장된 값과 견준다.
  - 쓰기는 탈퇴와 같은 `users` 행을 `FOR UPDATE` 로 잡고 활성인지 다시 본다(§6-8). 구현은 `coach/app/NoteRatingService`·
    `coach/adapter/db/PostgresNoteRatingStore`, 실 DB 검증은 `NoteRatingIT` 다.
  - **이관**은 `NoteRatingOwnership`(설문 다음), **탈퇴**는 `PostgresCoachAccountErasure`(자리 `NOTE_RATINGS`)다.
- **배우 기억**(`actor_memories`) — 갱신 예약은 `coach/app/ConversationClosedListener` → `memory` 이고 요청 id 를
  회차에서 만든다. 워커는 분석과 같은 추출기·같은 재시도 규칙이며 저장은 한 트랜잭션에서 지금의 주인에게 하고 계정
  상태와 세대(`ai_jobs.memory_epoch`)를 다시 본다.
- **이탈 설문**(`practice_feedback`) — 선점은 `UPDATE users … WHERE exit_survey_asked_at IS NULL` 한 문장이다(계정 행의 칸이라 `auth` 의 `ExitSurveyAsk` 가 고친다. 나이 확인은 `AgeConfirmation`, 기억 세대는 `MemoryEpoch`. 구현 `PostgresAccountRowMarks`). 시트
  구현이 아직 없다. 자리 지킴이(`adapter/sheet/LoggingExitSurveySheet`)는 **보낸 척하지 않고 실패로 남긴다** — 성공을
  돌려주면 그 설문이 재전송 대상에서 빠져 시트가 붙는 날 영영 복제되지 않는다.
- **운영 조회**(`GET /v2/admin/ops-core` 의 `activity_rows`·`signup_rows`·`features.challenges`·`upload_only_rows`,
  `GET /v2/admin/advisor-sessions`) — 응답 칸과 뜻, 팀 처리, 싣지 않는 값은 [app.admin-ops](../../docs/specs/app/admin-ops.md)가
  정본이다. 운영 피드백(`GET /v2/admin/feedback`)은 [practice.feedback](../../docs/specs/practice/feedback.md)이다. 조건부 빈과 토큰은 §6-21.
  - ops-core 는 `admin/ops-core.sql` 한 질의가 만든다. 가명은 `md5(user_id)` 앞 8자리이고 팀은 공통 `team`(운영 이메일과
    `exclude_actors`)이다. 코칭 기록은 0.1.0 이관 전후 같은 id 를 한 번만 읽는 `ps_all` 을 재사용한다.
  - `upload_only_rows` 는 `status='finalized'` 인 업로드만 읽고 미래 완료 시각은 뺀다. 신형은 `video_id`, 구형 이관은 같은 소유자의
    `object_key` 로 영상 후보를 찾고, 후보 중 하나라도 연습·챌린지에 연결되거나 `purged_at` 이 있으면 뺀다. 옛 연습의 올리기는
    옮길 때 `video_id` 가 채워졌고 그 영상이 회차에 연결돼 있어 같은 규칙으로 빠진다. 영상 키는 유일하지 않으므로 첫 후보만 보고
    판정하지 않는다.
  - 운영 피드백 조회의 연락처·원본 user id·이메일은 projection 과 DTO 에 없다. 팀 판정은 `ADMIN_OPS_EXCLUDE_EMAILS` 와
    `exclude_actors`(ops-core 와 같은 검증)다.
  - 자문단 대화의 자문위원 판정은 코치 성격 배정과 같은 `coaching/direct-video/personas/advisors.txt`(이메일 SHA-256, 소문자·앞뒤
    공백 제거)를 DB 에서 같은 방식으로 해싱해 대조한다.
  - 실 DB 검증은 `AdminEndpointIT` 다.
- **연습 자료의 이관·삭제·탈퇴** — 제품 규칙은 specs/practice 의 처리표다.
  - **이관**은 `user_id` 가 있는 행을 한 트랜잭션에서 옮긴다: 예약 장부 → `videos` → `practices`
    → `external_operations`·`ai_jobs` → 배우 기억 → 리딩 → 설문 → 노트 평가 순이다(§6-9의 잠금 순서에 이어진다). 분석·대화·노트·
    받아쓰기는 그 행에 매달려 따라간다.
  - **대화 중 탈퇴**: 코치 응답의 저장은 대화 행과 함께 `users.status` 를 본다(분석의 완료가 같은 자리에서 같은 확인을 한다).
- **데이터 전환** — 옛 표의 자료를 0.1.0 표로 옮기는 일은 끝났다. 운영은 2026-11-27 에 옛 연습을 모두 같은 id·같은 주인으로
  옮겼고 dev 에는 옛 연습이 없었다. 옮기는 명령(`platform/migration`, `POST /v2/admin/practice-migration`)과 새 표에 없는
  연습을 옛 표에서 읽던 자리는 지웠다(git 이력에 있다).
  - **대응표는 남는다**(`practice_migration_entries`, V15, 주인 `coaching/practice`). 고른 원본 하나에 한 줄이고
    (`(source_table, source_id)` 유일), 옮긴 것은 `target_id` 를, 옮기지 않은 것은 `skip_reason` 을 적었다. 쓰는 코드는 없고
    관리자 지표(`admin/ops-core.sql`)가 옮겨진 옛 요약·작업을 두 번 세지 않으려고 읽는다.
  - **옮기지 않은 원본은 `skip_reason` 과 함께 적혀 있다.** 임의로 닫거나 지우지 않았고, 옛 연습 흐름의 표에 있던 것은 V110 이
    지우기 전에 R2 에 남겼다(§5-1). 사유의 뜻:
    한 연습의 옛 대화 가운데 최신이 아닌 것(`superseded_conversation`), 새 표에 이미 값이 있던 배우 기억(`memory_exists`),
    같은 영상의 두 번째 전사(`transcript_conflict`), 한 연습의 두 번째 요약(`analysis_conflict`), 한 대화의 두 번째 노트
    (`superseded_note`). 최신이 아닌 대화에 딸린 노트는 고르지도 않아 대응표에 줄이 없다.
  - **작업 장부는 끝난 `analyze`·`memory_update`만 `ai_jobs`로 옮겼다.** `coach_start`·`coach_reply`·`report` 장부 행은 옛
    표에 남는다. 옮긴 작업의 `memory_epoch` 는 NULL 이다(옛 예약에는 세대가 없고, NULL 은 "세대를 견주지 않는다" 는 뜻이다).
  - **이름을 바꾸지 않았다**: 기존 갈래 노트는 `legacy` 형식에 옛 종류(analysis·expression) 그대로이고, 신형 노트만
    `v2`다. 관찰 기록도 신형 기록만 `video_record_v1`이고 구형은 `legacy` 형식에 원문 그대로다. 대화의 종료 사유만
    새 어휘로 옮겼다(`actor_finished`→`user_ended`, `turn_budget`→`limit`, `interrupted`·`gap_stated`→`exhausted`). 옛 대화에는
    시작 요청 id 가 없어 **세션 id 를 그대로** 썼고, 옛 턴의 요청 id 는 비어 있다.
  - **새 표가 없어 옮기지 않은 옛 자료**: `anomalies`는 옛 표에 남는다. `coaching_handoffs`와 배우 기억의 성별·나이는 옮기지
    않고 V110 이 지웠다(성별·나이는 프로필의 것이고, 자유 입력 나이로 생년월일을 추정하지 않는다. 값은 R2 에 있다). 새 표
    `practice_feedback`에는 옛 시트 자료가 없다.
  - **화면이 보이던 남은 자료는 V109가 옮겼다(SOMA-1197).** 최신이 아닌 대화(`superseded_conversation`)는 턴과 그 대화의 가장
    최근 리포트(`note`)와 함께 회차 행의 `practices.previous_conversations`(jsonb 배열, 최근 것부터)에 담았다. 상태·종료 사유는
    옛 값 그대로이고 요약 id(`summary_id`)는 관리자 지표가 주인을 찾는 데 쓴다. 새 표에 같은 칸이 없던 옛 기억 네
    칸(goal·blockage·speech_self·speech_actual)은 `actor_memories` 의 장면 없는 행(출처 연습 없음)으로 넣었다. 한 대화의 두 번째
    노트(`superseded_note`)와 `memory_exists` 기억은 화면에 보이지 않던 것이라 옮기지 않았다. 대응표는 이 옮기기를 적지 않는다.
- **옛 연습의 앞선 대화를 읽는 경로**(행동은 specs/practice 「0.1.0 스키마 전환」)
  - 회차 상세의 `previous_conversations` 는 `practice/adapter/db/PostgresPreviousConversations` 가 회차 행의 배열에서
    읽는다. `GET /v2/coach/conversations/{id}` 는 대화 표에 없는 대화를 그 배열에서 찾는다.
  - `GET /v2/practices/{id}/note` 는 노트 표에 노트가 없는 회차면 앞선 대화의 노트 가운데 가장 최근 것을 새 봉투에 담아 낸다.
  - 이 경로들은 배열을 고치지 않는다. 주인 확인은 회차의 `user_id` 다. 옮기기 전후 응답이 같은지는
    `LegacyStorageCompatibilityIT` 가 V108 에 심은 옛 자료를 V109·V110 으로 올려 확인한다(기준 파일
    `frozen/legacy-practice-leftovers.json`).
- **되돌리기**(specs/practice 「0.1.0 스키마 전환」, BRANCHING-STRATEGY 「DB와 배포 안전성」) — 내리기 마이그레이션은
  없다. 대신 **더하기만 한다**: V14·V15 는 새 표와, 예약 장부의 NULL 허용 컬럼 셋, `users` 의 둘만 더했고 옛 표의
  모양은 한 칸도 바뀌지 않았다(`flyway/PracticeRollbackCompatibilityTest` 가 V13 과 최신의 fingerprint 를 옛 표만
  추려 견준다). Hibernate 의 `ddl-auto: validate` 는 **매핑이 없는 여분 표를 보지 않으므로** 직전 태그의 서버가
  새 표가 있는 DB 에서 그대로 뜬다. 배포 절차는 [DEPLOY-HOME.md](../../docs/deploy/DEPLOY-HOME.md) 의 롤백 절과
  같고, 사람이 밟아야 하는 확인(직전 태그 이미지로 옛 화면 읽기)은 배포 파이프라인의 일이다.
- **옛 경로를 내린 뒤**: 게스트 기능표에서도 `/v2/uploads/**`·`/v2/practice-sessions/**` 를 뺐다.
  `CoachReadsProfileIT` 는 새 코치 경로에서 프로필·기억을 읽는 규칙과 조회 실패의 폴백을 검증한다. 옛 저장 형식의
  회귀 검사는 테스트 전용 어댑터로 유지하며 이 어댑터는 운영 산출물에 포함하지 않는다.

### 6-16. 챌린지 개설·목록 (0.1.0)

> 제품 규칙의 정본: [challenge/](../../docs/specs/challenge/README.md)(게이트, 삭제·탈퇴 표, 공개 조건·개인 노출 조건), [challenge.create](../../docs/specs/challenge/create.md)(개설·삭제·운영 개설·moderation, 정규화·한도·오류 코드, 오늘의 챌린지), [challenge.browse](../../docs/specs/challenge/browse.md)(목록 탭·정렬·커서·검색, `featured`·`more_count`)

- 게이트는 `adapter/web/ChallengeMembers` 한 곳이다. 이후 챌린지 절(6-17~6-20)의 회원 경로도 이것을 지난다.
- 개설의 검사·쓰기는 활성 사용자 행 잠금 아래 하므로 동시 개설·탈퇴 뒤 늦은 쓰기가 새 행을 만들지 않는다. 삭제된 챌린지의
  moderation 변경은 `PostgresChallengeRepository.moderate` 가 404 로 막는다.

### 6-17. 챌린지 참여·랭킹·조회수 (0.1.0)

> 제품 규칙의 정본: [challenge.entry](../../docs/specs/challenge/entry.md)(참여·수정·삭제, 영상 길이, 오류 코드·한도), [challenge.browse](../../docs/specs/challenge/browse.md)(참여작 목록·순위·스냅숏 커서, 종료 랭킹 `ranking_state`, 조회수, P03), [challenge.react](../../docs/specs/challenge/react.md)(공유 링크 `/e/<id>`와 `GET /v2/public/entries/{id}`)

- 참여와 공개 전환의 검사·쓰기는 사용자 → 챌린지 → 영상 행을 잠근 한 트랜잭션이라 챌린지 삭제·영상 파기·보관함 삭제·탈퇴와
  겹쳐도 한쪽만 성공한다(`PostgresEntryRepository`).
- 종료 랭킹 집계는 챌린지 행을 잠그고 한 번 한다(`ChallengeSettlement.settle` 은 집계와 확정 시도, `aggregateIfDue` 는 집계만 —
  반응(`EntryLocks`)과 목록 조회가 부른다. 매시 일은 `CHALLENGE_SETTLEMENT_ENABLED`). likes 정렬의 첫 조회는
  전체 순서와 순위를 `entry_ranking_snapshots`에 굳히고 커서는 그 위치다.
- 조회 사건은 `entry_view_events`에 조회수 증가와 한 트랜잭션으로 남긴다.
- 공유 프레임(SOMA-1156, `EntryShareFrameService`): 영상 합성은 `shareFrameRenderExecutor`(`EntryShareFrameExecutor`, 스레드 하나, 줄 8)가 하고 ffmpeg 는
  `FfmpegLock` 차례다. 만드는 중·실패는 프로세스 메모리에만 있어 재시작하면 다음 요청이 다시 만든다(인스턴스끼리 공유하지 않는다).
  만든 키는 `challenge_entries.share_frame_keys`(V100, text[])에 붙인다 — 붙이기는 모자이크본처럼 사람 → 참여작 → 영상을 잠그고,
  그 사이 지웠거나 원본 고르기(모자이크)가 바뀌었거나 파기·탈퇴했으면 붙이지 않고 장부로 보낸다. 정리는 참여작 삭제·모자이크 변경
  (`PostgresEntryRepository`), 파일 파기(`PostgresVideoRepository.purgeFile`), 탈퇴와 탈퇴 3년 뒤의 파기(`EntryMediaPurge`, 구현 `PostgresEntryMediaPurge`)가 모자이크본과
  같은 자리에서 한다. 미리보기 한 장면은 요청 안에서 저장소 주소의 앞부분만 읽고 락을 잡지 않는다. 얼굴 가림을 켰는데 모자이크본이
  아직 없으면 `EntryShareFrameService`가 읽은 값으로 422 `mosaic_not_ready`를 내고 원본에 씌우지 않는다(「없음」 미리보기는 예외). 읽은 뒤
  모자이크가 바뀌면 붙이기의 원본 고르기 검사가 장부로 보낸다.
- 공유 조회(`GET /v2/public/entries/{id}`)의 IP별 한도는 웹 서버가 받은 `X-Forwarded-For`를 그대로 넘긴 값으로 센다(§6-13).

### 6-18. 챌린지 반응·차단·신고 (0.1.0)

> 제품 규칙의 정본: [challenge.react](../../docs/specs/challenge/react.md)(좋아요·저장·댓글, 저장 목록), [challenge.block](../../docs/specs/challenge/block.md)(차단), [challenge.report](../../docs/specs/challenge/report.md)(신고·운영 판정·`target_version`·`target_text`)

- 반응·신고의 잠금 순서는 사람(`users`, id 순 — 행동하는 사람은 쓰기, 작성자는 읽기) → 챌린지(마감 뒤 첫 변경이면 마감 집계)
  → 참여작이다(`EntryLocks`. 사람 행의 잠금은 auth 의 `AccountRowLock` 이 내준다: 쓰기 `lockActive`·`lockRow`, 읽기 `lockShared`). 참여작 수정·삭제도 사용자 → 챌린지 → 참여작 순서라 서로 기다려도 원을 만들지 않는다. 행동하는
  사람이 활성이 아니면 여기서 403 이다. **차단 행은 잠그지 않는다** — 차단 켜기가 두 사람의 `users` 행을 같은 순서로 잠그므로
  반응과 차단이 겹치면 먼저 잡은 쪽이 끝난 뒤 다른 쪽이 조건을 다시 본다. 차단 켜기는 `UserBlocking.block` 한 길이고 챌린지의
  `PUT /v2/me/blocks/{user_id}`와 게시판의 `POST /v2/community/blocks`가 함께 쓴다(받는 상대만 다르다 — 챌린지는 활성 회원,
  게시판은 탈퇴한 사람도). 신고 저장과 숨김은 대상 행을 잠근 한 트랜잭션이고,
  운영 판정도 대상 행을 잠그고 한다. 챌린지 신고는 챌린지 행을 잠근 채 처리 전 신고의 서로 다른 신고자 수를 세어 임계값
  (`ChallengeRules.CHALLENGE_REPORT_THRESHOLD`)에 닿으면 `review` 로 올린다(`PostgresEntryReportRepository`).
- 좋아요 수는 연결 행을 다시 센다(§7 머리말 1번).
- POST `/v2/reports`는 옛 연습 리포트 작업(`create_report_v2_reports_post`)이 아니라 챌린지 신고
  (`create_challenge_report_v2_reports_post`)다. V19는 `entry_saves`·`entry_comments`·`entry_reports`를 더한다.
- **공개 참여작 AI 검사**(V70, SOMA-907): 언제 검사 차례가 되고 판정마다 어떻게 보이는지는 challenge.report 가 정본이다. 검사
  차례는 `challenge_entries.moderation_status='pending'` 이고, `challenge/app/EntryModerationWorker`
  가 집기(시도 수를 올려 커밋) · 판정 받기(`EntryModerationModel`, Gemini — 원본 영상 + 챌린지 대사 + 캡션, 트랜잭션 밖) ·
  붙이기로 돈다. 붙이기는 신고와 같은 순서(챌린지 마감 집계 → 참여작 행)로 잡고, 집은 뒤 캡션이 바뀌었거나 다른 시도가
  앞섰으면 버린다. 실패 상한은 `ChallengeRules.MODERATION_MAX_ATTEMPTS`, 통과작을 숨기는 신고자 수는
  `PASSED_ENTRY_REPORT_THRESHOLD` 다. AI 신고는 `entry_reports.source='ai'`, `reporter_id` 없음이다. 운영이 풀면(dismissed)
  그 대상에 남은 received 신고가 없을 때만 AI 판정(`flagged`·`review`·`failed`)을 `passed` 로 바꾼다(`PostgresEntryReportRepository`). 스위치는
  `ANALYSIS_WORKER_ENABLED` 와 `CHALLENGE_MODERATION_ENABLED`(테스트는 후자를 전역으로 끈다), 모델은
  `CHALLENGE_MODERATION_MODEL`(없으면 `GEMINI_MODEL`)이다. V70 은 이미 공개된 참여작을 한 번 검사 차례로 둔다.
  화면이 검거나 배우가 보이지 않아도 대사를 연기하는 목소리가 들리면 `passed` 다(face 만 false, SOMA-1082). 목소리 연기도
  없는 빈 화면·화면 녹화·무관한 내용만 `review` 로 올린다(판정 지시문은 `EntryModerationPrompt`). 이 판정 기준은 아직
  challenge.report 에 없다.

### 6-19. 챌린지 AI 리포트 (0.1.0)

> 제품 규칙의 정본: [challenge.ai-report](../../docs/specs/challenge/ai-report.md)(요청·조회, 한도, 표본 선정, 입력은 영상과 대사, 출력 모양·금지 어휘, 3회 실행, 저장 직전 재확인, 파기)

- 요청은 참여작 행을 잠가 같은 참여작의 동시 요청과 삭제를 줄 세운다.
- 워커(`ANALYSIS_WORKER_ENABLED` 스위치를 공유)는 `AiJobLedger`로 작업을 집는다. 모델 포트(`ChallengeReportModel`)는
  영상과 챌린지 대사만 받는다 — 코치 대화·장면 입력·배우 기억을 실을 자리가 없다. Gemini 구현은 저장소에서 받은
  영상들을 라벨(내 영상·S1…)과 함께 한 번에 보인다.
- 금지 어휘 목록과 실행 상한은 `ChallengeReportRules` 한 곳이다. 문장별 표본 id는 `entry_ai_reports.result`에만 있다.

### 6-20. 챌린지 알림함·푸시와 탈퇴 연결 (0.1.0)

> 제품 규칙의 정본: [challenge.notification](../../docs/specs/challenge/notification.md)(사건 넷, 묶음·`group_key`, 발송 시각·재확인, 알림함·읽음·`target_available`, 90일 정리), [challenge/](../../docs/specs/challenge/README.md)의 삭제·탈퇴 표와 [account.withdraw](../../docs/specs/account/withdraw.md)(탈퇴 연결)

- event_key는 `like:<좋아요 id>`·`comment:<댓글 id>`·`ai_report:<작업 id>`·`ended:<챌린지 id>`다(`PostgresReactionRepository`·`PostgresAiReportRepository`·`ChallengeSettlement`).
  사건은 원인 행동과 같은 트랜잭션에서 `NotificationEvents` 가 `notifications`에 남기고 `(user_id, event_key)`로 재전송을 한 행으로 막는다.
  참조의 부모 관계(`comment_id`의 참여작, `entry_id`의 챌린지)는 FK로 묶는다.
- 발송(`CHALLENGE_NOTIFICATION_PUSH_ENABLED`)은 커밋 뒤 따로 돈다. 때가 된 묶음을 잠그고 `notification_pushes`의
  `(group_key, stage first·summary)`를 한 번만 선점해 첫 푸시와 요약 푸시를 하나씩 보낸다.
- 탈퇴는 계정을 비활성으로 바꾸기 전에 이 사람의 참여작이 있는 챌린지의 밀린 마감 집계를 먼저 한다
  (`auth/app/PendingSettlement`, 구현 `PostgresChallengeWithdrawal`). 진행 중 리포트 생성은 탈퇴의 `ai_jobs` 정리(`failed`/`account_deactivated`, §6-8)가 닫는다.

### 6-21. 운영용 챌린지 영상 목록·재생

> 제품 규칙의 정본: [app.admin-ops](../../docs/specs/app/admin-ops.md)(챌린지 영상 목록·재생, 업로드만 한 영상의 재생)

- 운영 경로는 조건부 관리자 빈(`AdminService.ENABLED_WHEN`)이라 `ADMIN_OPS_TOKEN` 이 있을 때만 서고, 커밋된 기본
  `spec/openapi.json` 에 없다. `AdminEndpointIT` 의 조건부 경로 목록과 응답 스키마 검사가 지킨다. §6-15 의 운영 조회와 §6-22·§6-25·§6-27 도 같다.
- 토큰(`AdminController#requireToken`, 상수 시간 비교)을 질의 값 검증보다 먼저 본다.
- 재생 주소는 `AdminPlayback#requiredUrl` 이 600초로 서명한다. 서명 실패는 원인을 보존한 503 이다.
- 업로드만 한 영상의 재생은 ops-core `upload_only_rows`(§6-15)와 같은 판정을 쓴다.

### 6-22. 운영용 리딩 회차·대본·녹음 조회와 재생

> 제품 규칙의 정본: [app.admin-ops](../../docs/specs/app/admin-ops.md)(리딩 회차)

- 조건부 빈, 토큰 순서, 재생 서명은 §6-21 과 같다. `exclude_actors` 는 목록·상세·재생에 똑같이 적용한다.
- 세 조회는 `users.deactivated_at IS NULL` 과 `users.retention_purged_at IS NULL` 인 계정만 읽고,
  `reading_sessions.user_id = scripts.user_id`, 시작·끝 줄이 그 대본 소속, 녹음의 user/session/line 이 같은
  회차·대본 소속이라는 부모 연결을 SQL 에서 확인한다.

### 6-23. 가입 유입 출처 (SOMA-588·SOMA-591 후속)

- 앱의 `PUT /v2/me/signup-attribution` 은 **204** 다. 기존 보호 기능 게이트를 유지해 동의와 프로필을 끝낸 회원만
  부른다(게스트 403 `member_only`). 본문은 `source`(`airbridge`)·`platform`(`ios`·`android`)·`channel`(비어 있지
  않음)이 필수이고 `campaign`·`ad_group`·`ad_creative`·`content`·`term`·`sub_publisher` 는 선택이다. 값마다 앞뒤
  공백을 걷고 비면 NULL, 200자를 넘으면 422 다. 모르는 키(광고 식별자 등)는 전역 정책대로 422 다(§6-3).
- 웹의 `PUT /v2/me/web-attribution` 도 **204** 다. 인증된 회원·게스트 모두 부를 수 있지만 서버가 현재 판
  개인정보 수집·이용 동의(`privacy`)를 실제 DB에서 확인한다. 프로필과 다른 동의는 요구하지 않는다. 본문은
  `channel`(`utm_source`, 필수)·`medium`·`campaign`·`content`·`term`이고 source=`web_utm`, platform=`web`은
  서버가 고정한다. 값은 앞뒤 공백을 걷고 선택 값이 비면 NULL이다. 각 값은 1~64자의 ASCII 영문·숫자로 시작하고
  이후 영문·숫자·점·밑줄·하이픈만 허용한다(`^[A-Za-z0-9][A-Za-z0-9._-]*$`). URL·이메일·자유 입력과 모르는 키는
  422다. 웹 UTM은 클라이언트 자기 보고 유입이며 광고 플랫폼 귀속과 같은 뜻이 아니다.
- 앱의 `PUT /v2/me/discovery`(SOMA-649)의 행동은 [account.profile](../../docs/specs/account/profile.md)이 정본이다. 값 목록은
  `profile/domain/DiscoveryAnswer`에 있고 조합 검사(422)는 `ProfileController`가 한다. 같은 값 목록을 OpenAPI
  (`ProfileDtos`)와 V38 CHECK도 적고, V38은 조합도 막는다. 값을 바꾸면 이 넷을 함께 고친다. ops-core `signup_rows` 에는 `discovery_answered`·`discovery_source`·
  `discovery_detail` 만 싣고 `other_text` 는 싣지 않는다.
- **처음 온 값만 남는다**(`ON CONFLICT DO NOTHING`). 어느 경로든 다시 보내면 바꾸지 않은 채 204 다 — 재시도에
  안전하다. DB는 `airbridge`×`ios|android`, `web_utm`×`web` 조합만 허용한다.
- 앱은 Airbridge SDK 의 설치 귀속 결과를 그 기기에서 **새로 가입한** 계정에만 한 번 보낸다. 기존 회원이 앱을
  업데이트해 SDK 가 처음 돌 때의 귀속은 보내지 않는다.
- 게스트 이관 때 웹 유입 행을 회원에게 옮기지 않고 닫힐 게스트의 행을 지운다. 서버는 그 회원이 게스트 뒤에 새로
  가입한 계정인지 확실히 증명할 신호가 없으므로, 기존 회원의 과거 가입 출처를 웹 재방문 UTM으로 추정 연결하지
  않는다. 회원에게 이미 있던 Airbridge 등 기존 출처는 그대로다.
- 쓰기는 회원 자료 쓰기와 같이 `users` 행을 잡고 활성인지 본다(`PostgresProfileRepository#lockActive`) — 탈퇴가
  먼저면 쓰지 않고 403 `account_deactivated` 다. 탈퇴는 이 행을 지운다(§6-8). 만 14세 미만 계정 닫기는 계정
  행을 지우고 외래 키(CASCADE)가 함께 지운다.
- 탈퇴와 게스트 이관은 해당 행을 즉시 지운다. 매일 도는 `AccountHousekeeping`은 기록 시각이 한국 시간 달력 기준
  14개월보다 오래된 `web_utm` 행만 지운다. Airbridge 행의 보존 규칙은 바꾸지 않는다. 만료 뒤 기존 계정에 새 UTM을
  다시 붙이지 않는 경계는 웹의 신규 guest userId와 세션 결합이며, 서버가 생성 시각으로 신규 여부를 추정하지 않는다.
- 읽는 곳은 ops 사용자 화면이다. 광고 관리자는 가입을 수로만 센다.

### 6-24. 앱 공지 포스터 (SOMA-599)

> 제품 규칙의 정본: [app.poster](../../docs/specs/app/poster.md)(고르는 규칙, 빈도·다시 보지 않기·대상). 운영자 curl 사용법은 팀 위키 `guides/app-poster-admin`에 있다.

- 표는 `app_posters`(V29)다. `AppPosterEntity` 가 매핑하고 `content/poster/adapter/db/PostgresPosterRepository` 가
  `AppPosterJpaRepository` 의 HQL 로 읽고 쓴다(§5-9). 값 목록(`frequency`·
  `audience`·`cta_action`)은 Java enum 없이 `PosterRules` 상수와 CHECK 가 같은 선을 긋는다(`ValueCheckCatalogIT` 의
  `WITHOUT_JAVA_ENUM`).
- 유일은 `uq_app_posters_slug_locale (slug, COALESCE(locale,''))` 다 — 언어 없음(NULL)도 한 자리를 차지한다.
  만들기는 `ON CONFLICT DO NOTHING` 의 0행, 고치기는 겹치는 다른 행이 있으면 갱신하지 않는 조건의 0행으로 알고
  둘 다 422 `duplicate_poster` 다.
- 앱 경로 `GET /v2/app/posters` 는 게이트(`AccessLevel.PROTECTED`)를 지난다. 질의 검사는 받는 자리(`PosterController`)에서
  한다. 기간·플랫폼·언어는 SQL 이, 판(`min_app_version`)과 장수 자르기는 `PosterRules.forApp` 이 고른다.
- 이미지 서명 실패는 External Failure 로 보고한다(`ObjectStoragePosterImages`). 소리는 번들 자산(`asset:`)만 내고 객체 키면 null 이다.
- 운영 경로 `GET·POST /v2/admin/posters`, `PATCH /v2/admin/posters/{id}`, `POST /v2/admin/poster-images` 는 다른
  `/v2/admin` 과 같이 `ADMIN_OPS_TOKEN` Bearer 를 상수 시간 비교로 보고(401 `Unauthorized`), 토큰이 없는 기동에는
  경로째 없다(`AdminService.ENABLED_WHEN`) — 그래서 `spec/openapi.json` 에 실리지 않고 `AdminEndpointIT` 의 조건부
  목록이 센다. 응답은 `Cache-Control: private, no-store` 다. 지우기 경로는 없다(끄기 = `active=false`).
- 만들기 본문은 닫혀 있다(§6-3). PATCH 는 보낸 칸만 바꾸므로 본문을 JSON 객체로 받아 지금 값 위에 얹고, 모르는
  칸은 `extra_forbidden`, 형태가 틀린 칸은 그 칸을 가리키는 `value_error` 422 다. `bump_revision: true` 면
  revision 을 하나 올린다. 둘 다 `updated_at` 을 그 시각으로 둔다.
- 이미지 올릴 자리가 `size_bytes` 를 받는 것은 기존 `ObjectStorage#presignUpload` 가 크기를 서명에 넣기 때문이다. 형식·크기·
  시한과 오류는 app.poster 다. 스토리지 설정은 기존 `S3_*` 를 그대로 쓰고, 없을 때의 503 `storage_not_configured` 는 §6-2 의
  advice 가 낸다.

### 6-25. 운영용 챌린지 목록

> 제품 규칙의 정본: [app.admin-ops](../../docs/specs/app/admin-ops.md)(챌린지 목록)

- 조건부 빈과 토큰 순서는 §6-21 과 같다. `POST /v2/admin/challenges`(팀 챌린지 개설, challenge.create)와 같은 경로의 GET 이다.

### 6-26. 오디션 공고 모아보기 (SOMA-564)

> 제품 규칙의 정본: [app.audition](../../docs/specs/app/audition.md)(열림·삭제 규칙, 저장 칸, 출처와 켜는 설정), 출처 등급은 ADR-034

- 표는 `audition_postings`(V36)이고 `AuditionPostingEntity` 가 매핑한다. `content/audition/adapter/db/PostgresAuditionRepository`
  가 HQL 로 읽고 쓴다 — 쓰기는 `ON CONFLICT (source, source_ref) DO UPDATE` upsert 와 조건 삭제다(§5-2·§5-9).
  PK 는 `bigint` identity 이고 바깥에 나가지 않는다(공개 id 는 `<source>-<source_ref>`). HQL upsert 는 id 를 싣지 않는다.
  출처·분야 값 목록은 Java enum 없이 `AuditionRules` 의 `SOURCES`·`CATEGORIES` 와 CHECK 가 같은 선을 긋는다
  (`ValueCheckCatalogIT` 의 `WITHOUT_JAVA_ENUM`, 같은 선인지는 `AuditionSchemaMigrationTest`).
- upsert 는 칸을 새 값으로 덮고 `last_seen_at` 만 그 시각으로 둔다. `first_seen_at` 은 처음 그대로다. `collected_at` 은 따로
  저장하지 않고 `max(last_seen_at)` 이다 — 행이 하나도 없으면 null 이다. 그래서 모든 출처가 0건이거나 실패한 수집은
  `collected_at` 을 옮기지 않는다.
- 열림은 SQL 이 후보를 고르고 `AuditionRules#isOpen` 이 마감 표시까지 보고 최종 판정한다(기준은 app.audition). 정렬은 마감일
  오름차순(null 뒤), 게시일 내림차순, id.
- 삭제는 수집 끝에 한 문장이다(기준은 app.audition). 0건이 나온 출처는 upsert 를 부르지 않으므로 기존 행은 이 삭제 규칙까지 남는다.
- 수집은 `AuditionService#collect`, 출처 읽기는 app Port `AuditionSources` 의 `adapter/source/HttpAuditionSources`
  (JDK `HttpClient`, OTR 1~3쪽·플필 `min(totalPage,3)` 쪽·나머지 1쪽, User-Agent 와 요청 간격은 app.audition)다. 파서는 `AuditionParsers` 의 순수 함수이고 목록 행을 하나도 못 찾으면
  0건이 아니라 `AuditionSourceFailure`(`ExternalFailure`)다. 출처 하나의 실패는 `FailureKind.EXTERNAL` 로
  `AuditionService.collect.<source>` 에 보고하고 다음 출처로 간다. 연락처 거르기는 제목·출연료·상태·주소 칸을 모두 보고, 휴대폰
  번호는 앞뒤 숫자 경계로 찾는다.
- 파서가 파이썬 수집기(`collect.py`)와 다르게 읽는 것: OTR 의 `[공지사항]`(게시판 운영 고정글)은 버리고, 게시일 칸이 시각
  (`15:54`)뿐인 오늘 글은 수집일(KST)로 읽는다. 세종문화회관은 국악·합창·무용·관현악 단원 모집도 뺀다. EMK 는 두 게시판에
  같은 제목으로 겹쳐 올라온 공지를 앞(새것) 하나만 남긴다.
- 스케줄은 `adapter/sched/AuditionCollectScheduler` — `AUDITION_COLLECT_CRON`(기본 `0 0 7,19 * * *`, Asia/Seoul)과 기동
  `AUDITION_COLLECT_STARTUP_DELAY_MS`(기본 2분) 뒤 한 번(`collectIfStale`: 한 번도 모으지 않았거나 마지막이 12시간보다
  오래됐을 때만). 빈은 `AUDITION_ENABLED=true` 일 때만 선다. 꺼진 기동은 수집 자리가 없고 `GET /v2/auditions` 는
  `{"items":[],"collected_at":null}` 이다. 출처 목록 `AUDITION_SOURCES` 의 모르는 코드는 무시한다.
- `GET /v2/auditions` 는 로그인 무관이다 — 핸들러 표시가 `AccessLevel.OUTSIDE_GATE` 이고
  `AccessTokenFilter#shouldNotFilter` 에 입시(`/v2/admissions`)와 나란히 있다. `X-Acttub-Client` 는 다른 `/v2` 처럼
  요구한다(426). 날짜 칸은 `YYYY-MM-DD` 문자열(`format: date`)이다. 검증은 `AuditionEndpointIT`·`AuditionDisabledIT`·
  `AuditionServiceTest`·`AuditionParsersTest`(fixture 는 `src/test/resources/audition`, 실제 목록을 잘라 작성자를 가짜로 바꾼 것).

### 6-27. 운영용 챌린지 참여작 댓글

> 제품 규칙의 정본: [app.admin-ops](../../docs/specs/app/admin-ops.md)(챌린지 댓글)

- 조건부 빈과 토큰 순서는 §6-21 과 같다.

### 6-28. 리딩 녹음으로 코칭 받기 (SOMA-791)

- 스위치가 켜져야(`ReadingVoiceConfiguration.ENABLED`: `ACTTUB_READING_VOICE_COACHING_ENABLED=true` 이거나, 값이 비어 있고
  `SITE_URL` 이 dev 주소) 카드 확인 경로(`GET /v2/reading/sessions/{id}/voice-coaching`, `@Hidden`)와 리딩 녹음 재료 빈이 생긴다.
  값을 주지 않으면 dev 에서만 켜지고 운영은 꺼진다. 시작은 연습 시작(`POST /v2/practices`)의 `reading_session_id` 다 — 스위치가 꺼졌으면
  404 `session_not_found`. 행동 계약은 [reading.voice-coaching](../../docs/specs/reading/voice-coaching.md)가 정본이고
  `ReadingVoiceCoachingIT`(스위치 켬)가 지킨다.
- `practices.reading_session_id`(V69, reading_sessions ON DELETE SET NULL, 부분 유일 인덱스)로 묶음 첫 회차를 리딩 회차에 잇는다.
  시작은 사용자 행 잠금 뒤 있는지 보고 넣는다. 무료 코칭 한도는 `reading_session_id IS NULL` 회차만 센다.
- 녹음 내려받기·잇기(ffmpeg)·모델 업로드는 코치 턴 안(트랜잭션 밖, §5-4)이다.

### 6-29. 찍을 대사 같이 만들기 (SOMA-721)

- 행동 계약은 [reading.cocreate](../../docs/specs/reading/cocreate.md)가 정본이고 `ScriptCocreateIT`·`ScriptCocreateServiceTest`가 지킨다.
  늘 켜진 경로(`/v2/sample-scripts`)라 OpenAPI 스냅샷과 웹 생성 타입에 든다.
- 표 `script_cocreations`(V56)는 `ScriptCocreationEntity` 가 매핑하고 문장은 `ScriptCocreationJpaRepository` 에 있다(`users` 잠금만 native). (user_id, request_id) 유일 — 만드는 중 줄(versions NULL)을 먼저
  넣어 겹친 생성이 모델을 두 번 부르지 않게 한다. 수정은 `current_version`·`revisions_used`·`busy_since`를 조건으로 건 UPDATE 한 문장으로
  잡는다. 사람에 ON DELETE CASCADE, 확정한 대본(`script_id`)에 ON DELETE SET NULL. 탈퇴의 리딩 파기가 행을 지운다.
- 모델 호출은 트랜잭션 밖이다(§5-4). 모델은 @Primary 코칭 키 클라이언트와 `ACTTUB_SAMPLE_SCRIPT_MODEL`(기본 gemini-4-argon)이다.
- 확정은 `ScriptService.create`를 그대로 부른다(출처 `typed`, 요청 id 는 생성 기록 id). 리딩 대본 계약은 바뀌지 않는다.

### 6-30. 배우 일지 (SOMA-720)

- 행동 계약은 [practice.journal](../../docs/specs/practice/journal.md)이 정본이고 `JournalServiceTest`·`ActorJournalTest`가 지킨다.
  늘 켜진 경로(`/v2/practices/{practice_id}/journal`)라 OpenAPI 스냅샷과 웹 생성 타입에 든다.
- 표 `actor_journals`(V59)는 `ActorJournalEntity` 가 매핑하고 쓰기는 `ActorJournalJpaRepository` 의 HQL 이다(제목·목적·배역을 함께 읽는 조회만 native). 회차마다 한 행(`uq_actor_journals_practice`) — 만드는 중(pending)
  행을 먼저 넣어 겹친 생성이 모델을 두 번 부르지 않게 한다. 생성 결과는 `draft_status='pending' AND edited_at IS NULL` 조건으로만 쓴다.
  배우 답(`answers`)과 자동 칸(`draft`)은 따로 둔 JSON 글이다. 사람·회차에 ON DELETE CASCADE, 대화에 ON DELETE SET NULL. 탈퇴의 연습 파기가 행을 지운다.
- 모델 호출은 트랜잭션 밖이다(§5-4). 모델은 연습 노트와 같은 `OpenAiTextGenerators.report()`(노트용 키)이고 기록 단계는 `report`
  (`report_type=actor_journal`)다. 프롬프트는 `coaching/journal-create.txt` 다.
- 코칭 숙제 알림(`PostgresPracticeReminderRepository.latestHomework`)은 그 회차 일지의 「다음에 해 볼 것」이 있으면 노트 제안보다 먼저 쓴다.

### 6-31. ACTTUB Pro 정기결제 (SOMA-818)

- 행동 계약은 [billing.subscription](../../docs/specs/billing/subscription.md)이 정본이고 `SubscriptionServiceTest`(상태 전이·멱등·해지
  후 기간 유지·재시도)가 지킨다. 플래그(`BILLING_APP_ENABLED`, 기본 false) 뒤의 기능이라 OpenAPI 에 싣지 않는다(`@Hidden`).
- 표 넷(V64)은 Schema Entity 로 매핑하고 대부분 JPQL·HQL 로 읽고 쓴다(CHECK 없음 — 값은 `BillingRules` 와 저장소 문장이
  지킨다). 상태 쓰기는 모두 조건부 UPDATE 한 문장이라 사용자의 해지와 스케줄러의 결제가 겹쳐도 서로 덮지 않는다
  (`BillingRepositoryIT`). 결제 실패의 반영(`markPastDue`·`expire`)은 읽어 둔 상태·기간 끝·재시도 횟수를 WHERE 에 그대로 건다.
  결과 모름 재확인과 카드 바꾸기의 즉시 재시도는 `claim` 으로 스케줄러와 같은 점유를 잡는다(SOMA-1283, `Soma1283PaidPeriodIT`). `billing_payments.order_id` UNIQUE 가 멱등의 바닥이다(INSERT … ON CONFLICT DO NOTHING 뒤 승인).
  갱신·확인·환불 알림을 할 행을 `SKIP LOCKED` 로 집는 점유 셋과 스토어 구독 upsert 는 native SQL 이다(§5-9 목록).
- 승인된 결제의 효과(SOMA-1284, `PaidPaymentSettleIT`): V116 이 `billing_payments.effect`(text, NULL 허용, CHECK 없음)를 더한다. 승인된 결제는
  `finishFirstPayment`·`finishRenewal` 이 한 트랜잭션에서 done 을 적고 구독을 열거나 기간을 넘긴다. 구독이 바뀌었으면 `served`, 0행이면
  `pending` 이고 트랜잭션 밖에서 환불 대상으로 알린 뒤 `refund` 로 바꾼다(pending 인 done 만 바꾸는 조건부 UPDATE). 스케줄러는 10분 넘게
  pending 인 결제를 `SKIP LOCKED` 로 집어 다시 알린다. 더하기만 하는 변경이라 옛 서버가 적은 결제는 NULL 이고 집히지 않는다.
- 토스 호출은 트랜잭션 밖이다(§5-4). 빌링키는 `AccountSecrets` 암호문이고 로그·예외·응답에 싣지 않는다.
- 무료 한도는 `practice.app.CoachingPlan`·`reading.app.ScriptPlan` Port 를 결제 adapter(`BillingPlanLimits`)가 구현한다. 오류
  `429 free_daily_coaching_limit`·`403 free_script_limit`·`429 free_sample_script_daily_limit`(대본 만들기, ScriptPlan 재사용) 은
  한도 플래그가 꺼져 있으면 나가지 않는다.
- 브라우저 경로 `/v2/billing/web/**` 는 ClientVersionFilter·AccessTokenFilter·ConsentGateInterceptor(GET) 밖이다.
- 스토어 구독(2단계, RevenueCat): `POST /v2/billing/store/sync`(앱 토큰·게이트 안)와 웹훅 `POST /v2/billing/store-notify/revenuecat`
  (Authorization 헤더가 `REVENUECAT_WEBHOOK_AUTH` 와 같아야 하는 서버 호출이라 ClientVersionFilter·AccessTokenFilter·ConsentGateInterceptor 밖 —
  `BillingGateExemptionTest` 가 지킨다). 둘 다 RevenueCat REST v1 `GET /v1/subscribers/{user id}`(비밀 키)로 entitlement 를 다시 읽어
  사람당 한 줄을 덮어쓴다 — 웹훅 본문의 상태는 믿지 않아 멱등이다(`adapter/store/RevenueCatGatewayImpl`). 규칙은 `StoreBillingService`(app)이고
  RevenueCat 호출은 `StoreGateways.RevenueCatGateway` Port 뒤라 `StoreBillingServiceTest` 가 가짜 값으로 상태 매핑(만료·환불·결제 문제·유예)·
  멱등·이전(TRANSFER)·토스 보호·샌드박스 차단을 본다. 스토어 구독의 Pro 는 active 여도 기간이 지나면 끝난다(`BillingRules.pro(.., provider)`).
  새 오류 코드는 `ErrorContractInventoryTest` 표에 있다.
- 웹 연 구독(SOMA-1068): V92 가 `billing_subscriptions.plan`·`billing_checkouts.plan`(text, 기본 `monthly`, NOT NULL, CHECK 없음)을 더한다 —
  더하기만 하는 변경이라 옛 서버와 함께 돌아도 옛 서버가 쓴 줄은 monthly 다. 값은 `BillingRules.Plan` 이 지키고 모르는 값은 monthly 로 읽는다.
  첫 결제를 여는 `openFirstPayment` 가 `users` 행과 구독 줄을 차례로 `FOR UPDATE` 로 잡고, 활성 계정의 expired 토스 줄이고 결과 모르는
  결제가 없을 때만 plan·amount 를 적고 첫 결제를 넣는다(SOMA-1281, 같은 사람의 첫 결제를 줄 세운다). 잠금 순서는 카드 저장·탈퇴와 같은
  `users` → 구독이다. 결제 INSERT 의 외래 키 확인이 `users` 행을 `FOR KEY SHARE` 로 잡으므로 구독 줄을 먼저 잡으면 그 둘과 교착한다.
  승인된 첫 결제의 done 과 active 전환은 `finishFirstPayment` 한 트랜잭션이다. `POST /v2/billing/checkout` 의 `plan`·`GET /v2/billing/me`
  의 `plan` 은 더하기만 하는 필드이고(`@Hidden`, OpenAPI 변화 없음), 새 오류 `422 invalid_plan`·`422 plan_unavailable` 은 `WebYearlyPlanTest` 가 지킨다.
  서버 스위치 `BILLING_WEB_YEARLY_ENABLED`(기본 false).
- 보상형 광고 1회 더(SOMA-1067): 행동은 [app.ads 「보상형 광고」](../../docs/specs/app/ads.md#보상형-광고-soma-1067)가 정본이다. 스위치
  `COACHING_REWARDED_AD_ENABLED`(기본 false) 뒤라 `@Hidden` 이다. V106 `coaching_rewards` 는 `CoachingRewardEntity` 가 매핑한다. 세기·확인·탈퇴 파기는 HQL 이고
  넣기만 `ON CONFLICT DO NOTHING` 이라 native 다. `transaction_id` PK 와 `(user_id, request_id)` UNIQUE 가 멱등의 바닥이다. 지급은 회차 시작의
  한도 세기와 같은 계정 행을 `AccountRowLock#lockActive` 로 잡고 하루 상한을 센다(`PostgresCoachingRewardRepository`). 활성이 아닌 계정에는 주지 않는다. 한도는 `practice.app.CoachingBonus` 로 무료 한도에 더하고, 꺼져 있으면 0 이라 DB 를 읽지 않는다.
  AdMob 콜백 `GET /v2/coaching-rewards/ssv` 는 ClientVersionFilter·AccessTokenFilter·ConsentGateInterceptor 밖이고
  (`CoachingRewardGateExemptionTest`), 서명 검사는 `integration/admob/AdMobRewardVerifier` 다. 탈퇴는 행을 지운다.

### 6-32. 액티한테 질문하기 (SOMA-1423)

- 행동 계약은 [reading.acti-chat](../../docs/specs/reading/acti-chat.md)이 정본이고 `ActiChatRulesTest`·`ActiChatServiceTest`·`ActiChatIT`가 지킨다.
  늘 켜진 경로(`/v2/acti-chat/messages`)라 OpenAPI 스냅샷과 웹·앱 생성 타입에 든다.
- 자리: `reading/reading` 기능이다. 근거로 읽는 `scripts`·`script_lines` 의 주인이 이 기능이고(테이블 주인), 모듈 순서상 그 표를 읽을 수
  있는 가장 앞의 도메인이 reading 이다. 무료 판정은 대본 같이 만들기와 같은 `ScriptPlan`(구현은 결제 쪽)이다.
- 표 `acti_chat_messages`(V127)는 `ActiChatMessageEntity` 가 매핑하고 문장은 `ActiChatMessageJpaRepository` 의 HQL 이다. 메시지 하나가 한 줄이고,
  (user_id, request_id, role) 유일이다. 질문 줄을 먼저 넣고(`ON CONFLICT DO NOTHING`) 답이 오면 같은 request_id 로 답 줄을 넣는다.
  `seq`(IDENTITY)가 기록의 순서와 커서다 — 같은 시각에 넣은 질문과 답도 차례가 갈린다. 사람에 ON DELETE CASCADE, 붙인 대본·답장한 줄에
  ON DELETE SET NULL 이다. 답의 구조(말풍선·보기·인용)는 `reply` 의 JSON 글이고 질문 줄은 NULL 이다.
- 질문 넣기는 `users` 행을 `AccountRowLock#lockActive` 로 잡고 오늘 질문 수를 센 뒤 넣는 한 트랜잭션이다 — 같은 사람의 겹친 질문도 한도를
  넘지 않는다. 붙인 대본 행은 그 뒤 `FOR SHARE` 로 잡는다(탈퇴·대본 삭제와 같은 사람 → 대본 차례). 그사이 대본이 지워졌으면 연결 없이 넣는다.
  답 넣기도 `users` 행을 다시 잡고 활성일 때만 넣는다.
- 모델 호출은 트랜잭션 밖이다(§5-4). 실패하거나 쓸 수 없는 답이면 답이 없는 질문 줄만 지운다(`deleteQuestion`). 모델은 @Primary 코칭 키
  클라이언트와 `ACTTUB_ACTI_CHAT_MODEL`(기본 gemini-3-flash-preview)이고 기록 단계는 `acti-chat`(계량만)이다. 지연 경고에서 빼는 긴 POST
  목록(`HttpMonitoringConfiguration.LONG_POST_ROUTES`)에 든다.
- 탈퇴의 리딩 파기(`PostgresReadingAccountErasure`)가 같이 만들기 기록 다음에 행을 지운다. 게스트는 쓰지 못해 이관(`PostgresReadingOwnership`)에 없다.

## 7. 보존 규칙 — 되돌리면 안 되는 결정

1. **좋아요 카운트는 재집계다.** 증감 방식이 "두 번 눌리면 2 증가" 하던 버그 때문에 의도적으로
   선택됐다. 성능 명목으로 증감으로 되돌리면 버그가 부활한다. (1·2는 게시판의 규칙이다 —
   `community/community/adapter/db/PostgresCommunityRepository`(SOMA-873 에서 되살렸다)와 챌린지의 좋아요·댓글
   집계가 같은 규칙을 지킨다.)
2. **댓글 수 증감은 원자적이어야 한다.** `post.setCommentCount(get()+1)` 형태로 옮기면 lost
   update 가 새로 생긴다. 벌크 UPDATE 로 분리한다.
3. **상관 서브쿼리에서 앵커 테이블을 명시한다.** 명시하지 않으면 같은 테이블이 FROM 에 두 번
   들어가 Postgres 가 거부한다. 실제로 한 번 사고가 났던 자리다.
4. **큐는 `FOR UPDATE SKIP LOCKED` 로 집는다**(`PostgresAiJobLedger`, `PostgresAccountCleanupRepository`,
   `PostgresVideoRepository` 의 만료 예약 정리·포스터, `PostgresNotificationRepository`). `SKIP LOCKED` 없이 블로킹 대기 뒤
   조건을 다시 보던 옛 `external_operations` 선점은 SOMA-1140 에서 지웠다.

### 7-1. 코칭 응답과 종료 (2026-09-10)

> 제품 규칙의 정본: [practice.coach](../../docs/specs/practice/coach.md)(「규칙·제약」의 도움 버튼과 기존 갈래·이전 경로의 응답 규칙: `그 외`의 기본 코치, 재생성 사유, 숨은 심리를 만들지 않음), [practice.note](../../docs/specs/practice/note.md)(「규칙·제약」의 기존 갈래: `completion_level=unavailable`, 내용이 확보된 답변)

- 요청·응답 DTO와 저장 스키마는 유지한다.
- `CoachPrompt:buildChat`은 1층 관찰 팩 전체(장면 요약·전체 흐름·소리 측정값·대사 인용·불확실성)와 현재 세션의 대화 원문 전체를 전달한다. `CoachPrompt:select`의 공통 정책이 갈래별 질문 순서보다 우선한다.
- 막힘을 건너뛴 `그 외`의 프롬프트는 `coach-video-first-prompt.txt`다. 명시적인 분석·표현 선택의 프롬프트와 대화가 끝날 때 만드는 handoff·분석/표현 리포트 계약은 유지한다. 이전 분석 세션의 handoff를 표현 세션 입력으로 넘기는 경로는 없다(`NoteWriter`가 `ReportEngine:generateReport`의 `analysisHandoff`에 `null`을 넘긴다).
- 재생성 사유는 `CoachResponsePolicy:failures`, 생성 실패 handoff의 차단은 `ReportEngine:buildReportInput`(두 갈래 모두) 한 곳이다.
- 코칭은 `TextValidator:validateCoachTurn`으로 근거 설명용 어휘를 허용한다. 기억 추출은 기존 `validateTurn`을 유지한다. 두 검증 모두 글자 수는 보지 않는다.

### 7-2. 코치 대화와 노트가 읽는 배우 프로필 (2026-09-19)

> 제품 규칙의 정본: [account.profile](../../docs/specs/account/profile.md)(「규칙·제약」의 코치에 넘기는 프로필: 싣는 조건, 부재 시 동일성, 만 나이, 턴마다 다시 읽기, 기억 사본에서 성별·나이 빼기, 저장하지 않음, 노트 재생성 없음)

§7-1 의 계약은 그대로다 — 요청·응답 DTO, 저장 스키마, handoff·report 계약을 바꾸지 않는다.

- **부재 시 동일성은 고정값이 지킨다**(규칙은 account.profile). 시스템 프롬프트 본문을 조건 없이 바꾸지 않는다. 기존
  고정값(`frozen/coach-chat-prompt*.txt`·`coach-regeneration-prompt.txt`·`report-input-*.txt`)이 이것을 지킨다.
- **이음매**는 읽는 쪽의 포트 둘이다: `coach/app/CoachProfile`, `report/app/ReportProfile`. 구현은
  `coach/adapter/CoachProfileReader`·`report/adapter/ReportProfileReader` 이고 계정의 `ProfileService#labeledProfileOf` 를 읽는다 — 간선은 `coaching → account` 한 방향이다. 교환 타입은
  소비자의 것이고 값은 표시말이다. 프로필이 없거나 여섯 항목 가운데 하나라도 비어 있으면 포트가 `null` 을 준다.
- **코치**: 옛(legacy) 문자열 경로와 직접 영상 코치 모두 `CoachPrompt:actorProfileBlock` 이 맨 앞의 독립 블록(`## 배우 프로필`)으로
  싣는다. 기억 블록의 1,200자 상한과 분리돼 있다. `ConversationService` 가 턴마다 다시 읽는다.
- **기억과 겹침**: 모델에 넘기는 기억 사본에서 `gender`·`age` 를 빼는 자리는 `CoachSessionSnapshot:priorForModel` 이다.
- **텔레메트리에는 이름을 가려 보낸다.** 모델에 보내는 입력은 그대로 두고, 같은 입력을 바깥 수탁사(Langfuse)에
  기록할 때만 이름 자리에 `[redacted]` 를 싣는다 — 문자열 경로는 프로필 블록의 이름 줄
  (`CoachPrompt:withoutActorName`), 구조화 경로(라우팅 경로의 생성 호출 포함)와 노트는 최상위 `actor_profile.name`
  (`platform/observability/ActorNameRedaction`). 무엇을 가리고 왜 가리는지는 account.profile 이 정한다. 프로필이 없는 호출의
  기록은 글자 하나 바뀌지 않는다.
- **노트**: `ReportEngine:generateReport` 가 받는 사람의 ID 로 프로필을 읽어 `buildReportInput` 의 **최상위**
  `actor_profile` 로(handoff 밖), 구조화 노트의 생성 입력에도 나란히 싣는다.
- 입력이 맞다는 것까지가 자동 검증이다. 모델이 그 입력으로 잘 말하는지는 실제 모델로 돌리는 coach eval 과 사람의
  의미 검토가 본다.

## 8. 검증

실제 Postgres 통합 테스트가 필요한 변경 갈래는 `apps/api/CLAUDE.md` 의 표가 정한다.

### 8-4. Testcontainers ↔ 최신 Docker Engine — 반드시 필요한 설정

Docker API 버전 협상이 실패하면 소켓 접근이 가능해도 `/info`가 400으로 거부되고
`Could not find a valid Docker environment`로 보일 수 있다.

- Testcontainers 버전은 [build.gradle.kts](build.gradle.kts)가 가져오는 Spring Boot BOM 이 정한다.
- Gradle `Test` 태스크는 `DOCKER_API_VERSION` 환경변수와 `api.version` 시스템 프로퍼티에
  같은 값을 전달한다. 외부에서 환경변수를 지정했을 때도 둘을 동기화해야 docker-java가
  기본 버전으로 접속하는 실패를 막는다. 기본값과 macOS 소켓 설정은 이 태스크에서 확인한다.
- 테스트 DB는 [PostgresContainerSupport](src/test/java/com/acttub/actingapi/support/PostgresContainerSupport.java)의
  Testcontainers가 띄운다. 이미지 메이저는 §5 머리의 운영 DB와 맞춘다.
- CI의 Docker 조건과 실행 범위는 [ci.yml](../../.github/workflows/ci.yml)의 `api` 잡에서 확인한다.
  DB 연결 수와 테스트 격리는 `PostgresContainerSupport` 및 `src/test/resources/application.properties`를 함께 본다.

### 8-5. 영상만 올리는 새 코칭 계약 (SOMA-526)

> 제품 규칙의 정본: [practice.start](../../docs/specs/practice/start.md)(경험 판), [practice.analyze](../../docs/specs/practice/analyze.md)(1층 기록·공개 요약, 직접 영상 코칭의 분석), [practice.coach](../../docs/specs/practice/coach.md)(「Gemini 직접 영상 코칭」, 「2층 대화 (SOMA-531)」의 첫 질문 개정), [practice.note](../../docs/specs/practice/note.md)(「3층 촬영 노트 (SOMA-531)」·공개 응답)

- **Gemini 직접 영상 코칭**: 공통 원칙은 `DirectVideoPrompts.common()`, Markdown 기호를 걷어 내는 자리는 `PlainCoachText` 다.
- 층마다의 실행 파일(`apps/api/src/main/resources/`)과 모델에 함께 주는 JSON Schema(`coaching/three-layer-contracts.schema.json`의
  정의)는 아래 표다. 스펙은 이 표를 가리킨다. 공개 JSON과 DB는 유지한다.

  | 쓰임 | 프롬프트 | 스키마 |
  |---|---|---|
  | 3층 노트(`DialogueNote`) | `coaching/note-prompt.txt` | `layer3_note` |
  | 기존 갈래 코치(`CoachPrompt`) | `coach/coach-v2-prompt.txt`·`coach-v3-prompt.txt`·`coach-response-policy.txt`, 막힘 `그 외`는 `coach-video-first-prompt.txt` + `coach-opening-policy.txt` | — |
  | Gemini 직접 영상 코칭(`DirectVideoPrompts`) | `coaching/direct-video/*.txt`(`common`, 분류 `classifier`, 신호별 지침, 연습 루프 `practice-loop`) | 2→3 전달 `coach_handoff_v2`(`CoachTurns`) |
- 2→3 전달은 `acttub.coach_handoff.v2` 다(닫히는 코치 답에서 `CoachTurns` 가 만든다). 노트는 v2 handoff에서만 조립한다.
  1층 영상 기록(`layer1_chunk`)과 2층 구조화 코치(`layer2_*`)를 만들던 코드는 지웠다(SOMA-1126). 스키마 파일의 그 정의와
  예전에 저장된 `video_record_v1` 분석은 읽기만 한다.
- 새 계약의 검증은 모델 출력·참조 검증과 레코드 조회, 조립, 상태 전이의 단위 테스트에 더해 `CoachConversationIT`에서
  대화 상태의 원자적 저장과 낡은 revision 충돌을 확인한다.

### 8-6. 직접 영상 코칭의 코드 자리

> 제품 규칙의 정본: [practice.coach](../../docs/specs/practice/coach.md)(「Gemini 직접 영상 코칭」: 연습 루프와 옛 대화의 분류·지침 경로)

- 직접 영상: 영속 코칭은 `DirectVideoCoach` → 연습 루프 `DirectVideoPracticeLoop`다. 연습 루프 전에 시작한 옛 대화의 후속 답만
  `DirectVideoCoach` → `DirectVideoRouting`이 지침을 고른다. 열리는 조건과
  경로 선택은 practice.coach 「규칙·제약」의 경로 표와 「Gemini 직접 영상 코칭」에 있다.
