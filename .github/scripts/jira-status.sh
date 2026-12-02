#!/usr/bin/env bash
# 브랜치와 PR 이벤트에 맞춰 Jira SOMA 이슈의 상태를 옮긴다(SOMA-1213). .github/workflows/jira-status.yml 이 부른다.
# Atlassian 자동화 흐름 대신 여기서 옮겨 Free 플랜의 자동화 한도(월 200단계)를 쓰지 않는다.
#   브랜치 생성          → 해야 할 일인 이슈만 진행 중으로
#   PR 열기(초안 아님)    → 완료도 검토 중도 아닌 이슈를 검토 중으로
#   PR 머지              → 완료가 아닌 이슈를 완료로
# 앞선 상태의 이슈를 뒤로 돌리지 않는다. 키는 브랜치 생성에서는 브랜치 이름에서, PR 에서는 제목에서만 찾는다.
# 그래서 역병합 PR 처럼 제목에 키가 없는 PR 은 브랜치 이름에 키가 있어도 건드리지 않는다.
# 입력(env): EVENT ACTION REF TITLE DRAFT MERGED JIRA_BASE_URL JIRA_EMAIL JIRA_API_TOKEN
# 테스트: .github/scripts/jira-status-test.sh
set -euo pipefail

case "${EVENT:-}:${ACTION:-}" in
  create:*)
    target="진행 중"; text="${REF:-}" ;;
  pull_request:opened|pull_request:reopened|pull_request:ready_for_review)
    if [ "${DRAFT:-false}" = true ]; then echo "초안 PR이라 건너뜁니다."; exit 0; fi
    target="검토 중"; text="${TITLE:-}" ;;
  pull_request:closed)
    if [ "${MERGED:-false}" != true ]; then echo "머지 없이 닫힌 PR이라 건너뜁니다."; exit 0; fi
    target="완료"; text="${TITLE:-}" ;;
  *)
    echo "다루지 않는 이벤트(${EVENT:-}:${ACTION:-})라 건너뜁니다."; exit 0 ;;
esac

keys="$(printf '%s\n' "$text" | grep -oE 'SOMA-[0-9]+' | sort -u || true)"
if [ -z "$keys" ]; then
  echo "SOMA 키가 없어 건너뜁니다: $text"
  exit 0
fi

# 포크나 dependabot PR 에는 저장소 Secrets 가 오지 않는다. 그때는 실패시키지 않고 알리기만 한다.
if [ -z "${JIRA_EMAIL:-}" ] || [ -z "${JIRA_API_TOKEN:-}" ]; then
  echo "::warning::JIRA_EMAIL 이나 JIRA_API_TOKEN 이 없어 Jira 상태를 옮기지 않습니다."
  exit 0
fi

base="${JIRA_BASE_URL:-https://hiws99.atlassian.net}"
nl=$'\n'

# call <method> <path> [body] — 응답 본문을 $body, HTTP 코드를 $code 에 둔다.
call() {
  local out
  if [ $# -ge 3 ]; then
    out="$(curl -sS -X "$1" -u "$JIRA_EMAIL:$JIRA_API_TOKEN" -H 'Accept: application/json' \
      -H 'Content-Type: application/json' -d "$3" -w '\n%{http_code}' "$base$2")"
  else
    out="$(curl -sS -X "$1" -u "$JIRA_EMAIL:$JIRA_API_TOKEN" -H 'Accept: application/json' \
      -w '\n%{http_code}' "$base$2")"
  fi
  code="${out##*"$nl"}"
  body="${out%"$nl"*}"
}

failed=0
for key in $keys; do
  call GET "/rest/api/3/issue/$key?fields=status"
  case "$code" in
    200) ;;
    404) echo "::warning::$key 이슈를 찾지 못했습니다."; continue ;;
    *) echo "::error::$key 조회 실패(HTTP $code)"; failed=1; continue ;;
  esac
  status="$(printf '%s' "$body" | jq -r '.fields.status.name')"
  category="$(printf '%s' "$body" | jq -r '.fields.status.statusCategory.key')"

  skip=""
  case "$target" in
    "진행 중") [ "$category" = new ] || skip="해야 할 일이 아님" ;;
    "검토 중") if [ "$category" = done ] || [ "$status" = "검토 중" ]; then skip="이미 검토 중이거나 완료"; fi ;;
    "완료") [ "$category" != done ] || skip="이미 완료" ;;
  esac
  if [ -n "$skip" ]; then
    echo "$key: $status 그대로 둡니다($skip)."
    continue
  fi

  call GET "/rest/api/3/issue/$key/transitions"
  if [ "$code" != 200 ]; then echo "::error::$key 전환 목록 조회 실패(HTTP $code)"; failed=1; continue; fi
  id="$(printf '%s' "$body" | jq -r --arg t "$target" '[.transitions[] | select(.to.name == $t) | .id][0] // empty')"
  if [ -z "$id" ]; then echo "::warning::$key 에서 $target 로 가는 전환이 없습니다."; continue; fi

  call POST "/rest/api/3/issue/$key/transitions" "{\"transition\":{\"id\":\"$id\"}}"
  if [ "$code" = 204 ]; then
    echo "$key: $status → $target"
  else
    echo "::error::$key 를 $target 로 옮기지 못했습니다(HTTP $code)"; failed=1
  fi
done
exit "$failed"
