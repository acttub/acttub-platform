#!/usr/bin/env bash
# actions-usage-alert.sh 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/actions-usage-alert-test.sh
# PATH 앞에 가짜 gh·curl 을 둔다. 가짜 gh 는 받은 인자를 남기고 GH_OUT 파일을 답으로 내며, GH_FAIL 이면 거절한다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/actions-usage-alert.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/actions-usage-alert-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
failures=0

mkdir -p "$WORK/bin"
cat > "$WORK/bin/gh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$@" > "$WORK/gh-args"
[ -z "${GH_FAIL:-}" ] || exit 1
cat "$GH_OUT"
STUB
cat > "$WORK/bin/curl" <<'STUB'
#!/usr/bin/env bash
cat > "$WORK/payload"
echo ok
STUB
chmod +x "$WORK/bin/gh" "$WORK/bin/curl"
export PATH="$WORK/bin:$PATH" WORK ORG=o ALERT_USD=11 COUNT_FROM=2027-01-07 TODAY=2027-01-20 WEBHOOK=https://hooks.slack.test/x

run() { # <가짜 gh 의 답> <토큰>
  rm -f "$WORK/gh-args" "$WORK/payload"
  printf '%s' "$1" > "$WORK/gh-out"
  set +e
  GH_OUT="$WORK/gh-out" GH_TOKEN="$2" "$SCRIPT" > "$WORK/out" 2>&1
  status=$?
  set -e
}
fail() { echo "실패: $1"; cat "$WORK/out"; failures=$((failures + 1)); }
item() { # <날짜> <금액> [단위] [저장소]
  printf '{"date":"%sT01:00:00Z","product":"actions","unitType":"%s","grossAmount":%s,"repositoryName":"%s"}' "$1" "${3:-Minutes}" "$2" "${4:-r}"
}
usage() { local IFS=,; printf '{"usageItems":[%s]}' "$*"; }

# 딱 기준이면 보내지 않는다. 비공개로 바꾸기 전에 쓴 것과 파일 보관은 세지 않는다.
run "$(usage "$(item 2027-01-06 50)" "$(item 2027-01-07 6)" "$(item 2027-01-08 5)" "$(item 2027-01-08 9 GigabyteHours)")" t
[ "$status" = 0 ] || fail "기준과 같음: 종료 코드 $status"
[ ! -e "$WORK/payload" ] || fail "기준과 같음: Slack 에 보냈다"
grep -qFx '/organizations/o/settings/billing/usage?year=2027&month=1' "$WORK/gh-args" || fail "이번 달을 묻지 않았다"

# 넘으면 보낸다. 조직의 다른 저장소도 더한다.
run "$(usage "$(item 2027-01-07 6)" "$(item 2027-01-08 5.2 Minutes other)")" t
[ "$status" = 0 ] || fail "넘음: 종료 코드 $status"
jq -r '.attachments[0].text' "$WORK/payload" 2> /dev/null | grep -q '11.2달러어치' || fail "넘음: 쓴 금액을 알리지 않았다"

# 비공개로 바꾼 날을 정하지 않았으면 이번 달을 모두 센다. 빠뜨린 설정이 알림을 조용히 막지 않는다.
COUNT_FROM='' run "$(usage "$(item 2027-01-06 50)")" t
jq -r '.attachments[0].text' "$WORK/payload" 2> /dev/null | grep -q '50.0달러어치' || fail "시작일 없음: 알리지 않았다"

# 이번 달 기록이 아직 없으면 0 으로 본다.
run '{"usageItems":[]}' t
[ "$status" = 0 ] && [ ! -e "$WORK/payload" ] || fail "기록 없음: 종료 코드 $status"

# 8·9월이 8진수로 읽혀 실패하지 않는다.
TODAY=2027-09-02 run '{"usageItems":[]}' t
[ "$status" = 0 ] && grep -q 'month=9$' "$WORK/gh-args" || fail "9월: 종료 코드 $status"

# 토큰이 없으면 묻지 않고 성공한다. 있는데 거절당하거나 답의 모양이 다르면 알리고 실패한다.
run '{"usageItems":[]}' ''
[ "$status" = 0 ] && [ ! -e "$WORK/gh-args" ] || fail "토큰 없음: 종료 코드 $status"
GH_FAIL=1 run '' t
[ "$status" != 0 ] && grep -q ACTIONS_USAGE_TOKEN "$WORK/payload" || fail "토큰 거절: 알리지 않았다"
run '{"message":"Not Found"}' t
[ "$status" != 0 ] && grep -q ACTIONS_USAGE_TOKEN "$WORK/payload" || fail "다른 답: 알리지 않았다"

if [ "$failures" -gt 0 ]; then
  echo "actions-usage-alert-test: $failures 건 실패"
  exit 1
fi
echo "actions-usage-alert-test: 모두 통과"
