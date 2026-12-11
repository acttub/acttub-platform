#!/usr/bin/env bash
# dev 와 운영은 같은 동작으로 배포한다. 배포 워크플로가 환경 이름으로 값을 가르는 키(`KEY: ${{ … environment == 'dev' … }}`)는
# 바로 윗줄에 「# 환경마다 다른 값(만료 YYYY-MM-DD): <까닭>」이 있어야 한다. 기능을 dev 에서만 켜 두는 스위치가 그 꼴로 두 번
# 들어왔다(THREE_LAYERS_ENABLED 09-15, PRACTICE_REMINDER_ENABLED 10-21).
#   deploy/env-parity.sh [워크플로 파일]   (기본 .github/workflows/deploy.yml)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FILE="${1:-$ROOT/.github/workflows/deploy.yml}"
TODAY="${ENV_PARITY_TODAY:-$(date +%F)}"

awk -v today="$TODAY" -v file="${FILE#"$ROOT"/}" '
  /^[[:space:]]+[A-Z][A-Z0-9_]*:.*environment[[:space:]]*==/ {
    key = $1; sub(/:$/, "", key)
    if (match(previous, /# 환경마다 다른 값\(만료 [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]\): [^ ]/)) {
      expires = substr(previous, RSTART + length("# 환경마다 다른 값(만료 "), 10)
      if (expires < today) {
        printf "%s:%d: %s 의 환경마다 다른 값이 %s 에 만료됐다. dev·운영을 같게 맞추거나 까닭을 다시 보고 날짜를 미룬다.\n", file, NR, key, expires
        bad++
      }
    } else {
      printf "%s:%d: %s 가 환경마다 다른 값을 쓴다. dev·운영의 동작은 같게 둔다. 자원 설정처럼 동작이 아닌 값이면 바로 윗줄에 「# 환경마다 다른 값(만료 YYYY-MM-DD): 까닭」을 적는다.\n", file, NR, key
      bad++
    }
  }
  { previous = $0 }
  END { exit bad > 0 }
' "$FILE"
