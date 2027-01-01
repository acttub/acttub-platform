# Acttub 모노레포 지침

## 작업 순서

1. 바꿀 앱마다 해당 `apps/<app>/CLAUDE.md`를 먼저 읽습니다. 여러 앱을 바꾸면 모두 읽습니다.
2. 아래 「조건부 정본」에서 작업과 맞는 문서를 읽습니다. 정본끼리 충돌하면 어느 범위가 왜
   다른지 드러내고, 해결하기 전까지 그 구현 결정을 보류합니다.
3. 명령·버전·디렉터리 목록은 문서의 복사본보다 실제 설정과 현재 트리를 확인합니다.
4. 가장 좁은 검증부터 실행하고, 완료 전에 `.github/workflows/ci.yml`의 해당 잡과 같은 범위를
   확인합니다. PR에서는 CI가 돌지 않으므로 올리기 전에 `/verify`를 돌립니다([검사](docs/BRANCHING-STRATEGY.md#검사)).

## 앱 경계

| 범위 | 지켜야 할 경계 |
|---|---|
| `apps/web` | Next.js 화면과 API 프록시. API·서버 로직은 `apps/api`에 둡니다([서버 경계](apps/web/CLAUDE.md#서버-경계)). |
| `apps/api` | dev·운영이 함께 쓰는 유일한 Spring Boot 백엔드. |
| `apps/mobile` | Expo 앱. npm/EAS로 자립하며 pnpm 워크스페이스 밖에 있습니다. |
| `apps/ops` | 운영 대시보드(Astro, Node 서버). 읽기만 합니다([지침](apps/ops/CLAUDE.md)). |
| `apps/pron` | 리딩 발음 채점 실험 서비스(파이썬). api만 내부망으로 부르고, compose의 `pron` 프로필로 dev·운영에 띄웁니다. 테스트는 CI `pron` 잡이 돌립니다([README](apps/pron/README.md)). |
| `packages/*` | 실제 두 번째 사용처가 생긴 뒤에만 공유 패키지로 분리합니다. 웹과 앱이 함께 쓰는 규칙은 `packages/shared`에 한 벌만 둡니다([안내](packages/README.md)). |

## 조건부 정본

- **제품 범위**를 정할 때 → [docs/PRD.md](docs/PRD.md)
- **화면·컴포넌트·카피**를 만들 때 → [acttub/pen](https://github.com/acttub/pen)과 [PRD 「디자인」](docs/PRD.md#디자인).
  어느 pen 파일이 앱·웹인지와 화면 번호 접두사는 [pen README](https://github.com/acttub/pen#readme), 기능별 화면 번호는
  [docs/specs/](docs/specs/README.md)의 `화면` 줄에 있습니다.
- **폴더·패키지 배치나 층 경계**를 정할 때 → [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **기능의 행동**(권한·오류 코드·한도·응답의 뜻·상태 전이)을 정하거나 바꿀 때 → [docs/specs/](docs/specs/README.md)의
  해당 기능 파일.
- **API·DB·마이그레이션**의 구현(영속·트랜잭션·락·스키마·오류 계약의 모양)을 바꿀 때 → [apps/api/CONTRACT.md](apps/api/CONTRACT.md).
  API 계약 변경과 소비 중인 필드·컬럼 축소는 [계약 변경 절차](apps/api/CONTRACT.md#계약-변경-절차)를
  함께 따릅니다.
- **브랜치·릴리스·hotfix·revert**를 다룰 때 →
  [docs/BRANCHING-STRATEGY.md](docs/BRANCHING-STRATEGY.md). `main` 머지는 운영 배포를 시작합니다.
- **CI 잡을 추가·삭제·개명**할 때 → `.github/workflows/ci.yml`의 `nightly_notify` 목록과 아래 「규칙과 검사」 표를 함께 고칩니다.
  파일 이름이나 시작 방식은 그 파일의 머리 주석을 봅니다.
- **dev·운영 배포**를 바꿀 때 → [DEPLOY-HOME.md](docs/deploy/DEPLOY-HOME.md)와
  `.github/workflows/deploy.yml`을 읽습니다.
  이전 AWS 구성의 배경이 필요할 때만 [보관 기록](https://github.com/acttub/acttub-platform/blob/c2b76b09/docs/archive/soma489/README.md)을 읽습니다.
- **이슈를 제안·착수하거나 브랜치·PR을 연결하거나 실행 계획(`.scratch/<이슈키>.md`)을 쓰고 이어받을** 때 →
  [issue-tracker.md](docs/agents/issue-tracker.md)
- **멘토·인터뷰 기록이나 결정 배경**을 찾을 때 → 팀 위키 MCP `acttub-wiki`. 위키는 배경 기록이고 제품·기능·API의
  정본은 이 문서들입니다. 위키 문서를 쓰거나 고치기 전에는 위키의 `CLAUDE.md`를, 옛 제품 표현이 나오거나 출처끼리
  다르면 위키의 `guides/source-priority-rules.md`를 읽습니다.
- **트리아지 라벨을 판단**할 때 → [triage-labels.md](docs/agents/triage-labels.md)
- **PR을 리뷰**할 때 → [REVIEW.md](REVIEW.md)
- **제품 개념의 이름을 짓거나 쓸 때, ADR을 제안·인용·변경하고 되돌리기 어려운 결정**을 다룰 때 →
  [domain.md](docs/agents/domain.md)(용어 표가 있는 곳과 ADR 절차)

## 저장소·문서 규칙

- 크로스앱 문서는 `docs/`, 앱 상세 문서는 각 앱 디렉터리에 둡니다. 끝난 계획·이관 사양은 지우고 git 이력에 맡깁니다.
- 코드 주석이 가리키는 `docs/archive/...` 경로는 커밋 `c2b76b09`에서 봅니다(`git show c2b76b09:docs/archive/<경로>`).

## 커밋

- 형식은 `<타입>(<스코프>): <한국어 평서형 요약>`이며 마침표를 붙이지 않습니다.
- 타입은 `feat` `fix` `chore` `docs` `ci` `style` `refactor` `test`, 스코프는 `web` `api`
  `mobile` `ops`입니다. 루트·크로스커팅 변경은 스코프를 생략합니다.
- 릴리스 PR 제목은 위 목록에 없는 `release` 타입을 쓰며, 형식은 [BRANCHING-STRATEGY 「PR과 Jira」](docs/BRANCHING-STRATEGY.md#pr과-jira)가
  정합니다.
- 커밋 메시지에는 이슈 키를 넣지 않습니다. 브랜치·PR 제목과 Squash merge 커밋 제목의 키는 [PR과 Jira](docs/BRANCHING-STRATEGY.md#pr과-jira)가 정합니다.
- API 계약을 깨면 타입 뒤에 `!`를 붙이고 `BREAKING CHANGE:` footer에 호환 배포 순서를
  기록합니다.
- PR 본문은 [PR 템플릿](.github/pull_request_template.md)의 칸을 따르고, 쓸 내용이 없는 칸은 지웁니다.
- 에이전트는 스스로 판단해 PR 을 승인하지 않습니다. 사람 로그인으로 승인하면 사람 승인으로 남기 때문입니다. 사람이 그 PR 이
  무엇인지 확인하고 승인하라고 직접 말했을 때만 그 PR 번호에 한해 승인하고, 승인 전에 무엇을 왜 바꿨는지·위험한 곳·Claude
  리뷰 결과를 요약해 보여 줍니다. GitHub이 막지 않더라도 [보호 규칙](docs/BRANCHING-STRATEGY.md#보호-규칙)을
  지키지 않은 PR은 합치지 않고, `gh pr merge --admin`도 쓰지 않습니다.

## 규칙과 검사

- PR 리뷰에서 실제 에이전트 실수로 확인·수용한 지적만 해당 수정 PR에서 발생 조건·예방 행동·검증과 리뷰 근거를 연결해 남깁니다.
- 앱별 교훈은 해당 앱의 `CLAUDE.md`에, 여러 앱의 공통 교훈만 루트에 두며 같은 원인의 기존 규칙을 보완하고 상세는 정본에 둡니다.
- 교훈 변경도 팀 리뷰를 거쳐 반영하며, 예시 규칙을 지어 넣지 않습니다.

되풀이된 실수는 문장 대신 검사로 막습니다. 아래 검사가 실패하면 출력이 고칠 곳과 쓸 것을 가리킵니다. 로컬 명령은 CI와
같고, CI가 언제 도는지는 [검사](docs/BRANCHING-STRATEGY.md#검사)에 있습니다. 고쳐 준 실수가 표에 있는데 다시 나왔으면 더
높은 단계(구조 → 타입 → 린트·검사 → 테스트)로 막고 그 줄을 고칩니다. 표에 없는 실수면 막는 검사와 함께 줄을 더합니다. 검사의 예외는 그 줄에 까닭과 만료일을 적습니다.

| 규칙 | 막는 검사 |
|---|---|
| 파일·제목·§ 번호·ADR 번호를 지우거나 옮기면 그것을 가리키는 문서·코드의 링크·앵커·「절」·번호 인용도 고친다. 지운 번호는 비워 두고 다시 쓰지 않는다 | `python3 .github/scripts/doc-refs.py`(CI `repo` 잡과 Claude 리뷰 앞) |
| api 코드는 jar 안 파일(지시문·JSON·글꼴·모델)을 직접 열지 않고 `AppResources`에서 꺼낸다. 요청 중에 jar를 읽으면 서버 전체가 멈출 수 있다(SOMA-1312) | `JarResourceBoundaryTest`(CI `api` 잡) |
| 이미 합친 DB 마이그레이션(`V*.sql`)은 지우거나 고치지 않는다. 되돌리기 PR에서도 파일은 남기고, 스키마를 되돌릴 것은 새 번호로 쓴다 | `python3 .github/scripts/repo-rules.py`(CI `repo` 잡과 Claude 리뷰 앞) |
| 워크플로는 바깥 액션을 태그가 아니라 커밋으로 부르고 버전을 주석에 적는다 | `python3 .github/scripts/repo-rules.py`(CI `repo` 잡과 Claude 리뷰 앞) |
| 예약 작업(`@Scheduled`)을 더하면 DB 복구 때 끌 스위치를 [DEPLOY-HOME §7](docs/deploy/DEPLOY-HOME.md#7-db와-호스트-복구) 표에 적는다 | `ScheduledSwitchDocTest`(CI `api` 잡) |
| `apps/api` 밖의 파일(스펙·배포 문서 등)을 읽는 api 시험에는 `@Tag("docs")`를 붙인다. 그 파일만 바뀌었으면 이 태그의 시험만 돈다 | `DocsTagTest`(CI `api` 잡) |
| api 기능은 도메인 모듈 하나에 넣고, 모듈은 `apps/api/settings.gradle.kts`에서 앞의 모듈만 쓴다([api 층 규칙](docs/ARCHITECTURE.md#api-층-규칙)) | 컴파일(모듈은 적은 모듈만 본다), `DomainBoundaryTest`(CI `api` 잡) |
| 화면·코드를 지우면 그것만 읽던 앱 번역 키도 `locales/ko.ts`·`en.ts`에서 지운다 | `apps/mobile/tests/locale-keys-used.test.mjs`(CI `mobile` 잡, `npm run test:coverage`) |
| 웹·앱 테스트는 앱 소스를 글자로 읽어 맞추지 않고 모듈을 불러 실행하거나 화면을 렌더한 결과를 단언한다 | ESLint `acttub/test-style`(CI `web` 잡의 `pnpm lint`, `mobile` 잡의 `npm run test:coverage`) |
| dev와 운영의 동작을 배포 워크플로의 환경별 값이나 코드 안 dev 주소로 가르지 않는다 | `deploy/env-parity.sh`(CI `smoke` 잡 「Deploy guard tests」), `EnvironmentAddressTest`(CI `api` 잡) |
| 앱 문구와 동의 문서에서 버전을 「판」이라고 쓰지 않고 「새 버전」·시행일로 말한다 | `apps/mobile/tests/i18n.test.mjs`, `ConsentDocumentWordingTest`(CI `mobile`·`api` 잡) |
| 동의 문서에는 마크다운 표를 쓰지 않고 목록으로 적는다. 앱이 표를 그리지 못한다 | `ConsentDocumentWordingTest`(CI `api` 잡) |
| 기능 스펙은 [specs/README 「쓰는 법」](docs/specs/README.md#쓰는-법)의 틀(id·도입 줄·필수 절과 순서)을 따른다 | `SpecStructureTest`(CI `api` 잡) |
| 서버가 기본값 없이 읽는 환경 변수는 `deploy/home/.env.example`에 적는다 | `EnvExampleTest`(CI `api` 잡) |
| 코드가 내는 오류 코드·상태 값과 스펙의 한도 숫자는 스펙과 같게 둔다 | `SpecErrorCodeTest`, `SpecValueTest`, `ValueCheckCatalogIT`(CI `api` 잡) |
| 동의 문서의 새 버전은 번역본과 함께 낸다 | `ConsentManifestLocaleTest`(CI `api` 잡) |
| Langfuse로 보내는 속성을 더하면 처리방침 7-1항·8항과 `privacy`·`ai_analysis` 동의 문서에도 적어 새 버전으로 낸다 | `LangfusePolicyParityTest`(CI `api` 잡) |
| 웹 계측 이벤트·속성을 바꾸면 `apps/web/ANALYTICS.md` §3 표도 고친다 | `apps/web/tests/analytics-posthog.test.mjs`(CI `web` 잡) |
| 웹·ops·백업 Dockerfile이 새 경로를 `COPY`하면 `deploy/image-tag.sh`의 표에 넣는다. 이미지 이름이 그 입력의 지문이라 빠지면 바뀐 코드가 옛 이미지로 나간다 | `deploy/guard-test.sh`(CI `smoke` 잡 「Deploy guard tests」) |
| 새 기능 스펙은 [specs/README](docs/specs/README.md) 기능 표에 넣고, 지운 스펙은 표에서도 지운다 | `SpecStructureTest`(CI `api` 잡) |
| 뒤로 가기를 막는 화면(`usePreventRemove`·`useWaitExit`)은 막는 동안 iOS 밀어서 나가기를 끄거나(`gestureEnabled`) 막는 조건에서 iOS를 뺀다. 쓰던 내용을 버릴지 묻는 화면은 `useDiscardGuard`를 쓴다 | ESLint `acttub/ios-swipe-back`(CI `mobile` 잡, `npm run test:coverage`) |
| 스크린리더에서 숨기는 요소는 `accessibilityElementsHidden`과 안드로이드 짝 `importantForAccessibility`를 같은 태그에 붙인다 | ESLint `acttub/screen-reader-hidden`(CI `mobile` 잡, `npm run test:coverage`) |
| 앱에서 React Compiler가 건너뛰는 함수를 늘리지 않는다. `finally`는 `lib/run-task.ts`, 한 번 도는 효과의 린트 끄기 주석은 `hooks/use-on-mount.ts`를 쓴다. 줄었으면 그 시험의 목록에서도 지운다 | `apps/mobile/tests/react-compiler-skips.test.mjs`(CI `mobile` 잡, `npm run test:coverage`) |
| 앱 코드·테스트에 타입 오류를 남기지 않는다. 응답 타입에 없는 필드를 읽거나 없는 라우트로 보내면 실패한다 | `apps/mobile`의 `npm run typecheck`(CI `mobile` 잡 「타입 검사」) |
