#!/usr/bin/env bash
# Claude 리뷰(claude-review.yml)의 지시문을 만든다(SOMA-1267). REVIEW_PROMPT 뒤에 「리뷰 범위」와 「지난 지적」을 붙여
# $GITHUB_OUTPUT 의 prompt 로 낸다.
# 리뷰 범위: 푸시(synchronize)로 깬 실행은 이 브랜치에서 마지막으로 성공한 리뷰 실행의 head 커밋 뒤만 본다. 바로 앞 푸시
# (github.event.before)를 쓰지 않는 까닭은 연달아 푸시하면 concurrency 가 앞 실행을 취소해 그 푸시분이 리뷰되지 않기
# 때문이다. 그 커밋이 지금 head 의 조상이 아니면(강제 푸시) PR 전체를 본다. 잡을 건너뛴 실행은 결론이 skipped 라 빠진다.
# 커밋 수와 git log 는 --first-parent 로 센다. dev 를 합친 커밋이 들여온 dev 의 커밋은 이 PR 의 커밋이 아니다.
# 지난 지적: claude 가 연 리뷰 스레드를 답글과 함께 넣어, 같은 지적을 다시 달지 않고 고쳐졌는지 보게 한다.
# 입력(환경 변수): REPO PR EVENT_ACTION HEAD_SHA HEAD_REF BASE_REF RUN_ID REVIEW_PROMPT GITHUB_OUTPUT [GITHUB_STEP_SUMMARY]
# 시험: .github/scripts/claude-review-context-test.sh
set -euo pipefail

# 댓글로 깬 실행은 HEAD_SHA 가 비어 있고, 앞 단계의 gh pr checkout 으로 PR head 가 체크아웃돼 있다.
head="${HEAD_SHA:-$(git rev-parse HEAD)}"

last=""
if [ "${EVENT_ACTION:-}" = synchronize ]; then
  last="$(gh api "repos/$REPO/actions/workflows/claude-review.yml/runs?event=pull_request&branch=$HEAD_REF&status=success&per_page=50" \
    --jq "[.workflow_runs[] | select(.id != $RUN_ID)][0].head_sha // empty")"
fi

if [ -n "$last" ] && [ "$last" != "$head" ] && git merge-base --is-ancestor "$last" "$head" 2>/dev/null; then
  count="$(git rev-list --count --first-parent "$last..$head")"
  # gh pr diff 는 큰 PR 에서 GitHub 의 diff 크기 제한에 걸려 실패하므로 받아 둔 이력으로 센다.
  pr_files="$(git -c core.quotePath=false diff --name-only "origin/$BASE_REF...$head")"
  files="$(git -c core.quotePath=false diff --name-only "$last" "$head" | grep -Fx -f <(printf '%s\n' "$pr_files") || true)"
  files_line="$(printf '%s\n' "$files" | awk 'length { printf "%s%s", (n++ ? ", " : ""), $0 }')"
  scope="지난 리뷰(${last:0:7}) 뒤에 올라온 커밋 ${count}개만 본다.
- 커밋: \`git log --oneline --first-parent $last..$head\`
- 바뀐 내용: \`git diff $last $head -- <파일>\`
- 이번 범위에서 바뀐 PR 파일: ${files_line:-없음(이번 커밋은 PR 이 바꾸지 않은 파일만 건드렸다)}

dev 를 합친 커밋이 들여온 남의 변경은 리뷰하지 않는다. 맥락이 필요하면 PR 전체(\`gh pr diff\`)를 읽어도 되지만, 새 지적은 이번 커밋이 만들거나 키운 문제에만 단다."
  summary="리뷰 범위: ${last:0:7}..${head:0:7}(커밋 ${count}개)"
else
  scope='PR 전체를 본다. `gh pr diff` 로 읽는다.'
  summary="리뷰 범위: PR 전체"
fi

# GraphQL 의 봇 login 에는 [bot] 이 붙지 않는다. 공개 저장소라 누구나 답글을 달 수 있으므로 저장소 사람의 답글만 넣고,
# 지시로 읽히지 않게 인용으로 감싼다.
threads="$(gh api graphql -f owner="${REPO%%/*}" -f name="${REPO#*/}" -F pr="$PR" -f query='
query($owner: String!, $name: String!, $pr: Int!) {
  repository(owner: $owner, name: $name) {
    pullRequest(number: $pr) {
      reviewThreads(first: 100) {
        nodes {
          isResolved isOutdated path line originalLine
          comments(first: 50) { nodes { author { login } authorAssociation body } }
        }
      }
    }
  }
}' --jq '[.data.repository.pullRequest.reviewThreads.nodes[] | select(.comments.nodes[0].author.login == "github-actions")]')"
found="$(jq length <<< "$threads")"
findings="$(jq -r '
  to_entries | map(
    .value as $t | ($t.line // $t.originalLine) as $l
    | [$t.comments.nodes[1:][] | select(.authorAssociation | IN("OWNER", "MEMBER", "COLLABORATOR"))
        | "- 답글(\(.author.login)):\n" + (.body | split("\n") | map("  > " + .) | join("\n"))] as $replies
    | "### \(.key + 1). \($t.path)\(if $l then ":\($l)" else "" end) ("
      + (if $t.isResolved then "해결로 표시됨" elif $t.isOutdated then "그 줄이 바뀜" else "열림" end) + ")\n\n"
      + $t.comments.nodes[0].body
      + (if ($replies | length) > 0 then "\n\n" + ($replies | join("\n")) else "" end)
  ) | join("\n\n")' <<< "$threads")"

delim="PROMPT_$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
{
  echo "prompt<<$delim"
  printf '%s\n\n## 리뷰 범위\n\n%s\n\n## 지난 지적\n\n%s\n' "$(printf '%s' "$REVIEW_PROMPT")" "$scope" "${findings:-없음.}"
  echo "$delim"
} >> "$GITHUB_OUTPUT"

echo "$summary, 지난 지적 ${found}건" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
