#!/usr/bin/env bash
# 운영에 올릴 커밋이 승인과 전체 검사를 거쳤는지 본다. 비공개 저장소의 무료 요금제에서는 GitHub 이 승인·검사 없는 병합을 막지
# 않으므로 deploy.yml 의 guard 가 운영 배포 앞에서 부른다. 셋 중 하나라도 없으면 무엇이 없는지 적고 멈춘다.
#   ① 이 커밋이 main 에 합친 PR 의 병합 커밋이다
#   ② 저장소에 쓸 수 있는 사람 가운데 작성자가 아닌 사람이 PR 의 마지막 커밋을 승인했다
#   ③ PR 의 마지막 커밋이나 이 커밋에서 ci.yml 의 전체 검사가 성공했다
#
#   env: GH_TOKEN(contents·pull-requests·actions 읽기), GITHUB_REPOSITORY, GITHUB_SHA
#
# ci.yml 은 dev 로 가는 PR 과 밤 검사에서 일부만 돌 수 있다. 그래서 손으로 돌린 것과 main 으로 가는 PR 에서 돈 것만 전체 검사로 센다.
# 실행 기록은 합쳐진 PR 의 base 를 남기지 않아서, 같은 커밋으로 연 다른 PR 과 base 를 바꾼 때를 보고 가른다. main 커밋에는 역병합
# PR(main → dev)의 일부 검사도 붙으므로 그 커밋에서는 손으로 돌린 것만 센다.
set -euo pipefail
fail() { echo "::error::운영 배포를 멈춘다 — $*" >&2; exit 1; }
RETRY_SECONDS="${RELEASE_GATE_RETRY_SECONDS:-10}"
owner="${GITHUB_REPOSITORY%%/*}"

# shellcheck disable=SC2016 # $ 는 GraphQL 변수다.
QUERY='query($owner: String!, $name: String!, $sha: GitObjectID!) {
  repository(owner: $owner, name: $name) { object(oid: $sha) { ... on Commit {
    associatedPullRequests(first: 100) { nodes {
      number merged baseRefName headRefName headRefOid author { login } mergeCommit { oid }
      latestOpinionatedReviews(first: 100, writersOnly: true) { nodes { state author { __typename login } commit { oid } } }
      timelineItems(last: 1, itemTypes: [BASE_REF_CHANGED_EVENT]) { nodes { ... on BaseRefChangedEvent { createdAt } } }
    } }
  } } }
}'
find_pr() {
  gh api graphql -f query="$QUERY" -f owner="$owner" -f name="${GITHUB_REPOSITORY#*/}" -f sha="$GITHUB_SHA" \
    | jq -c --arg sha "$GITHUB_SHA" '[.data.repository.object.associatedPullRequests.nodes[]?
        | select(.merged and .baseRefName == "main" and .mergeCommit.oid == $sha)][0] // empty'
}

# 병합 직후에는 커밋과 PR 의 연결이 늦게 보일 수 있어 다시 묻는다.
pr=""
for try in 1 2 3; do
  pr="$(find_pr)" || fail "GitHub 에 PR 을 묻지 못했다. 이 배포를 다시 실행한다"
  [ -z "$pr" ] && [ "$try" -lt 3 ] || break
  sleep "$RETRY_SECONDS"
done
[ -n "$pr" ] || fail "${GITHUB_SHA:0:7} 은 main 에 합친 PR 의 병합 커밋이 아니다. main 에는 PR 로만 올린다"
get() { jq -r "$1" <<< "$pr"; }
number="$(get .number)" head="$(get .headRefOid)" branch="$(get .headRefName)"

approved="$(get '.author.login as $author | [.latestOpinionatedReviews.nodes[]
  | select(.state == "APPROVED" and .author.__typename == "User" and .author.login != $author)]
  | map({login: .author.login, oid: .commit.oid})')"
[ "$approved" != "[]" ] || fail "PR #$number 에 작성자가 아닌 사람의 승인이 없다"
approver="$(jq -r --arg head "$head" '[.[] | select(.oid == $head).login][0] // empty' <<< "$approved")"
[ -n "$approver" ] || fail "PR #$number 의 마지막 커밋 ${head:0:7} 을 승인한 사람이 없다. 승인은 그 앞 커밋에 있다"

runs_of() { gh api -X GET "repos/$GITHUB_REPOSITORY/actions/workflows/ci.yml/runs" -f head_sha="$1" -F per_page=100; }
siblings="$(gh api -X GET "repos/$GITHUB_REPOSITORY/pulls" -f state=all -f head="$owner:$branch" -F per_page=100)" \
  && head_runs="$(runs_of "$head")" && merge_runs="$(runs_of "$GITHUB_SHA")" \
  || fail "GitHub 에 CI 기록을 묻지 못했다. 이 배포를 다시 실행한다"
# 같은 커밋을 main 아닌 곳으로 보내는 PR 이 열린 뒤의 실행은 어느 PR 의 것인지 알 수 없다.
until="$(jq -r --arg head "$head" '[.[] | select(.base.ref != "main" and .head.sha == $head).created_at] | min // "9999"' <<< "$siblings")"
since="$(get '.timelineItems.nodes[0].createdAt // ""')"
run="$(jq -nc --argjson head "$head_runs" --argjson merge "$merge_runs" --arg branch "$branch" --arg since "$since" --arg until "$until" '
  [ ($head.workflow_runs[] | select(.event == "workflow_dispatch" or
      (.event == "pull_request" and .head_branch == $branch and .created_at > $since and .created_at < $until))),
    ($merge.workflow_runs[] | select(.event == "workflow_dispatch")) ]
  | max_by(.created_at) // empty | {status, conclusion, html_url}')"
how="gh workflow run ci.yml --ref main 이 성공한 뒤 이 배포를 다시 실행한다"
[ -n "$run" ] || fail "PR #$number 에 전체 검사 기록이 없다. $how"
url="$(jq -r .html_url <<< "$run")"
case "$(jq -r '"\(.status)/\(.conclusion)"' <<< "$run")" in
  completed/success) ;;
  completed/*) fail "PR #$number 의 마지막 전체 검사가 성공하지 못했다($url). 고치거나, $how" ;;
  *) fail "PR #$number 의 전체 검사가 아직 끝나지 않았다($url). 끝난 뒤 이 배포를 다시 실행한다" ;;
esac
echo "✔ 운영 배포 조건 — PR #$number, 승인 $approver, 전체 검사 $url"
