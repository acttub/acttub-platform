#!/usr/bin/env bash
# PreToolUse 훅(SOMA-1244). 에이전트는 사람의 gh 로그인으로 움직여서, 에이전트가 PR 을 승인하면 GitHub 에는 그 사람이
# 승인한 것으로 남는다. 머지에 사람 승인을 요구하는 규칙이 뜻을 잃지 않게, 에이전트의 승인 명령을 실행 전에 거절한다.
# 의견 댓글(--comment)·변경 요청(--request-changes)은 막지 않는다. 사람은 GitHub 화면이나 자기 터미널에서 승인한다.
# 끝 코드 2 는 호출을 막고 stderr 를 에이전트에게 보인다. 시험: .claude/hooks/block-pr-approve-test.sh
input=$(cat)
# Claude 는 tool_input.command 가 글자, Codex 는 배열일 수 있다. jq 가 없으면 입력 전체를 본다.
cmd=$(printf '%s' "$input" | jq -r '(.tool_input.command // .tool_input.cmd // empty) | if type=="array" then join(" ") else . end' 2>/dev/null) || cmd=$input
[ -n "$cmd" ] || cmd=$input

block() {
  echo "PR 승인은 사람이 한다(SOMA-1244). 에이전트가 승인하면 사람 이름으로 승인이 남는다. 리뷰 의견은 --comment 로 남기고, 승인이 필요하면 사용자에게 PR 링크를 주고 GitHub 화면에서 승인하게 한다." >&2
  exit 2
}

# gh pr review 의 승인 플래그: --approve, -a, 붙여 쓴 짧은 플래그(-ab "…"). jq 가 없어 JSON 글자를 그대로 볼 때는
# 플래그 뒤에 따옴표·괄호가 붙으므로 영숫자·하이픈이 아닌 글자를 끝으로 본다.
if printf '%s' "$cmd" | grep -Eq 'gh[[:space:]]+pr[[:space:]]+review([[:space:]]|$)'; then
  review=$(printf '%s' "$cmd" | grep -Eo 'gh[[:space:]]+pr[[:space:]]+review.*')
  if printf '%s' "$review" | grep -Eq '(^|[[:space:]"])(--approve([^[:alnum:]-]|$)|-[bcrF]*a[bcrF]*([^[:alnum:]-]|$))'; then
    block
  fi
fi
# REST(POST …/reviews, event=APPROVE)·GraphQL(addPullRequestReview·submitPullRequestReview, event: APPROVE)을 gh api·curl 로 부르기.
if printf '%s' "$cmd" | grep -Eq '(gh[[:space:]]+api|curl)([[:space:]]|$)' && printf '%s' "$cmd" | grep -q 'APPROVE'; then
  block
fi
exit 0
