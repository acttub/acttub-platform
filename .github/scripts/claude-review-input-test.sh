#!/usr/bin/env bash
# claude-review-input.sh 가 팀원과 리뷰 자신의 글만 담는지 가짜 gh 로 확인한다.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
fail() { echo "claude-review-input-test: $*" >&2; exit 1; }
mkdir "$WORK/bin" "$WORK/repo"

# 원격과 PR: 갈라진 뒤 dev 가 앞서 나갔고, PR 은 a.txt 를 고치고 옮길것.txt 를 옮겼다. 러너처럼 이력 없이 받은 저장소에서 부른다.
g() { git -C "$WORK/origin" -c user.name=t -c user.email=t@example.com "$@"; }
git init -q -b dev "$WORK/origin"
g config uploadpack.allowAnySHA1InWant true
seq 1 50 > "$WORK/origin/옮길것.txt"; echo 앞 > "$WORK/origin/a.txt"; g add .; g commit -qm base
BASE="$(g rev-parse HEAD)"
g checkout -q -b pr; mkdir "$WORK/origin/새"; g mv 옮길것.txt 새/옮긴것.txt; echo 뒤 > "$WORK/origin/a.txt"; g add .; g commit -qm pr
HEAD_SHA="$(g rev-parse HEAD)"
g checkout -q dev; echo dev에서고침 > "$WORK/origin/a.txt"; g commit -qam dev
git -C "$WORK/repo" init -q; git -C "$WORK/repo" remote add origin "file://$WORK/origin"
git -C "$WORK/repo" fetch -q --depth 1 origin dev; git -C "$WORK/repo" checkout -q FETCH_HEAD

# 댓글 하나: <글쓴이> <관계> <본문>. 본문의 OUTSIDE 는 담기면 안 되는 것, INSIDE 는 담겨야 하는 것이다.
comment() { jq -nc --arg u "$1" --arg a "$2" --arg b "$3" '{id: 1, user: (if $u == "" then null else {login: $u} end), author_association: $a, body: $b, path: "a", line: 1, created_at: "t"}'; }
{ comment stranger NONE OUTSIDE1
  comment contributor CONTRIBUTOR OUTSIDE2
  comment first FIRST_TIME_CONTRIBUTOR "<!-- claude-review --> OUTSIDE3"
  comment claude NONE OUTSIDE4
  comment "" NONE OUTSIDE5
  comment 'github-actions[bot]' NONE "다른 워크플로 OUTSIDE6"
  comment 'other[bot]' NONE OUTSIDE7; } | jq -s . > "$WORK/page1"
{ comment owner OWNER INSIDE1
  comment member MEMBER INSIDE2
  comment collaborator COLLABORATOR INSIDE3
  comment 'claude[bot]' NONE INSIDE4
  comment 'github-actions[bot]' NONE $'<!-- claude-review -->\nINSIDE5'; } | jq -s . > "$WORK/page2"

cat > "$WORK/bin/gh" <<'GH'
#!/usr/bin/env bash
case "$*" in
  'api repos/o/r/pulls/7') cat "$WORK/pr" ;;
  'api --paginate repos/o/r/pulls/7/files') echo '[{"status":"modified","filename":"a.txt"}][{"status":"added","filename":"b.txt"}]' ;;
  'api --paginate repos/o/r/issues/7/comments' | 'api --paginate repos/o/r/pulls/7/comments') cat "$WORK"/page* ;;
  "api -H Accept: application/vnd.github.diff repos/o/r/compare/dev...$HEAD_SHA") [ -z "${NO_DIFF:-}" ] || { echo '{"message":"too_large"}'; exit 1; }; echo 'diff --git a/a.txt b/a.txt' ;;
  "api repos/o/r/compare/dev...$HEAD_SHA --jq .merge_base_commit.sha") echo "$BASE" ;;
  *) echo "뜻밖의 gh 호출: $*" >&2; exit 2 ;;
esac
GH
chmod +x "$WORK/bin/gh"
run() { (cd "$WORK/repo" && env WORK="$WORK" PATH="$WORK/bin:$PATH" GITHUB_REPOSITORY=o/r PR=7 HEAD_SHA="$HEAD_SHA" BASE="$BASE" "$@" "$ROOT/.github/scripts/claude-review-input.sh"); }
pr() { jq -nc --arg u "$1" --arg a "$2" '{number: 7, title: "제목", user: {login: $u}, author_association: $a, base: {ref: "dev"}, head: {sha: "늦게 올린 커밋"}, changed_files: 2, body: "본문"}' > "$WORK/pr"; }
out="$WORK/repo/.claude-review"

pr member MEMBER
run env
for file in comments.json inline-comments.json; do
  ! grep -o 'OUTSIDE[0-9]' "$out/$file" || fail "$file 에 외부인의 글이 담겼다"
  [ "$(jq length "$out/$file")" = 5 ] || fail "$file 에 담긴 글이 5개가 아니다: $(jq -c 'map(.body)' "$out/$file")"
done
[ "$(jq -r .body "$out/pr.json")" = 본문 ] || fail "팀원의 PR 본문이 빠졌다"
[ "$(jq -r .head "$out/pr.json")" = "$HEAD_SHA" ] || fail "리뷰할 커밋이 묶은 커밋이 아니다"
[ "$(cat "$out/files.txt")" = $'modified\ta.txt\nadded\tb.txt' ] || fail "바뀐 파일 목록: $(cat "$out/files.txt")"
grep -q '^diff --git' "$out/pr.diff" || fail "diff 가 없다"

# 팀원이 아닌 이가 연 PR 의 본문은 담지 않는다. 댓글이 없어도 끝까지 간다. 앞서 있던 파일은 남지 않는다.
pr 'dependabot[bot]' CONTRIBUTOR
echo '[]' > "$WORK/page1"; echo '[]' > "$WORK/page2"; echo 옛것 > "$out/old"
run NO_DIFF=1
! grep -q 본문\" "$out/pr.json" || fail "봇 PR 의 본문이 담겼다"
[ "$(jq -c . "$out/comments.json")" = '[]' ] || fail "빈 목록이 아니다"
# GitHub 이 큰 diff 를 거절하면 갈라진 커밋과 견줘 뽑는다. dev 에서 따로 바뀐 것과 거절한 답은 들지 않고, 옮기기만 한 파일은 경로만 나온다.
grep -qx -- '-앞' "$out/pr.diff" && grep -qx '+뒤' "$out/pr.diff" || fail "직접 뽑은 diff 에 고친 줄이 없다: $(cat "$out/pr.diff")"
grep -q '^similarity index 100%' "$out/pr.diff" || fail "옮긴 파일을 옮긴 것으로 적지 않았다"
! grep -qE 'dev에서고침|too_large|^[-+]50$' "$out/pr.diff" || fail "들지 않아야 할 줄이 있다: $(cat "$out/pr.diff")"
[ ! -e "$out/old" ] || fail "앞서 있던 파일이 남았다"
echo "claude-review-input-test: 모두 통과"
