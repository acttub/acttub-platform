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

# 모든 경우가 함께 쓰는 대상 문서. 같은 제목 둘, 직접 단 앵커, 코드 블록 안의 제목이 있다. 번호로 인용하는 문서
# 둘(§ 번호와 그 안의 항목, 「지운 번호」·「옮긴 결정」 단락)과 알림 확인 절차 링크의 설정도 둔다.
target() {
  mkdir -p "$1/docs" "$1/apps/api" "$1/deploy/monitoring/cloud"
  cat > "$1/apps/api/CONTRACT.md" <<'EOF'
# 계약
> **지운 번호.** §9 는 비워 두고 다시 쓰지 않는다.

## 5. 영속
### 5-3. 매핑
1. 첫째
3. 셋째
## 6. 표
| # | 항목 |
|---|---|
| 13 | 헤더 |
### 6-1. 하위
**② 꼬리표**
EOF
  cat > "$1/docs/ADR.md" <<'EOF'
# ADR
> **옮긴 결정.** ADR-003 은 위키로 옮겼다. ADR-009 는 [ADR-010](#adr-010-살아-있는-결정) 과 같은 결정이라 지웠다.

### ADR-010: 살아 있는 결정
EOF
  printf '{"runbook_url": "https://github.com/o/r/blob/dev/docs/target.md"}\n' > "$1/deploy/monitoring/cloud/cloud.json"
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

# check <기대: 통과|<찍힐 줄>> <설명> <docs/a.md 의 내용> [<경로> <내용>]...
# 뒤에 경로·내용 짝을 더 주면 그 파일도 쓴다. 알림 규칙(rules.json)은 주지 않으면 대상 문서에 있는 앵커 하나를 쓴다.
check() {
  local want="$1" name="$2" body="$3" repo out code
  shift 3
  repo="$(mktemp -d "$WORK/repo.XXXXXX")"
  git -C "$repo" init -q
  target "$repo"
  printf '%s\n' "$body" > "$repo/docs/a.md"
  printf '[{"dashboard": "반복"}]\n' > "$repo/deploy/monitoring/cloud/rules.json"
  while [ "$#" -ge 2 ]; do
    mkdir -p "$repo/$(dirname "$1")"
    printf '%s\n' "$2" > "$repo/$1"
    shift 2
  done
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

# 번호·「절」 인용(모든 추적 파일).
check 통과 "§ 번호와 항목, 이어진 줄, 살아 있는 ADR, 다른 문서의 점 번호, 코드 속 「절」" '본문' \
  apps/x/Code.java '// apps/api/CONTRACT.md §5-3 ①③·§6 #13·§6-1 ②, §5-3-3, ADR-010
// 둘째 줄은 앞 줄의 문서를 따른다(§5).
// 다른 문서의 점 번호는 보지 않는다(개발가이드 §3.4.6).
// docs/target.md 「계약 변경 절차」, target.md 「반복」'
check 통과 "Markdown 은 앞 줄의 문서 이름을 잇지 않는다" 'CONTRACT 를 본다.
§7 은 다른 문서의 번호다.'
check 통과 "점 번호는 다른 문서의 것이다(§13.4 는 §1, §9-3.1 은 §9, §5-10.2·§5-12.3 은 §5-1 이 아니다)" '본문' \
  apps/x/Code.java '// CONTRACT §5 를 따른다. 개발가이드 §13.4·§9-3.1·§5-3.1, CONTRACT §5-10.2·§5-12.3'
check 통과 "§ 바로 앞의 다른 문서 이름을 따른다" '본문' \
  apps/x/Code.java '// CONTRACT §5-3 와 PRD §2·§7, docs/PRD.md §9, `PRD.md` §8
// CONTRACT §5 를 따른다. BRANCHING-STRATEGY §3, `ARCHITECTURE.md` §9'
check "apps/x/Code.java:1: 없는 절: CONTRACT §5-4" "다른 문서 번호 뒤에 다시 나온 문서 이름을 따른다" '본문' \
  apps/x/Code.java '// PRD §2, CONTRACT §5-4'
check "apps/x/Code.java:1: 없는 절: CONTRACT §12" "점 번호를 거르면서 여러 자리 번호를 놓치지 않는다" '본문' apps/x/Code.java '// CONTRACT §12.'
check "apps/x/Code.java:1: 없는 절: CONTRACT §5-4" "없는 절 번호" '본문' apps/x/Code.java '// CONTRACT §5-4'
check "apps/x/Code.java:1: 없는 절: CONTRACT §5-1" "두 마디 번호는 절이다(§5 의 1번 항목이 아니다)" '본문' apps/x/Code.java '// CONTRACT §5-1'
check "apps/x/Code.java:1: 없는 절: CONTRACT §5-3 ②" "절 안에 없는 원문자 항목" '본문' apps/x/Code.java '// CONTRACT §5-3 ②'
check "apps/x/Code.java:1: 없는 절: CONTRACT §5-3-2" "절 안에 없는 번호 항목" '본문' apps/x/Code.java '// CONTRACT.md §5-3-2'
check "apps/x/Code.java:1: 없는 절: CONTRACT §6 #14" "표에 없는 줄" '본문' apps/x/Code.java '// CONTRACT §6 #14'
check "apps/x/Code.java:2: 없는 절: CONTRACT §7" "앞 줄의 문서 이름을 이은 번호" '본문' apps/x/Code.java '// CONTRACT.md 를 따른다
// (§7)'
check "docs/a.md:1: 없는 절: CONTRACT §9" "「지운 번호」 단락 밖에서 지운 번호를 인용한다" 'CONTRACT §9'
check "apps/api/CONTRACT.md:5: 지운 번호를 다시 쓴 제목: CONTRACT §10 (「지운 번호」 단락에서 살아 있는 번호를 가리키려면 링크로 쓴다)" \
  "지운 번호(범위 안)를 제목으로 다시 쓴다" '본문' apps/api/CONTRACT.md '# 계약
> **지운 번호.** §9~§11 은 비워 두고 다시 쓰지 않는다. 남은 규칙은 [§5](#5-영속) 로 옮겼다.

## 5. 영속
## 10. 새 절'
check "docs/ADR.md:4: 지운 번호를 다시 쓴 제목: ADR-003 (「옮긴 결정」 단락에서 살아 있는 번호를 가리키려면 링크로 쓴다)" \
  "옮긴 ADR 번호를 제목으로 다시 쓴다" '본문' docs/ADR.md '# ADR
> **옮긴 결정.** ADR-003 은 위키로 옮겼다.

### ADR-003: 다시 쓴 번호'
check "docs/ADR.md:4: 지운 번호를 다시 쓴 제목: ADR-010 (「옮긴 결정」 단락에서 살아 있는 번호를 가리키려면 링크로 쓴다)" \
  "「옮긴 결정」 단락이 살아 있는 번호를 링크 없이 적는다" '본문' docs/ADR.md '# ADR
> **옮긴 결정.** ADR-009 는 ADR-010 과 같은 결정이라 지웠다.

### ADR-010: 살아 있는 결정'
check "apps/x/Code.java:1: 없는 ADR: ADR-011" "없는 ADR" '본문' apps/x/Code.java '// ADR-011'
check "apps/x/Code.java:1: 옮긴 ADR: ADR-003" "옮긴 ADR" '본문' apps/x/Code.java '// ADR-003'
check "apps/x/Code.java:1: 없는 절 「없는 이름」: docs/target.md" "코드가 가리키는 「절」이 문서에 없다" '본문' \
  apps/x/Code.java '// docs/target.md 「없는 이름」'
check "deploy/monitoring/cloud/rules.json: 없는 앵커: https://github.com/o/r/blob/dev/docs/target.md#운영" \
  "알림 확인 절차 링크의 앵커가 없다" '본문' deploy/monitoring/cloud/rules.json '[{"dashboard": "운영"}]'

if [ "$failures" -gt 0 ]; then
  echo "✘ doc-refs.py 테스트 ${failures}건 실패"
  exit 1
fi
echo "✔ doc-refs.py 테스트 통과"
