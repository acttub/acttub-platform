# 브랜치·릴리스 전략

이 문서는 Acttub 플랫폼의 개발 통합, 릴리스, 긴급 수정 흐름의 정본입니다.
목표는 `dev`에서 검증한 변경을 예측 가능한 단위로 운영에 올리고, 운영과 개발
브랜치의 내용이 갈라지는 일을 막는 것입니다.

현재 배포·복구 절차는 [홈서버 배포](deploy/DEPLOY-HOME.md)에 있습니다. 자동 배포를 도입한
배경은 [이전 AWS 배포 기록](https://github.com/acttub/acttub-platform/blob/c2b76b09/docs/archive/soma489/DEPLOY-VPC.md) 6-5에 보존합니다.

## 원칙

- `main`은 현재 운영에 배포된 코드입니다. `main` 머지는 곧 운영 릴리스입니다.
- `dev`는 다음 릴리스를 통합·검증하는 브랜치이며 항상 릴리스 가능한 상태를
  유지합니다.
- 작업 브랜치는 짧게 유지하고, 미완성 기능은 장기 브랜치 대신 feature flag로
  숨깁니다.
- 일반 릴리스는 검증된 `dev` 전체를 `main`으로 승격합니다. 커밋을 골라
  cherry-pick해서 별도의 릴리스 이력을 만들지 않습니다.
- `release/*`는 [안정화가 필요한 릴리스](#안정화가-필요한-릴리스)의 조건에서만 만드는 임시
  안정화 브랜치입니다.
- `hotfix/*`는 미출시 변경이 섞이지 않도록 반드시 `main`에서 시작합니다.
- `main`과 `dev`에는 직접 push·force push하지 않고 CI를 통과한 PR로만 합칩니다.
- `main`에서 시작한 변경(hotfix, revert)은 반드시 `dev`로 역병합합니다.

## 브랜치 역할과 수명

| 브랜치 | 시작점 | 용도 | 종료 |
| --- | --- | --- | --- |
| `main` | 장기 유지 | 운영에 배포된 정확한 이력 | 삭제하지 않음 |
| `dev` | 장기 유지 | 다음 릴리스 통합 및 개발 환경 배포 | 삭제하지 않음 |
| `feat/SOMA-123-short-name` | `dev` | 하나의 기능 또는 이슈 | `dev` 머지 후 삭제 |
| `fix/SOMA-123-short-name` | `dev` | 아직 운영되지 않은 코드의 수정 | `dev` 머지 후 삭제 |
| `release/YYYY-MM-DD[-slug]` | `dev` | 릴리스 후보 동결 및 QA 차단 버그 수정 | `main`, `dev` 반영 후 삭제 |
| `hotfix/SOMA-123-short-name` | `main` | 운영 장애나 긴급 결함 수정 | `main`, `dev` 반영 후 삭제 |

## Merge 방식

| PR | Merge 방식 | 이유 |
| --- | --- | --- |
| `feat/*`, `fix/*` → `dev` | Squash merge | Jira 이슈 하나를 되돌릴 수 있는 커밋 하나로 유지 |
| `dev` → `main` | Merge commit | 릴리스 경계와 포함된 개발 이력을 보존 |
| `release/*` → `main` | Merge commit | 검증한 릴리스 후보의 경계를 보존 |
| `release/*` → `dev` | Merge commit | 릴리스 중 수정과 조상 관계를 개발선에 그대로 반영 |
| `hotfix/*` → `main` | Merge commit | `main` ruleset이 merge commit만 허용 |
| `main` → `dev` | Merge commit | hotfix·revert 등 운영에서 시작한 변경과 조상 관계를 보존 |

`main` 대상 PR은 ruleset(`Require merge commits for main (release)`)이 merge
commit만 허용합니다. GitHub은 출발 브랜치별로 merge 방식을 나눌 수 없으므로
hotfix도 예외가 아닙니다. 긴급 수정을 커밋 하나로 남기고 싶으면 PR을 열기 전에
로컬에서 정리합니다.

`main`을 `dev`에 역병합할 때도 squash·rebase를 쓰지 않습니다. 동일한 변경을 다른
SHA로 복제하면 이후 revert와 충돌 판단이 어려워집니다.

## 주간 릴리스 주기

2026-12-02에 팀(최우영·황인성·류지성)이 정한 주기입니다. 결정 배경과 비용 분담은 팀 위키
`decisions/team-workflow-weekly-wednesday`에 있습니다.

| 요일 | 하는 일 |
| --- | --- |
| 목~화 | 온라인으로 각자 자기 티켓을 작업하고, 다른 사람의 티켓을 검토합니다. 리뷰는 화요일까지 끝냅니다. |
| 수 | 대면 회의. 꼭 필요한 소통 사항만 논의하고, 티켓을 가볍게 리뷰해 `main`에 머지하고 출시합니다. 다음 스프린트 목표와 티켓을 정합니다. |

- `main` 머지([일반 릴리스](#일반-릴리스))는 수요일에만 합니다. 서버와 앱 모두 수요일에 릴리스합니다.
- 예외는 급한 [Hotfix](#hotfix)뿐입니다. 요일과 관계없이 필요한 시점에 바로 반영하며, 주로 황인성이 맡습니다.
- 다른 사람의 PR은 모두가 검토합니다.
- PR은 연 사람이 머지합니다.
- 다른 사람의 PR에서 고칠 점은 리뷰 댓글로 알리고 커밋을 올리지 않습니다. 꼭 필요하면 작성자에게 알리고 올립니다.
  마지막 push 는 push 한 사람이 승인할 수 없어서([보호 규칙](#보호-규칙)), 남이 올리면 승인할 수 있는 사람이 한 명 줄어듭니다.

| 사람 | 맡는 일 |
| --- | --- |
| 최우영 | 사용자 문의·리뷰·사용 행동을 분석해 필요한 작업을 티켓으로 올립니다. 유입 채널, BM·기획·기능 정리, 장애·문의·챌린지 관리를 맡습니다. |
| 황인성 | 백엔드·인프라 관리, 기능 개발, ops 관리, hotfix를 맡습니다. |
| 류지성 | 앱·웹 개발과 디자인을 맡습니다. |

최우영이 올린 티켓을 황인성·류지성이 확인해 작업합니다. 목표는 2027-01-01까지 손익분기(BEP) 달성입니다.

## 일반 릴리스

일반적인 선택입니다. `dev`의 모든 변경을 함께 출시할 수 있을 때 별도
`release/*` 브랜치를 만들지 않습니다.

```mermaid
flowchart LR
  F["feat/* 또는 fix/*"] -->|Squash merge| D[dev]
  D -->|자동 배포| Q[개발 환경 검증]
  Q -->|통과| D
  D -->|Merge commit| M[main]
  M -->|운영 자동 배포| P[Production]
  M --> T[운영 태그]
```

1. 작업 브랜치를 `dev`에서 만들고 PR을 Squash merge합니다.
2. 개발 환경에서 통합 동작과 하위 호환성을 확인합니다.
3. 출시 범위가 확정되면 `dev`에서 `main`으로 릴리스 PR을 엽니다. 아래 링크로
   열면 릴리스 전용 템플릿이 붙습니다.
   <https://github.com/acttub/acttub-platform/compare/main...dev?template=release.md>
4. CI 통과를 확인하고 릴리스 템플릿의 항목을 모두 채웁니다([PR과 Jira](#pr과-jira)).
5. Merge commit으로 합칩니다. 이 시점에 운영 자동 배포가 시작됩니다.
6. 성공한 운영 커밋에 `prod-YYYY.MM.DD.N` 형식의 annotated tag를 붙입니다.

7. 운영 배포를 확인한 뒤 `main` → `dev` 역병합 PR을 열어 Merge commit으로 합칩니다. 릴리스 PR의 Merge commit이
   `main`에만 있으므로 그것을 `dev`에 돌려놓습니다. 코드 변경은 없습니다.

`main`에서 revert를 했다면 아래 [운영 롤백](#운영-롤백)을 따릅니다.

## 안정화가 필요한 릴리스

기본은 [일반 릴리스](#일반-릴리스)입니다. 다음 중 하나일 때만 `release/*`를 만듭니다.

- `dev`에 이번에 내보내면 안 되는 변경이 이미 합쳐져 있고 feature flag로 숨길 수 없을 때
- QA가 하루 이상 걸리고 그동안 `dev` 머지를 멈출 수 없을 때(예: 모바일 스토어 심사)

그 밖에는 릴리스 PR을 열기 전에 `dev` 머지를 잠시 멈추고 개발 환경에서 확인한 뒤
`dev`를 그대로 `main`에 합칩니다. 아래 staging 배포가 생기고 하루 이상 걸리는 QA가
잦아지면 이 기준을 다시 봅니다.

```mermaid
flowchart LR
  D[dev] -->|분기| R["release/*"]
  D --> N[다음 릴리스 개발]
  R -->|QA 차단 버그만 수정| R
  R -->|Merge commit| M[main]
  R -->|Merge commit| D
  M --> P[Production]
```

1. 릴리스 범위를 포함한 `dev` 커밋에서 `release/YYYY-MM-DD[-slug]`를 만듭니다.
2. 브랜치를 만든 뒤에는 새 기능을 추가하지 않습니다. QA를 막는 수정만 직접
   반영합니다.
3. 같은 수정이 필요하다고 `dev`에 따로 다시 구현하거나 cherry-pick하지 않습니다.
4. 검증이 끝나면 `release/*`를 `main`에 Merge commit으로 합칩니다.
5. 운영 배포를 확인한 직후 같은 `release/*`를 `dev`에 Merge commit으로 합칩니다.
6. 운영 태그를 만들고 원격 `release/*` 브랜치를 삭제합니다.

현재 `.github/workflows/deploy.yml`은 `dev`와 `main`만 자동 배포합니다. 따라서
`release/*`를 만드는 것만으로 별도 staging 환경이 생기지는 않습니다. 호스팅된
릴리스 후보를 QA하려면 release 브랜치용 staging 배포를 별도 작업으로 추가해야
합니다. 그 전에는 Actions의 수동 운영 배포에서 `release/*` ref를 선택해 시험하지
않습니다.

## Hotfix

```mermaid
flowchart LR
  M[main] -->|분기| H["hotfix/SOMA-123-*"]
  H -->|Merge commit| M
  M -->|운영 자동 배포| P[Production]
  M -->|Merge commit| D[dev]
  M --> T[운영 태그]
```

1. 최신 `main`에서 `hotfix/SOMA-123-short-name`을 만듭니다.
2. 긴급 수정과 필요한 회귀 테스트만 포함한 PR을 `main`으로 엽니다. 커밋이
   여러 개면 PR을 열기 전에 로컬에서 정리합니다.
3. Merge commit으로 합치고 운영 배포를 확인한 뒤 태그를 붙입니다.
4. 즉시 `main` → `dev` PR을 Merge commit으로 합칩니다.
5. 열려 있는 `release/*`가 있다면 `main`을 해당 브랜치에도 Merge commit으로
   합치고 다시 QA합니다.

`dev`에는 미출시 변경이 있으므로 hotfix를 `dev`에서 만들거나 `dev` 전체를
hotfix와 함께 운영에 올리지 않습니다.

## 운영 롤백

`main`에서 revert한 변경은 `dev`에 원본이 그대로 남습니다. 이 상태로 다음
릴리스를 하면 revert가 되살아나는 것이 아니라, **그 변경이 운영에서만 조용히
빠진 채로 남습니다.** `dev`에는 코드가 멀쩡히 있으므로 코드를 봐도 PR을 봐도
드러나지 않습니다.

merge base 이후 `dev`가 그 파일을 건드리지 않았다면 Git은 `main` 쪽의 삭제를
그대로 유지하기 때문입니다. 이 저장소에서 실제로 조용한 삭제 3건과 잘못된
되돌림 20건이 생겨 `SOMA-402`(PR #218)에서 `-s ours` 역머지로 수습했습니다.

```mermaid
flowchart LR
  D1["dev: A"] -->|Merge commit| M1["main: A"]
  M1 -->|revert| M2["main: A 제거됨"]
  D1 --> D2["dev: A 그대로 + B"]
  D2 -->|다음 릴리스| M3["main: B는 반영, A는 없는 채로"]
  M2 --> M3
```

1. `main`에서 revert PR을 열고 Merge commit으로 합칩니다. DB 마이그레이션 파일(`V*.sql`)은 남기고 코드만
   되돌립니다. 이미 적용한 DB에서 파일이 없어지거나 바뀌면 새 api가 뜨지 못합니다. 스키마를 되돌려야 하면
   새 번호로 씁니다. `repo-rules.py`가 지우거나 고친 파일을 막습니다.
2. 운영 배포와 장애 해소를 확인합니다.
3. **즉시** `main` → `dev` PR을 Merge commit으로 합칩니다. 같은 revert를 `dev`에
   따로 만들지 않습니다([Merge 방식](#merge-방식)). 이 단계를 건너뛰면 위 사고가
   그대로 발생합니다.
4. 열려 있는 `release/*`가 있다면 거기에도 `main`을 Merge commit으로 합칩니다.
5. 되돌린 변경을 다시 넣을 때는 `dev`에서 revert를 revert하는 PR을 새로 엽니다.
   원본 커밋을 cherry-pick하지 않습니다.

## PR과 Jira

- 작업 및 hotfix 브랜치 이름과 PR 제목에는 `SOMA-123` 형식의 이슈 키를 넣습니다.
  PR 제목은 `SOMA-123 <한국어 요약>`입니다.
- 여러 이슈를 묶는 릴리스 브랜치는 Jira 단일 키 규칙의 예외입니다.
- 이 키로 Jira 상태가 옮겨집니다([`jira-status.yml`](../.github/workflows/jira-status.yml)). 브랜치를 올리면 브랜치 이름의 키가
  진행 중으로, PR을 열면 제목의 키가 검토 중으로, 머지하면 완료로 갑니다. 이미 앞선 상태인 이슈는 뒤로 돌리지 않습니다.
- `main`으로 가는 PR이 열리거나 머지되면 [`main-pr-slack.yml`](../.github/workflows/main-pr-slack.yml)이 Slack #운영-배포에 알립니다.
  `dev`에 머지된 PR은 [`dev-merge-digest.yml`](../.github/workflows/dev-merge-digest.yml)이 다음 날 09:00 KST에 #개발-소식으로 모아 보냅니다.
- Squash merge 커밋의 제목은 PR 제목을 그대로 씁니다(`SOMA-123 <한국어 요약> (#번호)`). 루트 `CLAUDE.md` 「커밋」의
  형식과 "이슈 키를 넣지 않는다"는 브랜치 안의 커밋에 적용합니다.
- 릴리스 PR 제목은 `release: YYYY-MM-DD <요약>`으로 쓰고, 본문은 릴리스 템플릿
  [`.github/PULL_REQUEST_TEMPLATE/release.md`](../.github/PULL_REQUEST_TEMPLATE/release.md)의
  항목을 모두 채웁니다.

## DB와 배포 안전성

- 스키마 변경은 expand → 호환 코드 배포 → 데이터 전환 → contract 순으로 여러
  릴리스에 나눕니다.
- 컬럼·테이블 삭제와 이를 사용하지 않는 코드를 한 릴리스에 묶지 않습니다.
- 프론트와 API는 병렬 배포되어도 구버전과 신버전 조합이 동작해야 합니다.
- 배포는 새 API가 healthy가 될 때까지 옛 API를 내리지 않습니다([홈서버 배포 §3](deploy/DEPLOY-HOME.md#3-actions와-일상-배포)).
  새 API가 기동하며 적용한 마이그레이션 위에서 옛 API가 잠시 요청을 계속 받으므로, 마이그레이션은 직전 운영 API의
  읽기·쓰기를 깨지 않아야 합니다. 값 목록(CHECK) 좁히기, 옛 코드가 쓰는 컬럼·테이블의 이름·타입 변경과 삭제, 기본값 없는
  NOT NULL처럼 옛 코드를 깨는 변경은 먼저 코드가 그것을 쓰지 않게 배포하고 다음 배포에서 스키마를 바꿉니다(V31은 한
  배포에 묶어 옛 API가 `stopped`를 쓰다 CHECK에 걸린 예입니다).
- 그동안 두 API의 예약 작업·워커도 함께 돕니다. 작업은 DB 잠금·임대로 집고, 작업의 형식을 바꿀 때도 두 판이 서로가
  만든 작업을 처리할 수 있어야 합니다.
- 코드를 되돌려도(revert·직전 운영 태그 재배포) 적용된 마이그레이션과 데이터는 그대로입니다
  ([CONTRACT §5-5](../apps/api/CONTRACT.md#5-5-flyway-가-스키마를-소유한다)). 운영 배포가 실패했을 때
  되돌리는 절차는 [홈서버 배포 §4](deploy/DEPLOY-HOME.md#4-코드-배포-복구)를 따릅니다.

## 보호 규칙

- `dev`·`main`: ruleset `Require pull requests and checks (dev, main)` 하나가 삭제와 force push를 막고, PR과
  CI 필수 검사를 요구합니다. 잡 이름을 바꿀 때는 `.github/workflows/ci.yml` 머리 주석을 따릅니다.
- 같은 ruleset 이 **작성자가 아닌 사람 한 명의 승인**을 요구합니다(2026-12-10). 승인 뒤 새 push 가 오면 승인이
  취소되고, 마지막 push 는 push 한 사람이 아닌 사람이 승인해야 합니다. 승인의 목적은 모든 변경을 읽는 것이 아니라
  어떤 PR 인지 사람이 확인하는 것이라, 에이전트에게 요약(무엇을 왜 바꿨는지·위험한 곳·Claude 리뷰 결과)을 시켜
  보고 승인해도 됩니다. 에이전트는 사람이 시킨 PR 만 승인합니다(루트 `CLAUDE.md` 「커밋」).
- 저장소 admin 은 ruleset 을 우회해 머지할 수 있지만 `Require pull requests and checks (dev, main)`(사람 승인·CI 필수 검사)는
  **우회하지 않습니다**. 승인해 줄 사람이 없으면 기다립니다. 우회는 아래 Sonar 규칙의 장애 때만 사람 관리자가 하고, 에이전트는
  우회하지 않습니다(루트 `CLAUDE.md` 「커밋」).
- `dev`: ruleset `Require SonarCloud Code Analysis (dev)`가 SonarQube Cloud 품질 게이트 검사 `SonarCloud Code Analysis`도
  요구합니다. `main`(릴리스·hotfix)은 요구하지 않습니다. 저장소 관리자는 Sonar 장애 때 PR 화면에서 이 규칙을 우회해 머지할 수 있습니다.
- Sonar가 잘못 막으면 이슈를 SonarQube Cloud 화면에서 Accept나 False positive로 넘깁니다. 그 권한(Administer Issues)은 Sonar 조직
  `acttub` 멤버에게만 있습니다(지금은 황인성). 커버리지·중복 조건은 넘길 수 없어 테스트를 더하거나 중복을 없앱니다.
- `main`: ruleset `Require merge commits for main (release)`이 merge 방식을 merge commit 하나로 좁힙니다. 두
  ruleset이 같은 브랜치에 걸리면 GitHub은 둘 다 허용하는 방식만 남깁니다.
- 백엔드·인프라(`apps/api/`·`apps/pron/`·`deploy/`·`.github/`·`docs/deploy/`)를 건드린 PR 은 [`.github/CODEOWNERS`](../.github/CODEOWNERS)가
  황인성에게 리뷰를 자동 요청합니다. 요청일 뿐 머지 조건이 아니라 「코드 주인 승인 필수」는 켜지 않습니다.
- `main` 대상 PR: 운영 영향과 롤백 계획을 리뷰한 뒤 merge
- 운영 태그: 이동하거나 재사용하지 않음
