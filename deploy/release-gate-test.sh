#!/usr/bin/env bash
# 배포 앞의 두 확인(require-vars.sh, release-gate.sh)을 잘못된 입력으로 반증한다. GitHub 에 접속하지 않는다. guard-test.sh 가 부른다.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# require-vars.sh: 빠진 변수를 모두 저장소 변수 이름으로 적고 멈춘다.
vars_ok=(HOME_PUBLIC_URL=https://a.example NEXT_PUBLIC_SITE_URL=https://a.example SENTRY_DSN_WEB=d OPS_HOST=o OPS_ADS_HOSTS=a)
require_vars() { env -i PATH="$PATH" "$@" "$ROOT/deploy/require-vars.sh" > "$WORK/log" 2>&1; }
require_vars VAR_PREFIX=DEV "${vars_ok[@]}" || { cat "$WORK/log"; exit 1; }
require_vars VAR_PREFIX=PROD "${vars_ok[@]}" POSTHOG_KEY_WEB=p || { cat "$WORK/log"; exit 1; }
if require_vars VAR_PREFIX=PROD "${vars_ok[@]}"; then echo "require-vars 가 운영의 빠진 PostHog 키를 허용했다"; exit 1; fi
grep -q '저장소 변수가 없다: PROD_POSTHOG_KEY_WEB ' "$WORK/log"
if require_vars VAR_PREFIX=DEV; then echo "require-vars 가 빈 변수를 허용했다"; exit 1; fi
grep -q '없다: DEV_HOME_PUBLIC_URL DEV_NEXT_PUBLIC_SITE_URL DEV_SENTRY_DSN_WEB DEV_OPS_HOST DEV_OPS_ADS_HOSTS ' "$WORK/log"
if require_vars VAR_PREFIX=DEV "${vars_ok[@]}" HOME_PUBLIC_URL=http://a.example; then echo "require-vars 가 https 가 아닌 주소를 허용했다"; exit 1; fi
# 워크플로는 저장소 변수를 DEV_·PROD_ 이름으로만 읽는다. vars.이름 은 어느 환경에도 없는 변수라 조용히 빈 값이 된다.
if grep -nE 'vars\.[A-Z_]' "$ROOT/.github/workflows/deploy.yml"; then
  echo "deploy.yml 은 저장소 변수를 vars[format('{0}_이름', …var_prefix)] 로 읽는다"; exit 1
fi
echo '✔ require-vars: 빠진 저장소 변수의 이름을 적고 멈춘다'

# release-gate.sh: 가짜 gh 가 아래 파일을 답한다. 기본은 제대로 된 릴리스이고, 사례마다 한 곳만 바꾼다.
mkdir -p "$WORK/gate" "$WORK/bin"
cat > "$WORK/bin/gh" <<'MOCK'
#!/usr/bin/env bash
case "$*" in
  *graphql*)
    case "$*" in *"sha=$BELOW_OID"*) cat "$GATE/below-pr.json"; exit ;; esac
    n=$(( $(cat "$GATE/asked" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$GATE/asked"
    [ "$n" -gt "${TEST_PR_LAG:-0}" ] || { echo '{"data":{"repository":{"object":{"associatedPullRequests":{"nodes":[]}}}}}'; exit; }
    cat "$GATE/pr.json" ;;
  *deploy.yml*) cat "$GATE/deployed.json" ;;
  *"/jobs "*) cat "$GATE/jobs.json" ;;
  *"/pulls "*) cat "$GATE/siblings.json" ;;
  *"head_sha=$HEAD_OID "*) cat "$GATE/head-runs.json" ;;
  *"head_sha=$GITHUB_SHA "*) cat "$GATE/merge-runs.json" ;;
  *"head_sha=$BELOW_OID "*) echo '{"workflow_runs":[]}' ;;
  *) echo "모르는 호출: $*" >&2; exit 2 ;;
esac
[ "${TEST_GH_FAILURE:-}" != true ]
MOCK
chmod +x "$WORK/bin/gh"
# 이번 병합(MERGE) 바로 앞의 병합(BELOW), 그 앞의 커밋(BASE)
export GATE="$WORK/gate" HEAD_OID=1111111111111111111111111111111111111111 BELOW_OID=5555555555555555555555555555555555555555
BASE_OID=6666666666666666666666666666666666666666
MERGE_OID=2222222222222222222222222222222222222222
# run <event> <head_branch> <status> <conclusion> <created_at>
run() { jq -nc --arg e "$1" --arg b "$2" --arg s "$3" --arg c "$4" --arg t "$5" \
  '{event: $e, head_branch: $b, status: $s, conclusion: (if $c == "" then null else $c end), created_at: $t, id: 1, html_url: ("https://ci.example/" + $t)}'; }
runs() { jq -sc '{workflow_runs: .}' <<< "$*"; }
approval() { jq -nc --arg l "$1" --arg o "$2" --arg t "${3:-User}" --arg s "${4:-APPROVED}" \
  '{state: $s, author: {__typename: $t, login: $l}, commit: {oid: $o}}'; }
# pull_request <head 브랜치> <jq 수정>
pull_request() {
  jq -nc --arg head "$HEAD_OID" --arg merge "$MERGE_OID" --arg branch "$1" --argjson review "$(approval reviewer "$HEAD_OID")" \
    '{number: 7, merged: true, baseRefName: "main", headRefName: $branch, headRefOid: $head, author: {login: "author"},
      mergeCommit: {oid: $merge}, latestOpinionatedReviews: {nodes: [$review]}, timelineItems: {nodes: []}}' \
    | jq -c "$2" | jq -c '{data: {repository: {object: {parents: {nodes: [{oid: "'"$BELOW_OID"'"}]}, associatedPullRequests: {nodes: [
        {number: 9, merged: false, baseRefName: "dev", mergeCommit: null}, .]}}}}}' > "$GATE/pr.json"
}
release() {
  pull_request "${1:-dev}" .
  echo '[]' > "$GATE/siblings.json"
  runs "$(run pull_request "${1:-dev}" completed success 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"
  runs > "$GATE/merge-runs.json"
  echo '{"jobs": [{"name": "web", "conclusion": "failure"}, {"name": "sonar (SonarQube Cloud)", "conclusion": "failure"}]}' > "$GATE/jobs.json"
  deployed "$BELOW_OID"
}
deployed() { jq -nc '{workflow_runs: [$ARGS.positional[] | {head_sha: .}]}' --args "$@" > "$GATE/deployed.json"; }
# stacked <jq 수정> — 바로 앞 병합(PR #6)은 아직 운영에 나가지 않았고, 그 앞 커밋이 나갔다.
stacked() {
  deployed "$BASE_OID"
  jq -c --arg below "$BELOW_OID" --arg base "$BASE_OID" '.data.repository.object |= (.parents.nodes[0].oid = $base
    | .associatedPullRequests.nodes[1] |= (.number = 6 | .mergeCommit.oid = $below))' "$GATE/pr.json" \
    | jq -c "$1" > "$GATE/below-pr.json"
}
gate() {
  rm -f "$GATE/asked"
  env PATH="$WORK/bin:$PATH" GITHUB_REPOSITORY=o/r GITHUB_SHA="$MERGE_OID" RELEASE_GATE_RETRY_SECONDS=0 "$@" \
    "$ROOT/deploy/release-gate.sh" > "$WORK/log" 2>&1
}
passes() { local name="$1"; shift; gate "$@" || { cat "$WORK/log"; echo "release-gate 가 막았다: $name"; exit 1; }; echo "  통과  $name"; }
blocks() {
  local name="$1" why="$2"; shift 2
  if gate "$@"; then echo "release-gate 가 허용했다: $name"; exit 1; fi
  grep -q "$why" "$WORK/log" || { cat "$WORK/log"; echo "release-gate 의 이유가 다르다: $name"; exit 1; }
  echo "  막음  $name — $(sed 's/^::error::운영 배포를 멈춘다 — //' "$WORK/log")"
}

release; passes '승인과 전체 검사가 있는 릴리스(dev → main)'
release hotfix/SOMA-1-x; passes 'main 에서 시작한 hotfix'
release; passes '병합 직후 PR 연결이 늦게 보이는 릴리스' TEST_PR_LAG=2
release; runs "$(run workflow_dispatch dev completed success 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"
passes '손으로 돌린 전체 검사'
release; runs > "$GATE/head-runs.json"; runs "$(run workflow_dispatch main completed success 2027-01-03T00:00:00Z)" > "$GATE/merge-runs.json"
passes '병합한 뒤 main 에서 돌린 전체 검사'
release; runs "$(run pull_request dev completed failure 2027-01-02T00:00:00Z)" "$(run workflow_dispatch dev completed success 2027-01-02T01:00:00Z)" > "$GATE/head-runs.json"
passes '떨어진 뒤 다시 돌려 성공한 전체 검사'

release; runs "$(run pull_request dev completed failure 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"
echo '{"jobs": [{"name": "web", "conclusion": "success"}, {"name": "sonar (SonarQube Cloud)", "conclusion": "failure"}]}' > "$GATE/jobs.json"
passes 'Sonar 만 떨어진 전체 검사'
release; stacked .; passes '앞 병합도 승인과 전체 검사가 있는 릴리스'
release; deployed "$MERGE_OID"; passes '이미 나간 커밋을 다시 배포'
release; jq -c '.workflow_runs[0] as $r | .workflow_runs = [range(100) | $r + {pad: ("x" * 20000)}]' "$GATE/head-runs.json" > "$GATE/big.json"; mv "$GATE/big.json" "$GATE/head-runs.json"
passes 'CI 기록이 2MB 쌓인 커밋'

release; stacked '.data.repository.object.associatedPullRequests.nodes[1].latestOpinionatedReviews.nodes = []'
blocks '막힌 병합 위에 합친 승인된 PR' 'PR #6 에 작성자가 아닌 사람의 승인이 없다'
release; stacked '.data.repository.object.associatedPullRequests.nodes = []'; blocks '바로 올린 커밋 위에 합친 승인된 PR' '5555555 은 main 에 합친'
release; pull_request dev '.mergeCommit.oid = "3333333333333333333333333333333333333333"'
blocks 'main 에 바로 올린 커밋' '병합 커밋이 아니다'
release; pull_request dev '.latestOpinionatedReviews.nodes = []'; blocks '승인 없음' '사람의 승인이 없다'
release; pull_request author-branch ".latestOpinionatedReviews.nodes = [$(approval author "$HEAD_OID")]"; blocks '작성자 본인 승인' '사람의 승인이 없다'
release; pull_request dev ".latestOpinionatedReviews.nodes = [$(approval claude "$HEAD_OID" Bot)]"; blocks '봇의 승인' '사람의 승인이 없다'
release; pull_request dev ".latestOpinionatedReviews.nodes = [$(approval reviewer "$HEAD_OID" User DISMISSED)]"; blocks '취소된 승인' '사람의 승인이 없다'
release; pull_request dev ".latestOpinionatedReviews.nodes = [$(approval reviewer 4444444444444444444444444444444444444444)]"
blocks '마지막 커밋 승인 아님' '승인한 사람이 없다'
release; runs > "$GATE/head-runs.json"; blocks '전체 검사 없음' '전체 검사 기록이 없다'
release; runs "$(run pull_request dev completed failure 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"; blocks '전체 검사 실패' '떨어졌다: web, sonar'
release; runs "$(run workflow_dispatch dev completed success 2027-01-02T00:00:00Z)" "$(run workflow_dispatch dev completed failure 2027-01-02T01:00:00Z)" > "$GATE/head-runs.json"
blocks '성공한 뒤 다시 돌려 떨어진 전체 검사' '떨어졌다: web, sonar'
release; runs "$(run pull_request dev in_progress '' 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"; blocks '도는 중인 전체 검사' '아직 끝나지 않았다'
release; runs "$(run schedule dev completed success 2027-01-02T00:00:00Z)" > "$GATE/head-runs.json"; blocks '밤 검사만 있음' '전체 검사 기록이 없다'
release; runs > "$GATE/head-runs.json"; runs "$(run pull_request main completed success 2027-01-03T00:00:00Z)" > "$GATE/merge-runs.json"
blocks '역병합 PR 의 일부 검사만 있음' '전체 검사 기록이 없다'
release hotfix/SOMA-1-x; pull_request hotfix/SOMA-1-x '.timelineItems.nodes = [{createdAt: "2027-01-02T00:30:00Z"}]'
blocks 'dev 로 열어 검사한 뒤 base 만 main 으로 바꾼 PR' '전체 검사 기록이 없다'
release hotfix/SOMA-1-x; jq -nc --arg head "$HEAD_OID" '[{base: {ref: "dev"}, head: {sha: $head}, created_at: "2027-01-01T00:00:00Z"}]' > "$GATE/siblings.json"
blocks '같은 커밋을 dev 로도 보낸 PR' '전체 검사 기록이 없다'
release; blocks 'GitHub 가 답하지 않음' '묻지 못했다' TEST_GH_FAILURE=true
echo '✔ release-gate: 승인과 전체 검사를 거친 커밋만 운영에 올린다'
