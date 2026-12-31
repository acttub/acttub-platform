#!/usr/bin/env bash
# 웹 토스 결제 모델(WebBilling.tla)을 시나리오마다 TLC 로 검사하고 expected.tsv 와 견준다.
#
#   .claude/skills/billing-model-check/run.sh                 # 모든 시나리오
#   .claude/skills/billing-model-check/run.sh renewal_cancel  # 고른 시나리오만
#   .claude/skills/billing-model-check/run.sh --sync [커밋]    # SKILL.md 「덮는 코드」를 그 커밋(기본 HEAD)의 내용으로 맞춘다
#
# 끝 코드: 0 모든 결과가 expected.tsv 와 같다, 1 다른 결과가 있다, 2 도구·모델 오류(범위 초과 포함).
# TLC 출력은 OUT(기본: 새 임시 폴더)의 <시나리오>.out 에 남는다. 어긋난 시나리오의 위반 경로는 <시나리오>-<성질>.out 에 있다.
# JOBS(기본 4)는 나란히 돌릴 시나리오 수, THREADS(기본 2)는 시나리오 하나가 쓸 스레드 수다.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(git -C "$HERE" rev-parse --show-toplevel)"
TLA_VERSION="1.7.4"
TLA_SHA256="936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"
JAR="${TLA2TOOLS_JAR:-$HOME/.cache/tla/tla2tools-$TLA_VERSION.jar}"
CHECKS=(NoDoubleCharge LedgerMatchesToss PaidIsServedOrRefunded PaidProKept PeriodOnlyMovesWhenPaid StoreKept NoRenewalAfterRefund)

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

# 덮는 코드가 모델을 확인한 때와 내용이 다른지 먼저 알린다. 목록은 SKILL.md 「덮는 코드」 블록의 "<내용 해시> <경로>" 줄이다.
# 커밋 조상이 아니라 파일 내용(git blob 해시)을 견주므로 squash merge 뒤나 새 clone 에서도 같게 동작한다.
coverage="$(sed -n '/<!-- coverage:start -->/,/<!-- coverage:end -->/p' "$HERE/SKILL.md" | grep -v '^<!--\|^```')"
sync="$(printf '%s\n' "$coverage" | sed -n 's/^sync: //p')"
hashes=(); files=()
while read -r hash path; do
  [[ -n "$hash" ]] || continue
  if [[ -z "$path" ]]; then path="$hash"; hash=""; fi
  hashes+=("$hash"); files+=("$path")
done < <(printf '%s\n' "$coverage" | grep -v '^sync: ')
[[ ${#files[@]} -gt 0 ]] || { echo "SKILL.md 의 덮는 코드 블록이 비었다" >&2; exit 2; }

if [[ "${1:-}" == --sync ]]; then
  # 모델이 지금 코드를 그린다고 확인한 뒤에만 부른다(SKILL.md 「코드가 바뀌었을 때」). 덮는 파일은 커밋돼 있어야 한다.
  commit="$(git -C "$REPO" rev-parse --short=9 "${2:-HEAD}^{commit}")"
  [[ -z "$(git -C "$REPO" status --porcelain -- "${files[@]}")" ]] \
    || { echo "덮는 파일에 커밋하지 않은 변경이 있다. 커밋한 뒤 --sync 한다" >&2; exit 2; }
  block="sync: $commit"
  for f in "${files[@]}"; do
    blob="$(git -C "$REPO" rev-parse "$commit:$f" 2>/dev/null | cut -c1-12)"; [[ -n "$blob" ]] || { echo "$commit 에 $f 가 없다" >&2; exit 2; }
    [[ "$blob" == "$(git -C "$REPO" hash-object "$REPO/$f" | cut -c1-12)" ]] \
      || { echo "$f 가 $commit 과 작업 트리에서 다르다" >&2; exit 2; }
    block+=$'\n'"$blob $f"
  done
  tmp="$(mktemp)"
  BLOCK="$block" awk '
    /<!-- coverage:start -->/ { print; print "```"; print ENVIRON["BLOCK"]; print "```"; skip = 1; next }
    /<!-- coverage:end -->/ { skip = 0 }
    !skip { print }' "$HERE/SKILL.md" >"$tmp"
  mv "$tmp" "$HERE/SKILL.md"
  echo "SKILL.md 「덮는 코드」를 $commit 의 내용으로 맞췄다(파일 ${#files[@]}개)"
  exit 0
fi

drift=()
for i in "${!files[@]}"; do
  f="${files[$i]}"
  if [[ ! -f "$REPO/$f" ]]; then drift+=("없어짐  $f")
  elif [[ "$(git -C "$REPO" hash-object "$REPO/$f" | cut -c1-12)" != "${hashes[$i]}" ]]; then drift+=("바뀜    $f"); fi
done
if [[ ${#drift[@]} -gt 0 ]]; then
  echo "덮는 코드가 모델을 확인한 $sync 때와 다르다. 모델이 지금 코드를 그리는지 SKILL.md 「코드가 바뀌었을 때」대로 본다:"
  printf '  %s\n' "${drift[@]}"
  echo
fi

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

OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/web-billing-tlc.XXXXXX")}"
mkdir -p "$OUT"
cp "$HERE/WebBilling.tla" "$OUT/"

if [[ $# -gt 0 ]]; then scenarios=("$@"); else
  scenarios=()
  for f in "$HERE"/scenarios/*.cfg; do scenarios+=("$(basename "$f" .cfg)"); done
fi

expected_of() { awk -F'\t' -v s="$1" -v c="$2" '$1==s && $2==c {print $3}' "$HERE/expected.tsv"; }

# 스토어 구독과 환불의 성질은 그 일이 일어나는 시나리오에서만 본다.
checks_of() {
  local check
  for check in "${CHECKS[@]}"; do
    case "$check" in
      StoreKept) grep -q "CanStore = TRUE" "$HERE/scenarios/$1.cfg" || continue ;;
      NoRenewalAfterRefund) grep -q "CanRefund = TRUE" "$HERE/scenarios/$1.cfg" || continue ;;
    esac
    echo "$check"
  done
}

# tlc <시나리오> <출력 이름> <성질…> — 준 성질을 한 번의 탐색에서 모두 본다.
tlc() {
  local sc="$1" name="$2" check cfg="$OUT/$2.cfg"; shift 2
  cp "$HERE/scenarios/$sc.cfg" "$cfg"
  echo "INVARIANT TypeOK" >>"$cfg"
  for check in "$@"; do
    case "$check" in
      PeriodOnlyMovesWhenPaid | StoreKept | NoRenewalAfterRefund) echo "PROPERTY $check" >>"$cfg" ;;
      *) echo "INVARIANT $check" >>"$cfg" ;;
    esac
  done
  (cd "$OUT" && java -XX:+UseParallelGC -XX:ParallelGCThreads=2 -Xmx3g -cp "$JAR" tlc2.TLC -workers "$THREADS" -difftrace \
    -metadir "$OUT/meta/$name" -config "$cfg" WebBilling.tla) >"$OUT/$name.out" 2>&1 || true
  rm -rf "$OUT/meta/$name"  # TLC 의 상태 저장소(시나리오 하나에 수백 MB). 위반 경로는 .out 에 있다.
}
held() { grep -q "Model checking completed. No error has been found." "$OUT/$1.out"; }
states_of() { sed -n 's/.* \([0-9]*\) distinct states found.*/\1/p' "$OUT/$1.out" | tail -1; }

# 시나리오 하나. 모든 성질을 한 번에 보고, 하나라도 어긋나면(TLC 는 첫 위반에서 멈춘다) 성질마다 따로 돌려 가른다.
scenario() {
  local sc="$1" check log result want mark checks=()
  while read -r check; do checks+=("$check"); done < <(checks_of "$sc")
  tlc "$sc" "$sc" "${checks[@]}"
  for check in "${checks[@]}"; do
    log="$sc"
    if held "$sc"; then result=holds
    else
      log="$sc-$check"
      tlc "$sc" "$log" "$check"
      if held "$log"; then result=holds
      elif grep -q "Invariant TypeOK is violated" "$OUT/$log.out"; then result=error
      elif grep -qE "Invariant $check is violated|Action property $check is violated|Temporal properties were violated" "$OUT/$log.out"; then result=violated
      else result=error; fi
    fi
    want="$(expected_of "$sc" "$check")"
    mark=""
    if [[ "$result" == error ]]; then mark="  <- 모델 오류: $OUT/$log.out"
    elif [[ "$result" != "$want" ]]; then mark="  <- 기록과 다름"; fi
    printf '%-22s %-24s %-9s %-9s %s%s\n' "$sc" "$check" "$result" "${want:-없음}" "$(states_of "$log")" "$mark"
  done >"$OUT/$sc.rows"
}

# 시나리오 JOBS 개를 나란히, 하나에 스레드 THREADS 개로 돌린다. 끝난 자리는 다음 시나리오가 바로 쓴다.
JOBS="${JOBS:-4}" THREADS="${THREADS:-2}"
rm -f "$OUT"/*.rows
for sc in "${scenarios[@]}"; do
  [[ -f "$HERE/scenarios/$sc.cfg" ]] || { echo "시나리오 없음: $sc" >&2; exit 2; }
done
export HERE OUT JAR THREADS CHECK_LIST="${CHECKS[*]}"
export -f expected_of checks_of tlc held states_of scenario
printf '%s\n' "${scenarios[@]}" | xargs -P "$JOBS" -I{} bash -c 'set -uo pipefail; read -ra CHECKS <<<"$CHECK_LIST"; scenario "$1"' _ {}

status=0
printf '%-22s %-24s %-9s %-9s %s\n' "시나리오" "성질" "결과" "기록" "상태 수"
for sc in "${scenarios[@]}"; do
  want_rows="$(checks_of "$sc" | wc -l)"
  [[ -f "$OUT/$sc.rows" && "$(wc -l <"$OUT/$sc.rows")" -eq "$want_rows" ]] || { echo "$sc: 결과가 모자란다" >&2; status=2; }
  cat "$OUT/$sc.rows" || true
  if grep -q "모델 오류" "$OUT/$sc.rows"; then status=2
  elif grep -q "기록과 다름" "$OUT/$sc.rows" && [[ $status -eq 0 ]]; then status=1; fi
done
echo
echo "TLC 출력: $OUT"
exit $status
