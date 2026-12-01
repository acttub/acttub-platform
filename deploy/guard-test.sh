#!/usr/bin/env bash
# 실제 workflow guard 의 입력·종료 상태를 검증한다. 서버나 레지스트리에 접속하지 않는다.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
run_guard() {
  env GITHUB_OUTPUT="$WORK/output" GITHUB_EVENT_NAME=workflow_dispatch \
    GITHUB_REF=refs/heads/main GITHUB_SHA=0123456789abcdef0123456789abcdef01234567 \
    GITHUB_REPOSITORY=Acttub/Acttub-Platform INPUT_ENV=prod \
    INPUT_REBUILD=false GITHUB_RUN_ID=123 GITHUB_RUN_ATTEMPT=1 \
    "$@" "$ROOT/deploy/guard.sh" > "$WORK/log" 2>&1
}
check_success() {
  : > "$WORK/output"
  run_guard "$@" || { cat "$WORK/log"; exit 1; }
}
check_failure() {
  : > "$WORK/output"
  if run_guard "$@"; then echo "guard 가 잘못된 입력을 허용했다: $*"; exit 1; fi
}
check_success GITHUB_EVENT_NAME=push INPUT_ENV=
grep -qx 'environment=prod' "$WORK/output"
grep -qx 'web_image=ghcr.io/acttub/acttub-platform/web:prod-0123456789abcdef0123456789abcdef01234567' "$WORK/output"
# 채점 서비스 태그는 커밋이 아니라 apps/pron 트리다 — GITHUB_SHA 가 달라도 같다.
grep -qx "pron_image=ghcr.io/acttub/acttub-platform/pron:$(git -C "$ROOT" rev-parse HEAD:apps/pron)" "$WORK/output"
check_success GITHUB_EVENT_NAME=push GITHUB_REF=refs/heads/dev INPUT_ENV=
grep -qx 'environment=dev' "$WORK/output"
check_success INPUT_ENV=dev GITHUB_REF=refs/heads/feat/SOMA-489
check_failure GITHUB_REF=refs/heads/dev
check_failure GITHUB_REF=refs/tags/main
check_failure INPUT_ENV=staging
check_success INPUT_REBUILD=true
grep -qx 'web_image=ghcr.io/acttub/acttub-platform/web:prod-0123456789abcdef0123456789abcdef01234567' "$WORK/output"
echo '✔ workflow guard: main/ref·환경 검증 통과'

# env-parity.sh: 환경마다 다른 값은 윗줄의 까닭·만료일이 있어야 통과한다.
"$ROOT/deploy/env-parity.sh" > /dev/null
parity() {
  printf '      %s\n' "$@" > "$WORK/deploy.yml"
  ENV_PARITY_TODAY=2026-12-01 "$ROOT/deploy/env-parity.sh" "$WORK/deploy.yml" > "$WORK/log" 2>&1
}
if parity "X_ENABLED: \${{ needs.guard.outputs.environment == 'dev' && 'true' || 'false' }}"; then
  echo "env-parity 가 까닭 없는 환경별 값을 허용했다"; exit 1
fi
parity "# 환경마다 다른 값(만료 2026-12-01): 시험" "X: \${{ needs.guard.outputs.environment == 'dev' && '1' || '2' }}" \
  || { cat "$WORK/log"; exit 1; }
if parity "# 환경마다 다른 값(만료 2026-11-30): 시험" "X: \${{ needs.guard.outputs.environment == 'dev' && '1' || '2' }}"; then
  echo "env-parity 가 만료된 예외를 허용했다"; exit 1
fi
parity "if: \${{ needs.guard.outputs.environment == 'prod' }}" || { cat "$WORK/log"; exit 1; }
echo '✔ env-parity: 환경마다 다른 값 검사 통과'
