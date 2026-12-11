#!/usr/bin/env bash
# PreToolUse 훅(SOMA-1267). 에이전트가 작업 브랜치(feat|fix/SOMA-<번호>-…)를 푸시하거나 PR 을 열기 전에 그 HEAD 에
# /code-review 를 돌렸는지 본다. 리뷰를 마친 에이전트가 `require-code-review.sh mark` 로 HEAD 커밋에 표지를 남기고,
# 표지가 없으면 끝 코드 2 로 막아 할 일을 stderr 로 알린다. 표지는 <git common dir>/code-review/<sha> 라 워크트리끼리 같이 본다.
# Claude Code 에서만 도는 알림이다. 로컬 설정으로 끌 수 있고 Codex 는 이 훅을 돌리지 않는다. 뒤를 받치는 것은 푸시마다
# 도는 CI Claude 리뷰(.github/workflows/claude-review.yml)다. 시험: .claude/hooks/require-code-review-test.sh

marker() { printf '%s/code-review/%s' "$(git -C "$1" rev-parse --path-format=absolute --git-common-dir)" "$2"; }

if [ "${1:-}" = mark ]; then
  sha=$(git rev-parse HEAD) || exit 1
  file=$(marker . "$sha")
  mkdir -p "${file%/*}" && date -u +%Y-%m-%dT%H:%M:%SZ > "$file" || exit 1
  echo "코드 리뷰 표지: $sha ($(git symbolic-ref --quiet --short HEAD || echo 'HEAD 분리'))"
  exit 0
fi

# jq 가 없으면 명령을 읽지 못하므로 막지 않는다.
input=$(cat)
cmd=$(printf '%s' "$input" | jq -r '.tool_input.command // empty' 2>/dev/null) || exit 0
dir=$(printf '%s' "$input" | jq -r '.cwd // empty')
[ -n "$dir" ] || dir=$PWD

resolve() {
  local p="$2"
  p=${p#[\"\']}; p=${p%[\"\']}
  case "$p" in "~") p=$HOME ;; "~/"*) p="$HOME/${p#"~/"}" ;; esac
  case "$p" in /*) printf '%s' "$p" ;; *) printf '%s/%s' "$1" "$p" ;; esac
}

require() {
  local branch sha
  git -C "$1" rev-parse --git-dir >/dev/null 2>&1 || return 0
  branch=$(git -C "$1" symbolic-ref --quiet --short HEAD) || return 0
  [[ $branch =~ ^(feat|fix)/SOMA-[0-9]+- ]] || return 0
  sha=$(git -C "$1" rev-parse HEAD 2>/dev/null) || return 0
  [ -f "$(marker "$1" "$sha")" ] && return 0
  cat >&2 <<EOF
작업 브랜치($branch)의 HEAD ${sha:0:7} 에 코드 리뷰 표지가 없다(SOMA-1267). PR 을 열거나 푸시하기 전에:
1. 이 브랜치의 dev 대비 변경에 /code-review medium 을 돌린다.
2. 지적을 고쳐 커밋한다. 고치지 않을 지적은 까닭을 PR 본문 Tradeoffs 에 적는다.
3. .claude/hooks/require-code-review.sh mark 로 지금 HEAD 에 표지를 남기고 이 명령을 다시 실행한다.
지적을 고친 커밋 말고 다른 변경을 더했으면 그 변경까지 다시 리뷰한다.
EOF
  exit 2
}

push_dir_unless_delete() {
  local d="$1"
  shift
  [ "${1:-}" = git ] || return 1
  shift
  while [ $# -gt 0 ]; do
    case "$1" in
      -C) [ $# -ge 2 ] || return 1; d=$(resolve "$d" "$2"); shift 2 ;;
      -c) [ $# -ge 2 ] || return 1; shift 2 ;;
      --*) shift ;;
      push) shift; break ;;
      *) return 1 ;;
    esac
    [ $# -gt 0 ] || return 1
  done
  local a remote="" refs=0 deletes=0
  for a in "$@"; do
    a=${a#[\"\']}; a=${a%[\"\']}
    case "$a" in
      --delete|-d) return 1 ;;
      -*) ;;
      *)
        if [ -z "$remote" ]; then remote=$a; else
          refs=$((refs + 1))
          [[ $a == :* ]] && deletes=$((deletes + 1))
        fi ;;
    esac
  done
  [ "$refs" -gt 0 ] && [ "$deletes" -eq "$refs" ] && return 1
  printf '%s' "$d"
}

# 명령을 &&·||·;·|·&·줄바꿈에서 나눠 한 줄에 하나씩 낸다. 따옴표 안은 나누지 않고(안의 줄바꿈은 빈칸으로),
# heredoc 본문은 건너뛰어 커밋 메시지·PR 본문에 든 「git push」를 명령으로 보지 않는다.
segments() {
  awk '
    function emit() { sub(/^[ \t({]+/, "", seg); sub(/[ \t)}]+$/, "", seg); if (seg != "") print seg; seg = "" }
    { s = s (NR > 1 ? "\n" : "") $0 }
    END {
      n = length(s); q = ""; seg = ""; nh = 0
      for (i = 1; i <= n; i++) {
        c = substr(s, i, 1)
        if (q != "") {
          if (q == "\"" && c == "\\") { seg = seg c substr(s, i + 1, 1); i++; continue }
          if (c == q) q = ""
          seg = seg (c == "\n" ? " " : c); continue
        }
        if (c == "\\") { seg = seg c substr(s, i + 1, 1); i++; continue }
        if (c == "\"" || c == "\047") { q = c; seg = seg c; continue }
        if (substr(s, i, 2) == "<<" && substr(s, i + 2, 1) != "<") {
          j = i + 2; dash = substr(s, j, 1) == "-"; j += dash
          while (substr(s, j, 1) ~ /[ \t]/) j++
          d = ""
          while (j <= n && substr(s, j, 1) !~ /[ \t\n;&|<>()]/) { d = d substr(s, j, 1); j++ }
          gsub(/["\047\\]/, "", d)
          if (d != "") { nh++; hd[nh] = d; hdash[nh] = dash }
          seg = seg substr(s, i, j - i); i = j - 1; continue
        }
        if (c == "\n") {
          emit()
          for (k = 1; k <= nh; k++) {
            while (i < n) {
              e = index(substr(s, i + 1), "\n")
              line = e ? substr(s, i + 1, e - 1) : substr(s, i + 1)
              i += e ? e : n - i
              if (hdash[k]) sub(/^\t+/, "", line)
              if (line == hd[k]) break
            }
          }
          nh = 0; continue
        }
        if (c == ";" || c == "&" || c == "|") { emit(); if (substr(s, i + 1, 1) == c) i++; continue }
        seg = seg c
      }
      emit()
    }'
}

assign='^[A-Za-z_][A-Za-z0-9_]*=("[^"]*"|'\''[^'\'']*'\''|[^[:space:]]*)[[:space:]]+(.*)$'
while IFS= read -r seg; do
  seg=${seg#"${seg%%[![:space:]]*}"}
  while [[ $seg =~ $assign ]]; do seg=${BASH_REMATCH[2]}; done
  if [[ $seg =~ ^cd([[:space:]]+(.*[^[:space:]]))?[[:space:]]*$ ]]; then
    dir=$(resolve "$dir" "${BASH_REMATCH[2]:-~}")
  elif [[ $seg =~ ^gh[[:space:]]+pr[[:space:]]+create([[:space:]]|$) ]]; then
    require "$dir"
  else
    read -ra words <<< "$seg"
    if d=$(push_dir_unless_delete "$dir" "${words[@]}"); then require "$d"; fi
  fi
done < <(printf '%s\n' "$cmd" | segments)
exit 0
