---
description: 변경 범위에 해당하는 앱을 CI와 같은 명령으로 검사하고 미실행 사유를 보고한다
---

# 변경 범위 검증

저장소 루트에서 아래 순서로 진행한다. `.github/workflows/ci.yml`이 검사 명령·순서·환경의 정본이다.
PR 에서도 `dev` 에서도 CI 가 저절로 돌지 않는다. 이 검사를 빼먹으면 운영에 내보내기 전 전체 검사까지 아무도 모른다.

1. `git rev-parse --verify origin/dev`와 `git merge-base origin/dev HEAD`가 실패하면 범위를 추측하지 말고
   중단한다. 비교 기준 SHA와 현재 HEAD를 보고한다.
2. merge-base 이후의 브랜치 커밋·staged·unstaged·untracked 경로를 범위 판정에 넣어 대상 잡을 정한다.

   ```bash
   base="$(git merge-base origin/dev HEAD)" || exit 1
   files="$({ git -c core.quotePath=false diff --name-only --no-renames "$base"
              git -c core.quotePath=false ls-files --others --exclude-standard; } | sort -u)"
   CHANGED_FILES="$files" .github/scripts/ci-changes.sh
   ```

   `true`인 판정이 대상이다. 선택한 앱의 `apps/<app>/CLAUDE.md`를 확인한다.
3. `repo` 잡은 판정과 상관없이 실행한다. 대상 잡은 `ci.yml`의 `run` 단계를 같은
   작업 디렉터리·순서로 실행한다(설치·캐시·업로드 단계는 뺀다. api 는 `-PtestForks=1` 도 빼고 `./gradlew test` 로 돌린다).
   `api` 없이 `api_docs` 만 켜졌으면 저장소 문서를 읽는 시험만 돌린다: `./gradlew test -PtestTag=docs`.
4. 의존성·도구 설치, 자동 다운로드, 소스 자동 수정, OpenAPI 갱신은 하지 않는다.
   `pnpm install`, `npm ci`, `npx`, `pnpm dlx`, `--fix`를 실행하지 않는다.
   실행 전에 CI의 런타임 버전과 설치된 도구·의존성을 확인한다. API는 JDK·Gradle 캐시,
   Docker/Testcontainers 이미지와 ffmpeg·ffprobe도 확인하며, 설치나 다운로드가 필요하면 미실행으로 남긴다.
   web 빌드 실패 시 생성 타입에 의존하는 typecheck는 미실행으로 남긴다. 독립된 검사는 계속할 수 있다.
   별도 요청으로 실행한 검사(mobile 의 lint·typecheck 등)는 추가 검사로 구분한다.
5. API 계약 변경이면 `apps/api/CONTRACT.md`의 계약 변경 절차에 따라 소비 앱 영향과 추가 검증을 확인한다.
   `smoke` 판정이 켜졌으면 로컬에서 돌리지 않는다. 브랜치를 올린 뒤
   `gh workflow run ci.yml --ref <브랜치>`로 전체 검사를 한 번 돌리고 그 실행이 통과했는지 본다.
   실제 모델 평가 등 별도 환경의 검사는 이 명령의 통과로 대신하지 않는다.
6. 결과를 PR 본문 Verification 에 적는다. 검사별로 작업 디렉터리·명령·결과(`성공` / `실패` / `미실행`)와 근거를 보고한다.
   실행한 검사는 종료 코드와 실패 요약을, 미실행 검사는 변경 범위 제외·환경 부족·선행 실패 등의 사유를 적는다.
   대상 앱이 없거나 검사를 건너뛴 것을 전체 CI 통과로 표현하지 않는다. 별도 CI 잡의 미실행과 추가 검사도 구분한다.
   검사 전후 `git status --short`와 diff를 비교해 생성물 등 새 변경을 알리고 임의로 되돌리지 않는다.
