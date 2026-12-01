#!/usr/bin/env bash
# doc-refs.py 테스트. 어느 디렉터리에서 실행해도 된다.
#   .github/scripts/doc-refs-test.sh
# 경우마다 임시 git 저장소에 문서를 만들고 스크립트를 돌려, 끝 코드와 찍은 줄을 기대와 맞춘다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/doc-refs.py"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/doc-refs-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
failures=0

# 모든 경우가 함께 쓰는 대상 문서. 같은 제목 둘, 직접 단 앵커, 코드 블록 안의 제목이 있다.
target() {
  mkdir -p "$1/docs"
  cat > "$1/docs/target.md" <<'EOF'
# 대상
## 계약 변경 절차
## 반복
## 반복
<a id="직접-단-앵커"></a>
```
## 코드 블록 안 제목
```
EOF
}

# check <기대: 통과|<찍힐 줄>> <설명> <docs/a.md 의 내용>
check() {
  local want="$1" name="$2" body="$3" repo out code
  repo="$(mktemp -d "$WORK/repo.XXXXXX")"
  git -C "$repo" init -q
  target "$repo"
  printf '%s\n' "$body" > "$repo/docs/a.md"
  git -C "$repo" add -A
  code=0
  out="$(cd "$repo" && python3 "$SCRIPT" 2>/dev/null)" || code=$?
  if [ "$want" = 통과 ]; then
    if [ "$code" = 0 ]; then printf 'ok    %s\n' "$name"; return; fi
  elif [ "$code" = 1 ] && grep -qxF "$want" <<< "$out"; then
    printf 'ok    %s\n' "$name"; return
  fi
  printf 'FAIL  %s\n      기대 [%s] 실제 끝 코드 %s, 출력 [%s]\n' "$name" "$want" "$code" "$out"
  failures=$((failures + 1))
}

check 통과 "파일·앵커·같은 제목의 둘째·직접 단 앵커·「절」" \
  '[a](target.md) [b](target.md#계약-변경-절차) [c](target.md#반복-1) [d](target.md#직접-단-앵커) [e](target.md) 「계약 변경 절차」 [f 「반복」](target.md) [g](../docs/) [h](#제목)
# 제목'
check 통과 "바깥 주소·인라인 코드·코드 블록·줄 앵커는 보지 않는다" \
  '[a](https://example.com/x.md) `[b](none.md)` [c](target.md#L3-L5)
```
[d](none.md)
```'
check "docs/a.md:1: 없는 파일: gone.md" "지운 파일을 가리킨다" '[a](gone.md)'
check "docs/a.md:1: 없는 앵커: target.md#지운-절" "지운 제목을 가리킨다" '[a](target.md#지운-절)'
check "docs/a.md:1: 없는 앵커: target.md#반복-2" "같은 제목의 셋째는 없다" '[a](target.md#반복-2)'
check "docs/a.md:1: 없는 앵커: target.md#코드-블록-안-제목" "코드 블록 안 제목은 앵커가 아니다" '[a](target.md#코드-블록-안-제목)'
check "docs/a.md:1: 없는 절 「연습 화면」: target.md" "링크 뒤 「절」이 없다" '[a](target.md) 「연습 화면」'
check "docs/a.md:1: 없는 절 「연습 화면」: target.md" "링크 글자 안 「절」이 없다" '[공통 「연습 화면」](target.md)'
check "docs/a.md:2: 없는 파일: gone.md" "참조 정의" '본문 [a][x]
[x]: gone.md'

# template <기대: 통과|<찍힐 줄>> <설명> <템플릿에 적을 잡 이름들> — ci.yml 의 잡은 web·smoke-restore·sonar 다.
template() {
  local want="$1" name="$2" repo out code job; shift 2
  repo="$(mktemp -d "$WORK/repo.XXXXXX")"
  git -C "$repo" init -q
  mkdir -p "$repo/.github/workflows"
  printf 'on: [pull_request]\njobs:\n  web:\n    name: web (lint)\n  smoke_restore:\n    name: smoke-restore (restore)\n  sonar:\n    name: sonar (cloud)\n' \
    > "$repo/.github/workflows/ci.yml"
  for job in "$@"; do printf -- '- [ ] `%s` 잡\n' "$job"; done > "$repo/.github/pull_request_template.md"
  git -C "$repo" add -A
  code=0
  out="$(cd "$repo" && python3 "$SCRIPT" 2>/dev/null)" || code=$?
  if { [ "$want" = 통과 ] && [ "$code" = 0 ]; } || { [ "$code" = 1 ] && grep -qxF "$want" <<< "$out"; }; then
    printf 'ok    %s\n' "$name"; return
  fi
  printf 'FAIL  %s\n      기대 [%s] 실제 끝 코드 %s, 출력 [%s]\n' "$name" "$want" "$code" "$out"
  failures=$((failures + 1))
}

template 통과 "템플릿과 ci.yml 의 잡이 같다(sonar 는 로컬 잡이 아니다)" web smoke-restore
template ".github/pull_request_template.md: .github/workflows/ci.yml 의 잡이 검증 목록에 없다: smoke-restore" \
  "새 잡을 템플릿에 안 적었다" web
template ".github/pull_request_template.md: 검증 목록의 잡이 .github/workflows/ci.yml 에 없다: smoke" \
  "지운 잡이 템플릿에 남았다" web smoke-restore smoke

if [ "$failures" -gt 0 ]; then
  echo "✘ doc-refs.py 테스트 ${failures}건 실패"
  exit 1
fi
echo "✔ doc-refs.py 테스트 통과"
