#!/usr/bin/env bash
# block-pr-approve.sh 시험. 어느 디렉터리에서 실행해도 된다.
#   .claude/hooks/block-pr-approve-test.sh
# 명령마다 훅이 받는 JSON 을 만들어 넣고, 막아야 할 것은 끝 코드 2, 통과시킬 것은 0 인지 본다.
set -uo pipefail

HOOK="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/block-pr-approve.sh"
failures=0

# check <기대 끝 코드> <훅에 넣을 JSON>
check() {
  local want="$1" json="$2" code
  printf '%s' "$json" | bash "$HOOK" >/dev/null 2>&1
  code=$?
  if [ "$code" != "$want" ]; then
    echo "실패: 끝 코드 $code, 기대 $want — $json"
    failures=$((failures + 1))
  fi
}
# claude <기대> <명령>: Claude Code 모양(tool_input.command 가 글자)
claude() { check "$1" "$(jq -cn --arg c "$2" '{tool_name:"Bash",tool_input:{command:$c}}')"; }

# 막는다
claude 2 'gh pr review 12 --approve'
claude 2 'gh pr review --approve 12 -b "좋아요"'
claude 2 'gh pr review 12 --approve=true'
claude 2 'gh pr review 12 -a'
claude 2 'gh pr review 12 -ab "좋아요"'
claude 2 'cd /tmp && gh  pr  review 12 --approve'
claude 2 'gh api repos/acttub/acttub-platform/pulls/1/reviews -f event=APPROVE'
claude 2 "gh api graphql -f query='mutation { submitPullRequestReview(input: {pullRequestReviewId: \"x\", event: APPROVE}) { clientMutationId } }'"
claude 2 'curl -X POST -H "Authorization: Bearer $T" https://api.github.com/repos/o/r/pulls/1/reviews -d '"'"'{"event":"APPROVE"}'"'"''
# Codex 모양(command 가 배열)
check 2 '{"tool_name":"shell","tool_input":{"command":["bash","-lc","gh pr review 1 --approve"]}}'

# 통과시킨다
claude 0 'gh pr review 12 --comment -b "여기 확인 필요"'
claude 0 'gh pr review 12 -c -b "의견"'
claude 0 'gh pr review 12 --request-changes -b "고쳐 주세요"'
claude 0 'gh pr review 12 -r -b "고쳐 주세요"'
claude 0 'gh pr view 12 --json reviews'
claude 0 'gh pr merge 12 --squash'
claude 0 'gh api repos/acttub/acttub-platform/pulls/1/reviews'
claude 0 'grep -rn APPROVE apps/api/src'
check 0 '{"tool_name":"Bash","tool_input":{}}'

# jq 가 없는 기기: 훅은 입력 JSON 글자 전체를 본다. jq 자리에 실패하는 가짜를 둬 같은 경우를 다시 돌린다.
NOJQ="$(mktemp -d "${TMPDIR:-/tmp}/block-pr-approve-test.XXXXXX")"
trap 'rm -rf "$NOJQ"' EXIT
printf '#!/bin/sh\nexit 127\n' > "$NOJQ/jq"; chmod +x "$NOJQ/jq"
raw() { printf '%s' "$2" | PATH="$NOJQ:$PATH" bash "$HOOK" >/dev/null 2>&1; local code=$?
  if [ "$code" != "$1" ]; then echo "실패(jq 없음): 끝 코드 $code, 기대 $1 — $2"; failures=$((failures + 1)); fi; }
raw 2 '{"tool_input":{"command":"gh pr review 12 --approve"}}'
raw 2 '{"tool_input":{"command":"gh pr review 12 -a"}}'
raw 2 '{"tool_input":{"command":["bash","-lc","gh pr review 1 -a"]}}'
raw 2 '{"tool_input":{"command":"gh api repos/o/r/pulls/1/reviews -f event=APPROVE"}}'
raw 0 '{"tool_input":{"command":"gh pr review 12 --comment -b \"ok\""}}'
raw 0 '{"tool_input":{"command":"gh pr review 12 --request-changes"}}'

if [ "$failures" -gt 0 ]; then
  echo "block-pr-approve 시험 $failures 건 실패"
  exit 1
fi
echo "block-pr-approve 시험 통과"
