---
description: 변경 범위에 해당하는 앱을 CI와 같은 명령으로 검사하고 미실행 사유를 보고한다
---

# 변경 범위 검증

저장소 루트에서 아래 순서로 진행한다. `.github/workflows/ci.yml`이 검사 명령·순서·환경의 정본이다.

1. `CLAUDE.md`, `.github/workflows/ci.yml`, `.github/scripts/ci-changes.sh`를 확인한다.
   `git rev-parse --verify origin/dev`와 `git merge-base origin/dev HEAD`가 실패하면 범위를 추측하지 말고
   중단한다. 비교 기준 SHA와 현재 HEAD를 보고한다.
2. merge-base 이후 브랜치 커밋, staged, unstaged, untracked 파일의 합집합을 수집한다.
   아래 명령의 출력을 NUL 구분으로 처리하고 중복을 제거한다. 삭제와 이동 전후 경로를 모두 포함한다.

   ```bash
   base="$(git merge-base origin/dev HEAD)" || exit 1
   git diff --name-only --no-renames -z "$base" HEAD
   git diff --cached --name-only --no-renames -z
   git diff --name-only --no-renames -z
   git ls-files --others --exclude-standard -z
   ```

3. 수집한 경로에 `ci-changes.sh`의 dev PR 경로 판정을 적용해 대상 앱을 정한다.
   앱 디렉터리뿐 아니라 공유 설정·패키지와 다른 앱이 읽는 파일도 현재 판정대로 반영한다.
   이 스크립트는 CI의 merge commit(`HEAD^1`)을 전제로 하므로 로컬 HEAD에서 그대로 실행하지 않는다.
   선택한 앱의 `apps/<app>/CLAUDE.md`와 실제 실행 스크립트를 확인한다.
4. 문서 참조 검사는 변경 앱 유무와 관계없이 루트에서 `python3 .github/scripts/doc-refs.py`로 실행한다.
   선택한 앱만 아래 명령을 순서대로 실행한다. CI가 달라졌으면 현재 워크플로의 명령·순서를 따른다.

   | 앱 | 작업 디렉터리 | CI 검사 명령과 순서 |
   |---|---|---|
   | web | 저장소 루트 | `pnpm lint` → `pnpm build` → `pnpm typecheck` → `pnpm --filter web test:coverage` |
   | api | `apps/api` | `./gradlew test jacocoTestReport --no-daemon` |
   | mobile | `apps/mobile` | `npm run test:coverage` → `npm run test:screens` |

5. 의존성·도구 설치, 자동 다운로드, 소스 자동 수정, OpenAPI 갱신은 하지 않는다.
   `pnpm install`, `npm ci`, `npx`, `pnpm dlx`, `--fix`를 실행하지 않는다.
   실행 전에 CI의 런타임 버전과 설치된 도구·의존성을 확인한다. API는 JDK·Gradle 캐시,
   Docker/Testcontainers 이미지와 ffmpeg·ffprobe도 확인하며, 설치나 다운로드가 필요하면 미실행으로 남긴다.
   web 빌드 실패 시 생성 타입에 의존하는 typecheck는 미실행으로 남긴다. 독립된 검사는 계속할 수 있다.
   mobile의 lint·typecheck는 CI 검사에 포함하지 않는다. 별도 요청으로 실행한 검사는 추가 검사로 구분한다.
6. API 계약 변경이면 `apps/api/CONTRACT.md`의 계약 변경 절차에 따라 소비 앱 영향과 추가 검증을 확인한다.
   `smoke`, `smoke-monitoring`, `smoke-restore`의 대상 여부도 경로 판정으로 확인하되 이 명령에서 실행하지 않는다.
   Sonar·실제 모델 평가 등 원격 또는 별도 환경의 검사도 이 명령의 통과로 대신하지 않는다.
7. 검사별로 작업 디렉터리·명령·결과(`성공` / `실패` / `미실행`)와 근거를 보고한다.
   실행한 검사는 종료 코드와 실패 요약을, 미실행 검사는 변경 범위 제외·환경 부족·선행 실패 등의 사유를 적는다.
   대상 앱이 없거나 검사를 건너뛴 것을 전체 CI 통과로 표현하지 않는다. 별도 CI 잡의 미실행과 추가 검사도 구분한다.
   검사 전후 `git status --short`와 diff를 비교해 생성물 등 새 변경을 알리고 임의로 되돌리지 않는다.
