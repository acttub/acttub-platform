#!/usr/bin/env bash
# ci-changes.sh 의 범위 판정 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/ci-changes-test.sh
# 경로 규칙은 CHANGED_FILES 로, 밤 검사는 임시 git 저장소와 가짜 gh 로 본다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/ci-changes.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/ci-changes-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
# 사용자의 git 설정(서명·훅·quotePath 등)이 섞이지 않게 한다.
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.com GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.com
failures=0

# judged <명령...> — 판정을 돌려 true 인 이름을 정렬해 한 줄로 찍는다. 스크립트가 실패하면 "스크립트실패" 를 찍는다.
# 빈 판정을 기대하는 경우가 실패를 통과로 읽지 않게 한다.
judged() {
  : > "$WORK/out"
  if ! env GITHUB_OUTPUT="$WORK/out" "$@" > /dev/null 2>&1; then
    echo 스크립트실패
    return
  fi
  sed -n 's/=true$//p' "$WORK/out" | sort | xargs
}

# expect <켜질 판정들> <실제 판정> <설명>
expect() {
  local want
  want="$(printf '%s\n' $1 | sort | xargs)"
  if [ "$2" = "$want" ]; then
    printf 'ok    %-40s %s\n' "[$want]" "$3"
  else
    printf 'FAIL  %s\n      기대 [%s] 실제 [%s]\n' "$3" "$want" "$2"
    failures=$((failures + 1))
  fi
}

# check <켜질 판정들> <바꾼 파일...> — 경로 규칙
check() {
  local want="$1"; shift
  expect "$want" "$(judged CHANGED_FILES="$(printf '%s\n' "$@")" "$SCRIPT")" "$*"
}

ALL="api api_docs monitoring restore web mobile smoke ops pron"

# CI 자신을 고치면 전부 돈다.
check "$ALL" .github/workflows/ci.yml
check "$ALL" .github/scripts/ci-changes.sh
check "$ALL" .github/actions/setup-java-gradle/action.yml

# 앱 하나만 바꾸면 그 앱의 잡만 돈다. 스모크는 Dockerfile 이 바뀔 때만 돈다.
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

# 어느 잡도 읽지 않는 문서·루트 에이전트 지침만 바꾸면 아무것도 돌지 않는다.
check "" docs/a.md
check "" CLAUDE.md
check "" REVIEW.md
# 앱 안의 에이전트 지침은 건너뛰지 않는다.
check "web" apps/web/CLAUDE.md
check "ops" apps/ops/CLAUDE.md

check "monitoring" deploy/monitoring/alloy/config.alloy
check "api_docs monitoring restore smoke" deploy/home/compose.yml
check "api_docs restore smoke" deploy/home/.env.example
check "monitoring restore smoke" deploy/home/deploy.sh
check "monitoring restore smoke" deploy/home/lib.sh
check "restore smoke" deploy/home/backup/run.sh
check "smoke" deploy/guard.sh
check "api api_docs restore smoke" apps/api/src/main/resources/db/migration/V99__x.sql
check "api api_docs restore smoke" apps/api/src/test/resources/schema-fingerprint.sql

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

# 밤 검사. dev 와, dev 의 끝 커밋만 받은 러너를 흉내 낸다. 가짜 gh 는 $WORK/runs.json 을 진짜 jq 로 거른다.
mkdir "$WORK/bin"
cat > "$WORK/bin/gh" <<'MOCK'
#!/usr/bin/env bash
set -euo pipefail
[ "$1 $3" = "api --jq" ] || { echo "가짜 gh 가 모르는 호출: $*" >&2; exit 2; }
[ "$2" = "repos/acttub/test/actions/workflows/ci.yml/runs?branch=dev&status=success&per_page=1" ] || { echo "다른 주소: $2" >&2; exit 2; }
jq -r "$4" "$RUNS"
MOCK
chmod +x "$WORK/bin/gh"
DEV="$WORK/dev"
git init -q -b dev "$DEV"
git -C "$DEV" config uploadpack.allowAnySHA1InWant true

# put <파일> — 내용은 경로 자체라 파일마다 다르다.
put() { mkdir -p "$(dirname "$DEV/$1")"; printf '%s\n' "$1" > "$DEV/$1"; }
commit() { git -C "$DEV" add -A; git -C "$DEV" commit -q --allow-empty -m "$1"; git -C "$DEV" rev-parse HEAD; }
# runs [커밋] — 마지막으로 성공한 실행의 커밋. 없으면 성공 기록이 없다.
runs() { if [ $# -gt 0 ]; then printf '{"workflow_runs":[{"head_sha":"%s"}]}' "$1"; else printf '{"workflow_runs":[]}'; fi > "$WORK/runs.json"; }
# ci <event> — 지금 dev 끝을 얕게 받아 판정한다.
ci() {
  rm -rf "$WORK/runner"
  git clone -q --depth 1 -b dev "file://$DEV" "$WORK/runner"
  (cd "$WORK/runner" && judged PATH="$WORK/bin:$PATH" RUNS="$WORK/runs.json" EVENT="$1" \
    GITHUB_REPOSITORY=acttub/test GITHUB_REF_NAME=dev "$SCRIPT")
}

put README.md; put apps/web/src/old.ts
green="$(commit "지난 성공")"

runs "$green"
expect "" "$(ci schedule)" "밤: 아무것도 안 바뀜"

put apps/mobile/lib/a.ts
mobile="$(commit "앱 변경")"
expect "mobile" "$(ci schedule)" "밤: 앱 하나만 바뀜"
runs
expect "$ALL" "$(ci schedule)" "밤: 지난 성공 기록 없음"
expect "$ALL" "$(ci workflow_dispatch)" "손으로 시작"

# 마지막 성공 뒤의 커밋을 모두 본다. 앞 커밋의 앱 변경을 마지막 커밋이 가리지 않는다.
put deploy/home/deploy.sh
deploy="$(commit "배포 설정 변경")"
runs "$green"
expect "mobile monitoring restore smoke" "$(ci schedule)" "밤: 앱을 바꾼 밤이 떨어진 뒤 배포 설정이 바뀜"
runs "$mobile"
expect "monitoring restore smoke" "$(ci schedule)" "밤: 배포 설정만 바뀜"

# 옮긴 파일은 옛 경로도 센다. 앱 밖으로 옮겨도 그 앱에서 파일이 빠진 것이다.
mkdir -p "$DEV/docs"; git -C "$DEV" mv apps/web/src/old.ts docs/old.ts
commit "옮김" > /dev/null
runs "$deploy"
expect "web" "$(ci schedule)" "밤: 웹 파일을 docs 로 옮김"

# 견줄 커밋이나 실행 기록을 못 읽으면 건너뛰지 않고 실패한다.
runs 0123456789abcdef0123456789abcdef01234567
expect 스크립트실패 "$(ci schedule)" "밤: 지난 성공 커밋을 받을 수 없음"
rm "$WORK/runs.json"
expect 스크립트실패 "$(ci schedule)" "밤: 실행 기록을 읽지 못함"

if [ "$failures" -ne 0 ]; then
  printf '\n✗ %s 경우가 기대와 다르다\n' "$failures" >&2
  exit 1
fi
printf '\n✔ ci-changes.sh 범위 판정 테스트 통과\n'
