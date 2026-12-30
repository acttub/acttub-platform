# CONTRACT — acting-api 가 지키는 계약

이 백엔드가 **지금 지켜야 하는 규칙**이다. 리뷰 지적의 수용·기각, 완료 판정에 그대로 쓴다.

소스 참조는 **`파일:심볼` 형식**이다. 라인 번호를 쓰지 않는다 — `dev` 가 전진하면 라인은 전부
어긋나고, 가리키던 심볼이 사라져도 문서만 봐서는 알 수 없다.

> **지운 번호.** §1·§2·§3·§5-6·§6-11·§6-12·§8-2·§8-3·§9~§12 와 [§5-3](#5-3-엔티티-매핑-함정) ②④⑤⑦·
> [§5-8](#5-8-네이티브-sql-작성-규칙-실측) ①④·[§6](#6-계약-보존-체크리스트) 의 표 #1~#34 는 비워 두고 다시 쓰지 않는다. 코드·문서가
> 번호로 인용하는 절은 `.github/scripts/doc-refs.py` 가 제목과 맞춘다. 지운 내용과 까닭은 git 이력과 팀 위키
> `research/2026-11-24-api-contract-history` 에 있다.

이 문서는 백엔드 공통 규칙과 기능 절(§6-5 이후)의 구현 규칙만 둔다. 기능의 행동은
[docs/specs/](../../docs/specs/README.md)가 정본이고, 기능 절은 첫 줄에 그 스펙을 가리킨다.

## 계약 변경 절차

API의 요청·응답·오류·상태 전이를 바꿀 때 아래 순서를 따른다.

1. 변경할 행동 계약과 대응 테스트를 확인하고 백엔드 코드를 수정한다.
2. `apps/api`에서 다음 명령으로 OpenAPI 스냅샷을 재생성한다.

   ```sh
   UPDATE_OPENAPI_SNAPSHOT=1 ./gradlew test --tests '*OpenApiSnapshotIT*'
   ```

3. 루트에서 `pnpm --filter web generate:v2-schema`로 웹 타입을, `apps/mobile`에서 `npm run generate:v2-schema`로
   앱 타입을 생성한 뒤 웹 소비자를 수정한다. 두 `v2-schema.d.ts`는 생성 명령으로만 갱신한다. 앱은 손으로 쓴 타입이 남아 있어
   요청·응답 타입과 모든 호출부를 직접 검색해 호환성을 확인한다.
4. 백엔드 코드 → OpenAPI → 웹·앱 타입 → 웹 수정과 필요한 모바일 수정을 한 PR에 담는다.

**호환 배포:** 소비 중인 컬럼·필드를 한 배포에서 제거하지 않는다. 순서는
[DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)을 따른다.

**완료 기준:** 행동 계약 테스트와 갱신 변수 없는 스냅샷 검사가 통과했고, 생성물 diff 및
웹·모바일의 모든 영향받는 소비자를 확인했다. 축소 변경은 구·신 버전의 호환 배포 순서가 정해졌다.

## 4. datetime 포맷

Jackson 설정: `WRITE_DATES_AS_TIMESTAMPS=false`, `Instant` 또는 `OffsetDateTime`
(**`LocalDateTime` 금지**), 소수 자릿수 **6자리 고정**(기본은 나노초까지 갈 수 있다).
`JacksonContractTest` 가 못 박는다.

## 5. 영속 계층 규칙

dev·운영 홈서버의 DB(`deploy/home/compose.yml`)와 테스트 DB(`PostgresContainerSupport`)는 **PostgreSQL 18** 계열로 맞춘다. PG18 은
NOT NULL 을 `pg_constraint` 로 물질화하는 등 카탈로그가 달라, 다른 메이저에서 통과한 스키마 검증이 운영을 보증하지 않는다.

### 5-1. 운영 DB 접근은 JPA 로 일원화한다

Adapter 안은 Spring Data·JPQL·HQL 로 쓰고, HQL 로 같은 문장을 낼 수 없는 연산만 `EntityManager` native SQL 로 둔다(§5-2·§5-9).

은퇴는 이 순서를 따른다: 코드를 걷어내고 `LegacyStorageCompatibilityIT`가 그 구조를 지운
격리 테스트 DB에서 기동과 현재 기능을 검증한 뒤, 그 상태가 운영에 나간 다음 릴리스에 DROP 마이그레이션을 넣는다
([DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)).

**`users.nickname` 은 탈퇴가 NULL 로 파기한다.** `DROP COLUMN` 은 그 읽기·쓰기를 걷어낸 릴리스 다음에 한다.

물리 축소는 실제 데이터·외부 소비·백업 복원을 확인한 뒤 별도 릴리스에서 한다.

모든 운영 DB 접근은 Spring Data JPA와 `EntityManager`를 사용하며,
운영 `JdbcTemplate`·`NamedParameterJdbcTemplate`·`DataSource` 직접 접근은 없다. 테스트 fixture와
JPA 밖 독립 검증에는 `JdbcTemplate`을 허용한다.

테이블마다 주인이 하나이고 주인만 그 테이블을 읽고 쓴다(주인 표는
[ARCHITECTURE 「테이블 주인」](../../docs/ARCHITECTURE.md#테이블-주인)).

### 5-2. PostgreSQL 의미가 필요한 연산은 한 문장 그대로 지킨다

`UPDATE/INSERT … RETURNING`, `ON CONFLICT`, `DISTINCT ON`, 특정 행 잠금, 컬럼식 증감,
JSON 연산, 상관 서브쿼리 조건부 갱신은 Spring Data `save()`나 조회 후 쓰기로 풀지 않는다.
HQL 한 문장이 같은 SQL 을 내면 HQL 로 쓰고, 내지 못하면 custom native SQL 로 둔다(§5-9).

- `save()` 는 upsert 가 아니고, 조회 후 쓰기는 **경합의 승자 판정을 깬다.** `ON CONFLICT DO UPDATE`·`DO NOTHING` 은 판정을
  그대로 옮긴다.
- native 의 반환 행은 **별칭 `Tuple`** 로 읽고 `Object[]` 순서 매핑은 쓰지 않는다.

### 5-3. 엔티티 매핑 함정

- **①** **값 목록은 text 칸 + CHECK 다**([ADR-023](../../docs/ADR.md)).
- **③** 필드 초기화값을 주면 INSERT 에 실려 **`server_default` 가 발동하지 않는다.** 칸마다 정한다.
- **⑥** 부분 인덱스와 CHECK 제약은 Hibernate 가 만들지도 검증하지도 못한다. ⚠ **픽스처를 쓰기 전에
  `baseline-schema-fingerprint.txt` 의 `ck_` 제약을 본다** — 칸 조합을 묶는 CHECK 가 있어 임의의 값은 INSERT 가 거부된다.

### 5-4. 트랜잭션 경계

1. **외부 호출(S3·LLM)을 트랜잭션 안에 넣지 않는다.** `claim`·`complete`·`fail`·`release` 는 각각 별도 트랜잭션이다.
2. **내부 헬퍼에 `@Transactional` 을 붙이지 않는다.** 호출자 트랜잭션에 참여하는 것이
   의도다. self-invocation 함정과 겹친다.
3. **`TransactionTemplate`·`REQUIRES_NEW` 경계를 `@Transactional` 로 바꿔 쓰지 않는다.**
4. **native bulk UPDATE 뒤에 같은 트랜잭션에서 읽은 managed Schema Entity를 믿지 않는다.**
   `flush`로 실행 순서를 고정하고, bulk 뒤에는 `clear`·재조회해 1차 캐시의 낡은 값을 버린다.

### 5-5. Flyway 가 스키마를 소유한다

**정본이다.** Hibernate 는 `ddl-auto: validate` 로만 쓴다(`create`·`update` 금지). 마이그레이션은 **앱 기동의 일부**다.
배포 중에는 직전 판 API 가 새 마이그레이션 위에서 잠깐 함께 돌므로, 마이그레이션이 지킬 호환 규칙은
[DB와 배포 안전성](../../docs/BRANCHING-STRATEGY.md#db와-배포-안전성)을 따른다.

애플리케이션의 `baseline-on-migrate`는 비활성으로 유지한다. 기존 DB의 최초 baseline은
명시적인 배포 작업이며, 신규·재해복구 DB는 V1부터 마이그레이션을 적용한다.

**표 잠금을 기다리는 시간은 기본으로 묶여 있다.** `db/migration/beforeEachMigrate.sql`(Flyway SQL 콜백)이
마이그레이션마다 **그 트랜잭션 안에서** `SET LOCAL lock_timeout` 을 먼저 실행한다(값은 그 파일). 잠금을 못 얻은
`ALTER TABLE` 은 기다리는 동안 그 표의 모든 읽기·쓰기를 뒤에 세우기 때문이다. 백업의 `pg_dump` 나 긴 읽기
트랜잭션이 표를 쥐고 있으면 마이그레이션은 기다리지 않고 실패하고, 새 API 가 기동하지 못해 배포가 멈추며 옛 API 가
계속 응답한다. 잠금이 풀린 뒤 배포를 다시 돌린다. 파일에 따로 쓰지 않는다. 더 길게 기다려야 하는 마이그레이션만
그 파일 안에서 `SET LOCAL lock_timeout` 으로 덮는다. `SET LOCAL` 이라 커밋과 함께 사라져 앱 연결 풀에 남지 않고,
트랜잭션 밖에서 도는 마이그레이션(`CREATE INDEX CONCURRENTLY` 같은)에는 걸리지 않는다. `FlywayLockTimeoutTest` 가
지킨다.

### 5-7. `external_operations` lease 상태 전이 — 고정 계약

`external_operations` 는 더 이상 상태가 바뀌지 않는다. 같은 lease 규칙을 따르는 `ai_jobs` 장부의 전이는
[common.md 「공통 상태」](../../docs/specs/common.md#공통-상태)가 정본이다.

`ai_jobs` 장부에는 lease 연장(`AiJobLedger.extendLease`)이 하나 더 있다. 토큰이 그대로인 `running` 작업의 시한만 뒤로 밀고
상태·시도 수·토큰은 그대로 둔다. 조건이 맞지 않으면 아무것도 바꾸지 않고 거짓을 돌려준다. 아직 어느 워커도 부르지 않는다(SOMA-1385 에서
더한다).

### 5-8. 네이티브 SQL 작성 규칙 (실측)

**② native 의 `timestamptz` 매개변수에는 `OffsetDateTime` 을 넘긴다**(`instant.atOffset(ZoneOffset.UTC)`). pgjdbc 는 `Instant` 의
SQL 형을 정하지 못한다.

**③ 응답 순서가 뜻을 가지는 곳은 `CASE` 로 못박는다.** 값 목록 칸은 text 라 사전순으로 갈리고, 어긋나도 예외 없이 순서만
바뀐다.

```sql
ORDER BY CASE latest.type WHEN 'terms' THEN 1 WHEN 'privacy' THEN 2 WHEN 'ai_analysis' THEN 3 END
```

⚠ `DISTINCT ON` 이 붙은 질의는 `ORDER BY` 선행 표현식이 자기와 같기를 요구한다. 안쪽에 `CASE` 를 넣으면 거부당하므로,
**바깥 질의로 감싸고 거기서 정렬한다.**

### 5-9. native SQL 을 JPA 로 옮기는 법

**native 를 HQL 로 바꿀 때는 native 에서 먼저 통과한 고정 테스트를 고치지 않고 통과시킨다.** 옮기는 요령(Hibernate 7.4
HQL 이 내지 못하는 꼴과 우회)은 팀 위키 `research/2026-11-24-api-contract-history` 「native SQL 을 JPA 로 옮기는 요령」에 있다.

**`DELETE … RETURNING` 을 키 읽기와 같은 조건의 지우기로 나누지 않는다** — 사이에 들어온 행을 키 없이 지운다. 잠가 읽은 행을
id 로 지우거나 native 로 둔다.

**native 로 남기는 기준**: HQL 로 쓸 수 없거나, HQL 로 쓰면 나가는 SQL 의 모양·잠금 세기·문장 수·경합 결과가 달라지고 고정
테스트가 그 차이를 받아들이지 못할 때. 남길 때는 옮겨 본 결과(무엇이 달라졌는지)를 PR 에 적는다. 매핑을 내린 표(`upload_intents`)를
쓰는 문장도 남긴다 — 옮기려고 매핑을 되살리지 않는다(`PostgresVideoRepository` 의 예약 장부).

**native 가 남은 자리의 목록**은 `src/test/resources/native-sql-files.txt` 이고 `NativeSqlInventoryTest` 가 코드와 대조한다.

## 6. 계약 보존 체크리스트

### 6-1. nullable — "null 로 보낼 것" 과 "키를 생략할 것" 이 다르다

두 동작이 있다. **required 인데 `null` 값을 실어 보내는** 필드(예: `AuthUser.email`)와 **optional 인데 항상 포함하는**
필드(예: `Video.purged_at`)다. 같은 이름의 필드가 엔드포인트마다 다르게 동작한다. DTO 를 분리하거나 직렬화를 수동 제어한다.

⚠ **대상 목록을 문서에 적지 않는다** — 도메인이 늘면 낡는다. 스펙에서 뽑는다: 각 컴포넌트의 `required` 에 있으면서
`anyOf` 에 `type: null` 이 섞인 속성이 그 집합이다.

```sh
jq -r '.components.schemas | to_entries[] | .key as $s | .value as $v | ($v.required // [])[]
  | select(($v.properties[.].anyOf // []) | any(.type == "null")) | "\($s).\(.)"' spec/openapi.json
```

### 6-2. 오류 계약은 대부분 `openapi.json` 에 없다

**오류 본문은 `detail` 하나다. 형제 필드를 싣는 오류는 둘뿐이다**(`ApiException#with`):

| 오류 | 형제 필드 | 쓰임 |
|---|---|---|
| `403 consent_required` | `pending_consents` — 로그인 응답과 같은 `ConsentDocument` 모양, 전문 포함 | 앱이 그 목록으로 동의 화면을 그린다 |
| `409 account_exists_with_different_provider` | `providers` — 기존 계정의 제공자 이름 | "이미 OO로 가입한 이메일이에요" |

셋째를 더하기 전에 이 표부터 고친다. 홈서버를 끄는 동안 앞단의 점검 Worker가 내는 503 `maintenance`도 `message`·`until`을
싣지만 API가 내는 오류가 아니라 이 표에 없다([common 「점검」](../../docs/specs/common.md#점검)).

**422 는 두 모양이다.** 본문의 모양이 틀린 것(필수 키 빠짐·타입·값 목록 밖·길이 상한)은 `detail` 이
**배열**이고, 규칙에 걸린 것은 다른 오류와 같이 **코드 문자열 하나**다. 선례는 `request_fingerprint_mismatch` 다. 어떤 규칙
코드가 있는지는 각 스펙의 「입력·출력」 표가 정하고, 코드 전체의 집합은 `ErrorContractInventoryTest` 가 판정한다.
(네이버 로그인에 `authorization_code`·`code_verifier` 가 빠진 것은 본문의 모양이 틀린 것이라
**배열**이다 — 애플의 `authorization_code_required` 와 다르다.) 클라이언트는 `detail` 이 문자열이면 사유로 가르고 배열이면
자기 버그로 다룬다.

불규칙에 주의한다 — 대부분 snake_case(`upload_not_found`)인데 일부는 공백 포함 문장이다:
`invalid or missing access token`, `rate limit exceeded`, `request is still processing`.

미처리 예외의 500 응답은 `{"detail":"internal_server_error"}`다.

**실패 보고.** 실패는 HTTP 상태 코드와 따로 Expected Rejection·External Failure·Unexpected Failure로 가른다(뜻은
[ARCHITECTURE 「용어」](../../docs/ARCHITECTURE.md#용어), 이유는 ADR-025). Expected Rejection 은 보고하지 않고, 나머지
둘은 `platform/observability` 의 Port `FailureReporter` 로 보고한다. HTTP 실패는 `ApiErrorAdvice` 가,
예외를 삼키는 워커·어댑터는 그 자리에서 이 Port 를 직접 부른다.

### 6-3. unknown key 정책 — 전역 reject + DTO 별 예외

요청 바디는 전역으로 모르는 키를 거부하고(`fail-on-unknown-properties: true`), 열어 둘 DTO 에만
`@JsonIgnoreProperties(ignoreUnknown = true)` 를 붙인다.

`openapi.json` 의 `additionalProperties: false` 는 DTO 마다 붙인 `@Schema(additionalProperties = FALSE)` 에서 나온다. 런타임의
거부와 따로 붙이므로 둘이 어긋날 수 있다 — `SynthesizeRequest`(`POST /v2/reading/voice`)는 런타임에는 모르는 키를 거부하지만
스펙에는 열려 있다. 응답 컴포넌트도 대부분 닫혀 있지만 이 어노테이션이 빠진 것(`LoginResponse` 등)은 열려 있다. 열린 것은
`openapi.json` 에서 `additionalProperties: false` 가 없는 object 스키마로 찾는다.

### 6-4. 관리용 모니터링 경로

관리 리스너는 기본으로 꺼져 있고(`MANAGEMENT_SERVER_PORT` -1), 켜도 `MONITORING_TOKEN` 이 맞아야 하며, 인증된
`GET /actuator/prometheus`·`GET /actuator/health/db` 두 경로만 낸다. 포트 판정에 요청의 Host·Forwarded 헤더를 믿지 않는다.
`ManagementEndpointIT` 가 지킨다. `/health` 는 준비 완료일 때만 200 이고, 웜업(`warmup/WarmupRunner`)이 끝나기 전과 꺼지는 중에는
본문 없는 503 이다.

### 6-5. 클라이언트 판과 회원 게이트

> 제품 규칙의 정본: [common.md](../../docs/specs/common.md) 「게이트와 보호 기능」·「클라이언트 판과 강제 업데이트」(판정 순서, 게이트 밖 경로 표, 426 문장, `account_deactivated` 의 예외), [account.consent](../../docs/specs/account/consent.md)·[account.profile](../../docs/specs/account/profile.md)(동의·프로필 게이트가 세는 것)

- **회원 게이트**는 핸들러의 접근 등급 표시(`platform/security/Access`, 등급은 `AccessLevel`)와 `AccessGate` 다.
  `ConsentGateInterceptor` 가 표시를 읽어 그 단계를 세우고, 경로를 적는 표는 없다. 컨트롤러에 붙인 표시가 그 핸들러 전부의
  등급이고 메서드의 표시가 이긴다. 표시는 핸들러가 받는다고 적은 메서드에만 적용하고, Spring 이 GET 핸들러에 맡기는 `HEAD` 와
  핸들러 없는 `OPTIONS` 는 `/v2` 아래에서 보호 기능으로 닫는다. 표시가 없는 핸들러는 `HandlerAccessLevelTest` 가 실패시킨다. common.md 의 표와 표시는
  같이 바꾼다. 핸들러마다의 판정(동의 게이트, 토큰 검증, 버전 헤더)은 `src/test/resources/handler-access-table.txt` 에 있고
  `HandlerAccessTableTest` 가 코드와 대조한다. 회원과 웹 게스트(§6-9)는 같은 `AccessGate#gatedUser` 가 주체를 보고 가른다.

### 6-6. 로그인과 가입 제출

> 제품 규칙의 정본: [account.login](../../docs/specs/account/login.md)(로그인 응답의 두 갈래, 계정을 찾는 순서, 자격 값, 가입 토큰의 수명과 내용, 가입 제출, 분당 한도, 리프레시 30일)

- **접속일**(`user_active_days`, V41)은 리프레시 토큰을 저장하는 두 자리(`PostgresAuthRepository#issueRefresh`·`#rotate`)가
  **같은 트랜잭션**에서 `ON CONFLICT DO NOTHING` 으로 남긴다. 탈퇴한 계정은 고르지 않지만 `users` 행을 잠그지 않는다 —
  갱신은 토큰 행을, 탈퇴는 `users` 행을 먼저 잡으므로 여기서 `users` 를 잠그면 서로 기다린다. 대신 탈퇴가 토큰을
  폐기한 **뒤에** 접속일을 지운다(§6-8): 같은 토큰을 잡은 갱신이 먼저 커밋되면 그 줄까지 지워진다.

### 6-7. 제공자와 연결 끊기 알림

> 제품 규칙의 정본: [account.login](../../docs/specs/account/login.md)(켜 둔 제공자와 400·503, 제공자 목록, 이메일 검증 근거, 네이버·애플의 토큰 교환, 연결 끊기 알림의 응답·401·503)

- **애플 팀 이전**: 일괄로 바꾼 신원은 보내는 팀 토큰을 그대로 두고, 그 사람이 로그인할 때 받는 팀 토큰으로 바꾼다
  (`AuthService.keepProviderToken`).
- 카카오 연결 해제 웹훅에는 서명이 없어 **`Authorization: KakaoAK <어드민 키>` 의 일치가 검증의 전부다.**
- 코드·토큰·제공자 ID 는 로그에도 예외 메시지에도 싣지 않는다.

### 6-8. 탈퇴

> 제품 규칙의 정본: [account.withdraw](../../docs/specs/account/withdraw.md)(응답, 파기·가명처리·남기는 것, 보관 동의, 제공자 해제, 신원 해시의 쓰임), [common.md](../../docs/specs/common.md) 「탈퇴·삭제」

- **한 트랜잭션**(`PostgresProfileRepository#withdraw` 가 연다)에서 파기와 상태 전환을 한다. 순서는
  `AccountErasureSequence` 한 곳에 있고, 테이블은 주인 기능이 `AccountErasure` 를 구현해 고치며 구현은 트랜잭션을 열지
  않는다(ADR-040, `AccountErasureStructureTest`). 문장 순서와 테이블마다의 결과는 `AccountLifecycleFreezeIT` 의 기준 파일이,
  구현 하나가 실패하면 전부 되돌아가는 것은 `AccountErasureRollbackIT` 가 본다.
- **탈퇴와 겹친 쓰기**: 연습 파트너 모집 글 작성을 비롯해 회원 자료를 쓰는 트랜잭션은 **탈퇴가 잡는 것과 같은 `users` 행을 `FOR UPDATE` 로 잡고 활성인지 다시
  본다.** 잠그는 문장은 `account/auth/app` 의 `AccountRowLock` 한 곳이다. `PostgresPartnerRecruitmentRepository#create`도 이 잠금을 쓴다.
  탈퇴는 `users` 행을 남기므로 FK 는 뒤늦은 쓰기를 막지
  못한다 — 이 확인이 없으면 파기한 값이 다시 차고 지운 행이 되살아난다(응답은
  [common.md 「탈퇴와 겹친 쓰기」](../../docs/specs/common.md#탈퇴와-겹친-쓰기)).
- **바깥 호출은 트랜잭션 밖이다**(`operation/AccountCleanup`). 탈퇴 트랜잭션은 해제에 쓸 값을 **파기 전에**
  `account_cleanup_operations` 로 옮겨 두고 커밋 뒤에 시도한다. 끝난 행은 값과 함께 지운다.
- **객체 키를 DB 에서 덮거나 그 행을 지우는 자리는 전부 같은 트랜잭션에서 장부에 남긴다**(`PostgresObjectCleanupLedger`). 키를
  먼저 잃으면 저장소가 실패했을 때 그 객체를 아는 곳이 없다. 올리기 주소가 아직 살아 있는 객체는 **그 시한 뒤에** 지운다 — 먼저
  지우면 그 뒤에 올라온 객체가 다시 남는다.
- 장부의 값은 실패 보고에 싣지 않는다.

### 6-9. 웹 게스트와 이관

> 제품 규칙의 정본: [account.guest](../../docs/specs/account/guest.md)(게스트 만들기, 기능별 동의 문서, `member_only`·`guest_only`, 첫 동의의 나이 확인, 이관 코드, 옮기기와 기억 선택, `guest_transferred`), [account.consent](../../docs/specs/account/consent.md)(게스트의 조회), [practice.analyze](../../docs/specs/practice/analyze.md)(게스트 분석 하루 한도)

- 게스트 여부는 `AuthenticatedUser#guest` 가 요청마다 한 질의로 본다(신원이 전부 `guest`). `users` 에 컬럼을
  늘리지 않는다.
- **게스트의 분석 하루 한도는 세는 일과 작업을 만드는 일이 한 트랜잭션이다**(`PostgresPracticeRepository#overQuota`, §6-15).
  그 게스트의 `users` 행을 잡은 채 센다. 잠금 순서는 올린 영상·연습 행 → `users` 다(이관과 같은 방향).
- **이관 코드 발급은 코드 행만 잠근다** — `users` 행을 잡으면 옮기기와 순서가 엇갈려 교착한다.
- **한 트랜잭션**(`account/transfer/app/GuestTransferService`): 코드 행을 `FOR UPDATE` 로 잡고, 게스트 자료의 `user_id` 를
  회원으로 바꾸고, 게스트를 닫는다. 진행 중 작업은 상태와 lease 를 건드리지 않아 돌던 워커가 그대로 끝낸다.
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

### 6-10. 알림 토글, 푸시 토큰, 로그아웃

> 제품 규칙의 정본: [account.notification](../../docs/specs/account/notification.md)(토글 셋과 `PATCH`, 토큰 등록·삭제, 발송, 연습 리마인드), [account.logout](../../docs/specs/account/logout.md)(멱등 204)

### 6-13. 방문자 IP

IP 로 거는 제한의 열쇠인 방문자 주소는 `platform/security/ClientAddress` 한 자리가 구한다(규칙은 그 javadoc 과
`ClientAddressTest`).

- ⚠ **proxy 와 web 은 헤더를 그대로 넘긴다** — proxy(nginx)는 `X-Forwarded-For` 를 덧붙이지도 새로 만들지도 않고,
  공유 페이지를 그리는 web 은 받은 값을 그대로 싣는다(`apps/web/src/lib/api/v2/public-entry.ts`). 이 규칙은 **proxy·web 이
  Cloudflare 를 거친 요청만 받는다**는 배포 조건 위에 선다(Compose 는 둘의 포트를 밖으로 열지 않는다). 둘 중 하나를
  직접 여는 길을 만들면 그 길의 방문자는 헤더를 마음대로 쓴다.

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
- **게스트의 마지막 활동**은 `PostgresProfileRepository#idleGuests` 가 리딩의 쓰기 다섯까지 센다.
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
