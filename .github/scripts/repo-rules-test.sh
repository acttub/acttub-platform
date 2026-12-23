#!/usr/bin/env bash
# repo-rules.py 테스트. 어느 디렉터리에서 실행해도 된다.
#   .github/scripts/repo-rules-test.sh
# 경우마다 임시 git 저장소에 파일을 두고 스크립트를 돌려, 끝 코드와 찍은 줄의 앞부분을 기대와 맞춘다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/repo-rules.py"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/repo-rules-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
failures=0

# check <기대: 통과|찍힐 줄의 앞부분> <설명> <만들 파일...>
# 파일 자리에 "경로:줄수" 를 주면 그만큼 줄을 채우고, "경로=글" 을 주면 그 글을 쓴다.
# 기본 저장소에는 지금 저장소와 같은 허용 파일이 있다.
check() {
  local want="$1" name="$2" repo out code f
  shift 2
  repo="$(mktemp -d "$WORK/repo.XXXXXX")"
  git -C "$repo" init -q
  mkdir -p "$repo/apps/mobile" "$repo/docs/specs/a" "$repo/docs/deploy" "$repo/docs/agents"
  touch "$repo/pnpm-lock.yaml" "$repo/apps/mobile/package-lock.json" "$repo/CLAUDE.md" \
    "$repo/docs/PRD.md" "$repo/docs/ARCHITECTURE.md" "$repo/docs/ADR.md" "$repo/docs/BRANCHING-STRATEGY.md" \
    "$repo/docs/specs/a/b.md" "$repo/docs/deploy/c.md" "$repo/docs/agents/d.md"
  for f in "$@"; do
    case "$f" in
      *=*) mkdir -p "$(dirname "$repo/${f%%=*}")"; printf '%s\n' "${f#*=}" > "$repo/${f%%=*}" ;;
      *:*) mkdir -p "$(dirname "$repo/${f%%:*}")"; seq "${f##*:}" > "$repo/${f%%:*}" ;;
      *) mkdir -p "$(dirname "$repo/$f")"; touch "$repo/$f" ;;
    esac
  done
  # 반은 추적하고 반은 새 파일로 둔다. 둘 다 봐야 한다.
  git -C "$repo" add pnpm-lock.yaml docs/PRD.md
  code=0
  out="$(cd "$repo/docs" && python3 "$SCRIPT" 2>/dev/null)" || code=$?
  if [ "$want" = 통과 ]; then
    if [ "$code" = 0 ]; then printf 'ok    %s\n' "$name"; return; fi
  elif [ "$code" = 1 ] && grep -qF -- "$want" <<< "$out"; then
    printf 'ok    %s\n' "$name"; return
  fi
  printf 'FAIL  %s\n      기대 [%s] 실제 끝 코드 %s, 출력 [%s]\n' "$name" "$want" "$code" "$out"
  failures=$((failures + 1))
}

check 통과 "허용한 잠금 파일·docs 자리·200줄" CLAUDE.md:200
check 통과 "gitignore 한 잠금 파일은 보지 않는다" ".gitignore=node_modules/" node_modules/x/package-lock.json
check "apps/web/package-lock.json: 둘 수 없는 잠금 파일" "앱에 npm 잠금 파일" apps/web/package-lock.json
check "yarn.lock: 둘 수 없는 잠금 파일" "루트에 yarn 잠금 파일" yarn.lock
check "apps/ops/pnpm-lock.yaml: 둘 수 없는 잠금 파일" "앱에 따로 pnpm 잠금 파일" apps/ops/pnpm-lock.yaml
check "docs/PLAN.md: docs/ 바로 아래에는" "docs 최상위에 새 문서" docs/PLAN.md
check "docs/archive/old.md: docs/archive/ 는 정해진 폴더가 아니다" "docs 에 새 폴더" docs/archive/old.md
check "CLAUDE.md: 201줄이다" "루트 CLAUDE.md 가 200줄을 넘는다" CLAUDE.md:201
check "apps/web/CLAUDE.md: \`next dev\` 가 붙인" "앱 지침에 next dev 덩어리" "apps/web/CLAUDE.md=<!-- BEGIN:nextjs-agent-rules -->"
check "AGENTS.md: \`next dev\` 가 붙인" "피드백 덩어리도 막는다" "AGENTS.md=<!-- BEGIN:nextjs-agent-feedback -->"
check 통과 "지침 문서가 아닌 파일은 보지 않는다" "apps/web/README.md=<!-- BEGIN:nextjs-agent-rules -->"

if [ "$failures" -ne 0 ]; then
  printf '\n✗ %s 경우가 기대와 다르다\n' "$failures" >&2
  exit 1
fi
printf '\n✔ repo-rules.py 테스트 통과\n'
