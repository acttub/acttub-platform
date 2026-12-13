#!/usr/bin/env bash
# 웹 토스 결제 모델(WebBilling.tla)을 시나리오마다, 성질마다 TLC 로 검사하고 expected.tsv 와 견준다.
#
#   .claude/skills/verify-web-billing/run.sh                 # 모든 시나리오
#   .claude/skills/verify-web-billing/run.sh renewal_cancel  # 고른 시나리오만
#
# 끝 코드: 0 모든 결과가 expected.tsv 와 같다, 1 다른 결과가 있다, 2 도구·모델 오류(범위 초과 포함).
# TLC 출력은 OUT(기본: 새 임시 폴더)의 <시나리오>-<성질>.out 에 남는다. 위반 경로는 그 파일에 있다.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(git -C "$HERE" rev-parse --show-toplevel)"
TLA_VERSION="1.7.4"
TLA_SHA256="936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"
JAR="${TLA2TOOLS_JAR:-$HOME/.cache/tla/tla2tools-$TLA_VERSION.jar}"
CHECKS=(NoDoubleCharge LedgerMatchesToss PaidIsServedOrRefunded PaidProKept PeriodOnlyMovesWhenPaid)

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

command -v java >/dev/null || { echo "java 가 없다(Java 11 이상 필요)" >&2; exit 2; }
if [[ ! -f "$JAR" ]]; then
  mkdir -p "$(dirname "$JAR")"
  echo "tla2tools $TLA_VERSION 내려받는 중: $JAR" >&2
  curl -fsSL -o "$JAR.part" "https://github.com/tlaplus/tlaplus/releases/download/v$TLA_VERSION/tla2tools.jar"
  mv "$JAR.part" "$JAR"
fi
if [[ "$(sha256 "$JAR")" != "$TLA_SHA256" ]]; then
  echo "$JAR 의 SHA-256 이 tla2tools $TLA_VERSION 과 다르다" >&2
  exit 2
fi

# 덮는 코드가 마지막 동기화 커밋 뒤에 바뀌었는지 먼저 알린다. 목록과 커밋은 SKILL.md 「덮는 코드」에 있다.
coverage="$(sed -n '/<!-- coverage:start -->/,/<!-- coverage:end -->/p' "$HERE/SKILL.md" | grep -v '^<!--\|^```')"
sync="$(printf '%s\n' "$coverage" | sed -n 's/^sync: //p')"
files=()
while IFS= read -r line; do files+=("$line"); done < <(printf '%s\n' "$coverage" | grep -v '^sync: ' | grep -v '^$')
if [[ -n "$sync" ]] && git -C "$REPO" cat-file -e "$sync^{commit}" 2>/dev/null; then
  changed="$(git -C "$REPO" log --oneline "$sync..HEAD" -- "${files[@]}")"
  dirty="$(git -C "$REPO" status --porcelain -- "${files[@]}")"
  if [[ -n "$changed$dirty" ]]; then
    echo "덮는 코드가 동기화 커밋 ${sync:0:9} 뒤에 바뀌었다. 모델이 지금 코드를 그리는지 SKILL.md 「코드가 바뀌었을 때」대로 본다:"
    [[ -n "$changed" ]] && printf '%s\n' "$changed" | sed 's/^/  커밋 /'
    [[ -n "$dirty" ]] && printf '%s\n' "$dirty" | sed 's/^/  작업 중 /'
    echo
  fi
else
  echo "SKILL.md 의 동기화 커밋($sync)을 이 저장소에서 찾지 못했다" >&2
fi

OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/web-billing-tlc.XXXXXX")}"
mkdir -p "$OUT"
cp "$HERE/WebBilling.tla" "$OUT/"

if [[ $# -gt 0 ]]; then scenarios=("$@"); else
  scenarios=()
  for f in "$HERE"/scenarios/*.cfg; do scenarios+=("$(basename "$f" .cfg)"); done
fi

expected_of() { awk -F'\t' -v s="$1" -v c="$2" '$1==s && $2==c {print $3}' "$HERE/expected.tsv"; }

status=0
printf '%-22s %-24s %-9s %-9s %s\n' "시나리오" "성질" "결과" "기록" "상태 수"
for sc in "${scenarios[@]}"; do
  [[ -f "$HERE/scenarios/$sc.cfg" ]] || { echo "시나리오 없음: $sc" >&2; exit 2; }
  for check in "${CHECKS[@]}"; do
    cfg="$OUT/$sc-$check.cfg"
    cp "$HERE/scenarios/$sc.cfg" "$cfg"
    echo "INVARIANT TypeOK" >>"$cfg"
    if [[ "$check" == PeriodOnlyMovesWhenPaid ]]; then echo "PROPERTY $check" >>"$cfg"; else echo "INVARIANT $check" >>"$cfg"; fi
    log="$OUT/$sc-$check.out"
    (cd "$OUT" && java -XX:+UseParallelGC -cp "$JAR" tlc2.TLC -workers auto -difftrace \
      -metadir "$OUT/meta/$sc-$check" -config "$cfg" WebBilling.tla) >"$log" 2>&1 || true
    if grep -q "Model checking completed. No error has been found." "$log"; then result=holds
    elif grep -q "Invariant TypeOK is violated" "$log"; then result=error
    elif grep -qE "Invariant $check is violated|Action property $check is violated|Temporal properties were violated" "$log"; then result=violated
    else result=error; fi
    states="$(sed -n 's/.* \([0-9]*\) distinct states found.*/\1/p' "$log" | tail -1)"
    want="$(expected_of "$sc" "$check")"
    mark=""
    if [[ "$result" == error ]]; then mark="  <- 모델 오류: $log"; status=2
    elif [[ "$result" != "$want" ]]; then mark="  <- 기록과 다름"; [[ $status -eq 0 ]] && status=1; fi
    printf '%-22s %-24s %-9s %-9s %s%s\n' "$sc" "$check" "$result" "${want:-없음}" "${states:-?}" "$mark"
  done
done
echo
echo "TLC 출력: $OUT"
exit $status
