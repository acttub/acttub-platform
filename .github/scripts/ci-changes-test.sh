#!/usr/bin/env bash
# ci-changes.sh 의 범위 판정 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/ci-changes-test.sh
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/ci-changes.sh"
failures=0

# check <켜질 판정들(이름순)> <바꾼 파일...>
check() {
  local want="$1" out got; shift
  # 스크립트가 실패한 것을 빈 판정으로 읽지 않는다.
  if out="$(CHANGED_FILES="$(printf '%s\n' "$@")" "$SCRIPT" 2>&1)"; then
    got="$(tr ' ' '\n' <<< "$out" | sed -n 's/=true$//p' | sort | xargs)"
  else
    got="스크립트 실패: $out"
  fi
  if [ "$got" = "$want" ]; then
    printf 'ok    %-40s %s\n' "[$want]" "$*"
  else
    printf 'FAIL  %s\n      기대 [%s] 실제 [%s]\n' "$*" "$want" "$got"
    failures=$((failures + 1))
  fi
}

ALL="api api_docs mobile ops pron smoke web"

# CI 나 이 판정을 고치면 전부 돈다.
check "$ALL" .github/workflows/ci.yml
check "$ALL" .github/scripts/ci-changes.sh
check "$ALL" .github/actions/setup-java-gradle/action.yml

# 앱 하나만 바꾸면 그 앱의 검사만 돈다. 스모크는 Dockerfile 이 바뀔 때만 돈다.
check "api api_docs" apps/api/src/main/java/A.java
check "api api_docs" apps/api/modules/account/src/main/java/A.java
check "web" apps/web/src/a.ts
check "mobile" apps/mobile/lib/a.ts
check "ops" apps/ops/src/lib/a.ts
check "ops smoke" apps/ops/Dockerfile
check "api api_docs smoke" apps/api/Dockerfile
check "smoke web" apps/web/Dockerfile
check "api api_docs web" apps/web/src/a.ts apps/api/build.gradle.kts
check "pron" apps/pron/app.py

# 어느 검사도 읽지 않는 문서·루트 에이전트 지침만 바꾸면 아무것도 돌지 않는다.
check "" docs/a.md
check "" CLAUDE.md
check "" REVIEW.md
# 앱 안의 에이전트 지침은 건너뛰지 않는다.
check "web" apps/web/CLAUDE.md
check "ops" apps/ops/CLAUDE.md

check "smoke" deploy/monitoring/alloy/config.alloy
check "api_docs smoke" deploy/home/compose.yml
check "api_docs smoke" deploy/home/.env.example
check "smoke" deploy/home/deploy.sh
check "smoke" deploy/home/lib.sh
check "smoke" deploy/home/backup/run.sh
check "smoke" deploy/guard.sh
check "api api_docs smoke" apps/api/src/main/resources/db/migration/V99__x.sql
check "api api_docs smoke" apps/api/src/test/resources/schema-fingerprint.sql

check "mobile ops web" pnpm-lock.yaml
check "mobile ops web" package.json
check "mobile ops web" packages/shared/src/kst.ts
check "mobile ops web" infra/x
check "api_docs mobile ops smoke web" .github/workflows/deploy.yml

# api 테스트가 읽는 다른 앱의 파일(ReadingExampleEnglishDraftTest).
check "api_docs mobile" apps/mobile/lib/reading/sample.ts
check "api_docs" docs/specs/account/consent.md
# TableOwnerTest 가 구조 문서의 「테이블 주인」 표를 읽는다.
check "api_docs" docs/ARCHITECTURE.md
# ScheduledSwitchDocTest 가 배포 문서의 복구 스위치 표를 읽는다.
check "api_docs" docs/deploy/DEPLOY-HOME.md
# web·mobile 테스트·빌드가 읽는 다른 앱의 파일.
check "api api_docs mobile web" apps/api/spec/openapi.json
check "api api_docs web" apps/api/src/main/resources/admissions/notices.json
check "api api_docs web" apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/BillingRules.java
check "api api_docs web" apps/api/src/main/resources/consent-docs/privacy_policy.md
check "mobile web" apps/mobile/app.json
check "mobile web" apps/mobile/eas.json
check "mobile" apps/mobile/app/other.tsx
# 한글 경로
check "api api_docs" "apps/api/src/main/resources/한글.txt"

# 바뀐 파일이 없으면 아무것도 켜지 않는다.
check "" ""

if [ "$failures" -ne 0 ]; then
  printf '\n✗ %s 경우가 기대와 다르다\n' "$failures" >&2
  exit 1
fi
printf '\n✔ ci-changes.sh 범위 판정 테스트 통과\n'
