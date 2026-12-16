#!/usr/bin/env bash
# grafana-drift.yml 의 Cloud 설정 확인(apply.py check)이 실패하면 #운영-장애 웹훅으로 알린다.
# check 가 남긴 JSON 에 차이가 있으면 다른 항목을, 없거나 읽을 수 없으면 확인 자체가 실패했다고 보낸다.
# 테스트는 grafana-drift-notify-test.sh.
#   인자: check 의 표준 출력을 받은 파일. env: WEBHOOK(비면 건너뜀), RUN_URL
set -euo pipefail

if [ -z "${WEBHOOK:-}" ]; then
  echo "SLACK_WEBHOOK_OPS_ALERT 미설정 — 통지를 건너뜁니다."
  exit 0
fi

# 값이 있는 항목만 한 줄씩 적는다. 목록은 uid·이름을 붙이고, 참·거짓 항목(folder, template)은 이름만 적는다.
# 차이가 하나도 없거나 JSON 이 아니면 jq 가 실패해 확인 실패 문구로 간다.
if lines="$(jq -er '
    def esc: gsub("&"; "&amp;") | gsub("<"; "&lt;") | gsub(">"; "&gt;");
    [to_entries[]
     | select(.value | if type == "array" then length > 0 else . == true end)
     | "• \(.key)" + (if (.value | type) == "array" then ": " + (.value | map(tostring | esc) | join(", ")) else "" end)]
    | select(length > 0) | join("\n")' "$1" 2>/dev/null)"; then
  text=":warning: *Grafana Cloud 설정이 레포와 다름*"$'\n'"${lines}"$'\n'"머지 뒤 apply 를 빠뜨렸거나 화면에서 고친 것이다. \`apply.py diff\` 로 보고 \`apply\` 로 맞춘다(docs/deploy/MONITORING-CLOUD.md). <${RUN_URL}|실행 로그>"
else
  text=":rotating_light: *Grafana Cloud 설정 확인 실패* — 토큰 만료·권한·Grafana 응답 문제일 수 있다. <${RUN_URL}|실행 로그>의 오류 줄을 본다."
fi
jq -n --arg t "$text" '{attachments:[{color:"danger", text:$t, mrkdwn_in:["text"]}]}' \
  | curl -sS --fail-with-body -X POST -H 'Content-type: application/json' --data @- "$WEBHOOK"
echo
