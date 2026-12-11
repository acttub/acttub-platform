#!/usr/bin/env bash
# require-code-review.sh 시험. 어느 디렉터리에서 실행해도 된다.
#   .claude/hooks/require-code-review-test.sh
# 훅은 저장소 밖에서 돌려, 디렉터리를 JSON 의 cwd·명령의 cd·git -C 로만 알게 한다.
set -uo pipefail

HOOK="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/require-code-review.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/require-code-review-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
export GIT_CEILING_DIRECTORIES="$WORK"
REPO="$WORK/repo" WT="$WORK/wt" OTHER="$WORK/other"
mkdir -p "$OTHER"
passed=0 failures=0

g() { git -C "$1" -c user.name=t -c user.email=t@example.com "${@:2}"; }
commit() { g "$1" commit -q --allow-empty -m "$2"; }

hook() {
  local code
  jq -cn --arg c "$3" --arg d "$2" '{tool_name:"Bash",tool_input:{command:$c},cwd:$d}' |
    (cd "$WORK" && bash "$HOOK") >/dev/null 2>"$WORK/err"
  code=$?
  if [ "$code" = "$1" ]; then
    passed=$((passed + 1))
  else
    echo "실패: 끝 코드 $code, 기대 $1 — cwd=${2#"$WORK"/} $3"
    failures=$((failures + 1))
  fi
}
mark() { (cd "$1" && bash "$HOOK" mark) > "$WORK/mark" || { echo "실패: mark 끝 코드 $?"; failures=$((failures + 1)); }; }

git init -q -b dev "$REPO"
commit "$REPO" base
branch=feat/SOMA-1-review
g "$REPO" switch -q -c "$branch"
commit "$REPO" c1

hook 2 "$REPO" 'gh pr create --base dev --title t --body b'
hook 2 "$REPO" 'git push origin HEAD'
hook 2 "$REPO" "git push --no-follow-tags --set-upstream origin \"HEAD:refs/heads/$branch\""
hook 2 "$REPO" 'git push --dry-run'
hook 2 "$REPO" 'git add a && git commit -m x && GIT_TRACE=1 git push origin HEAD'
hook 2 "$OTHER" "git -C $REPO push"
hook 2 "$OTHER" "cd $REPO && git push"
hook 2 "$OTHER" "cd \"$REPO\"; git --no-pager -c push.default=current push"
grep -q "HEAD $(git -C "$REPO" rev-parse --short=7 HEAD) 에 코드 리뷰 표지가 없다" "$WORK/err" &&
  grep -q 'require-code-review.sh mark' "$WORK/err" ||
  { echo "실패: 막을 때 알림에 HEAD 와 mark 안내가 없다"; failures=$((failures + 1)); }

hook 0 "$REPO" 'git push origin --delete x'
hook 0 "$REPO" 'git push origin :x'
hook 0 "$REPO" 'git commit -m "push"'
hook 0 "$REPO" 'git log --grep push'
hook 0 "$REPO" 'gh pr view'
hook 0 "$REPO" 'git status'
hook 0 "$OTHER" 'git push origin HEAD'
hook 0 "$REPO" 'git push origin :a :b'
hook 2 "$REPO" 'git push origin HEAD :old'
hook 2 "$OTHER" "(cd $REPO && git push)"
hook 0 "$REPO" 'git commit -m "x; git push origin HEAD"'
hook 0 "$REPO" "gh pr comment 1 --body 'a && gh pr create'"
hook 0 "$REPO" $'git commit -F - <<\'EOF\'\ngit push origin HEAD\nEOF'
hook 2 "$REPO" $'git commit -F - <<-EOF\n\tgit push 는 아직\n\tEOF\ngit push origin HEAD'
hook 0 "$REPO" $'git commit -m "$(cat <<\'EOF\'\n제목\n\ngit push origin HEAD 는 나중에\nEOF\n)"'
printf '%s' '{"tool_name":"Bash","tool_input":{}}' | (cd "$REPO" && bash "$HOOK") >/dev/null 2>&1
[ $? = 0 ] && passed=$((passed + 1)) || { echo "실패: command 없는 입력을 막았다"; failures=$((failures + 1)); }

mkdir -p "$WORK/nojq"
printf '#!/bin/sh\nexit 127\n' > "$WORK/nojq/jq"
chmod +x "$WORK/nojq/jq"
printf '%s' '{"tool_name":"Bash","tool_input":{"command":"git push origin \"HEAD\""}}' |
  (cd "$REPO" && PATH="$WORK/nojq:$PATH" bash "$HOOK") >/dev/null 2>&1
[ $? = 0 ] && passed=$((passed + 1)) || { echo "실패(jq 없음): 명령을 읽지 못하는데 막았다"; failures=$((failures + 1)); }

mark "$REPO"
grep -qx "코드 리뷰 표지: $(git -C "$REPO" rev-parse HEAD) ($branch)" "$WORK/mark" ||
  { echo "실패: mark 출력 [$(cat "$WORK/mark")]"; failures=$((failures + 1)); }
hook 0 "$REPO" 'git push origin HEAD'
hook 0 "$REPO" 'gh pr create --base dev'
commit "$REPO" c2
hook 2 "$REPO" 'git push origin HEAD'

g "$REPO" worktree add -q -b feat/SOMA-2-wt "$WT" HEAD
hook 2 "$WT" 'git push origin HEAD'
mark "$REPO"
hook 0 "$WT" 'git push origin HEAD'

g "$REPO" switch -q -c fix/SOMA-9-x
commit "$REPO" fix
hook 2 "$REPO" 'git push origin HEAD'

for b in dev release/x main fix-no-key chore/SOMA-3-x; do
  g "$REPO" switch -q "$b" 2>/dev/null || g "$REPO" switch -q -c "$b"
  commit "$REPO" "$b"
  hook 0 "$REPO" 'git push origin HEAD'
done
g "$REPO" switch -q --detach
commit "$REPO" detached
hook 0 "$REPO" 'git push origin HEAD:refs/heads/x'
hook 0 "$REPO" 'gh pr create --base dev'

echo "require-code-review 시험 ${passed}건 통과, ${failures}건 실패"
[ "$failures" -eq 0 ]
