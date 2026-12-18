#!/usr/bin/env bash
# grafana-drift-notify.sh 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/grafana-drift-notify-test.sh
# PATH 앞에 가짜 curl 을 둔다. 받은 본문(Slack 에 갈 payload)을 남기고, CURL_FAIL 이면 Slack 이 거절한 것처럼 답한다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/grafana-drift-notify.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/grafana-drift-notify-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
failures=0

mkdir -p "$WORK/bin"
cat > "$WORK/bin/curl" <<'STUB'
#!/usr/bin/env bash
# 진짜 curl 처럼 HTTP 오류는 --fail 류 옵션이 있을 때만 종료 코드 22 로 낸다.
cat > "$WORK/payload"
if [ -n "${CURL_FAIL:-}" ]; then
  echo invalid_payload
  case " $* " in *" --fail "*|*" --fail-with-body "*) exit 22 ;; esac
  exit 0
fi
echo ok
STUB
chmod +x "$WORK/bin/curl"
export PATH="$WORK/bin:$PATH" WORK RUN_URL=https://github.com/o/r/actions/runs/1

# check 출력 파일 내용(없으면 파일을 만들지 않는다)과 웹훅을 정해 스크립트를 돌린다. 종료 코드는 $WORK/status 에 남긴다.
run() {
  rm -f "$WORK/payload" "$WORK/changes.json"
  [ "$1" = '<없음>' ] || printf '%s' "$1" > "$WORK/changes.json"
  set +e
  WEBHOOK="$2" "$SCRIPT" "$WORK/changes.json" > "$WORK/out" 2>&1
  echo $? > "$WORK/status"
  set -e
}

fail() {
  echo "실패: $1"
  cat "$WORK/out"
  failures=$((failures + 1))
}

text() { jq -r '.attachments[0].text' "$WORK/payload" 2>/dev/null || true; }

same='{"folder":false,"rules_added":[],"rules_removed":[],"rules_changed":[],"dashboards":[],"checks_added":[],"checks_changed":[],
"checks_unmanaged":[],"template":false,"contacts_missing":[],"contact_unwired":[]}'
drift='{"folder":false,"rules_added":["acttub-smart-shared"],"rules_removed":[],"rules_changed":["acttub-a-dev","acttub-b <&>"],"dashboards":[],
"checks_added":[],"checks_changed":[],"checks_unmanaged":[],"template":true,"contacts_missing":["acttub-monitoring-slack"],"contact_unwired":[]}'

# 웹훅이 없으면 보내지 않고 성공한다(실행은 앞 단계 실패로 이미 빨강이다).
run "$drift" ''
[ "$(cat "$WORK/status")" = 0 ] || fail "웹훅 없음: 종료 코드 $(cat "$WORK/status")"
[ ! -e "$WORK/payload" ] || fail "웹훅 없음: Slack 에 보냈다"

# 차이가 있으면 값이 있는 항목만 순서대로 적는다. 참인 항목은 이름만, uid 의 & < > 는 이스케이프한다.
run "$drift" 'https://hooks.slack.test/x'
want="$(printf '%s\n' \
  ':warning: *Grafana Cloud 설정이 레포와 다름*' \
  '• rules_added: acttub-smart-shared' \
  '• rules_changed: acttub-a-dev, acttub-b &lt;&amp;&gt;' \
  '• template' \
  '• contacts_missing: acttub-monitoring-slack')"
[ "$(cat "$WORK/status")" = 0 ] || fail "차이 있음: 종료 코드 $(cat "$WORK/status")"
got="$(text)"
[ "$(head -5 <<< "$got")" = "$want" ] || fail "차이 있음: 메시지 앞부분이 다르다"$'\n'"기대: $want"$'\n'"실제: $got"
case "$got" in *"<https://github.com/o/r/actions/runs/1|실행 로그>"*) ;; *) fail "차이 있음: 실행 로그 링크가 없다" ;; esac
[ "$(jq -r '.attachments[0].color' "$WORK/payload")" = danger ] || fail "차이 있음: 색이 danger 가 아니다"

# 확인 자체가 실패하면(출력 없음, JSON 아님, 차이 없는데 실패) 확인 실패로 알린다. 조용히 넘어가지 않는다.
for case_ in '<없음>' '' 'Monitoring apply stopped: GET /api/folders/x failed with HTTP 401' "$same"; do
  run "$case_" 'https://hooks.slack.test/x'
  [ "$(cat "$WORK/status")" = 0 ] || fail "확인 실패($case_): 종료 코드 $(cat "$WORK/status")"
  case "$(text)" in ":rotating_light: *Grafana Cloud 설정 확인 실패*"*"<https://github.com/o/r/actions/runs/1|실행 로그>"*) ;;
    *) fail "확인 실패($case_): 메시지가 다르다: $(text)" ;; esac
done

# Slack 이 거절하면 실패로 끝나 알림을 조용히 잃지 않는다.
CURL_FAIL=1 run "$drift" 'https://hooks.slack.test/x'
[ "$(cat "$WORK/status")" != 0 ] || fail "Slack 거절: 성공으로 끝났다"

if [ "$failures" -gt 0 ]; then
  echo "grafana-drift-notify-test: $failures 건 실패"
  exit 1
fi
echo "grafana-drift-notify-test: 모두 통과"
