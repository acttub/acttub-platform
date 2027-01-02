#!/usr/bin/env bash
# Slack 웹훅으로 글 하나를 보낸다. 웹훅이 비면(시크릿이 없는 포크 등) 건너뛰고 성공한다. Slack 이 거절하면 실패한다.
# 테스트는 이 스크립트를 부르는 grafana-drift-notify-test.sh·dev-merge-digest-test.sh·actions-usage-alert-test.sh 가 함께 한다.
#   <글> | WEBHOOK=<주소> slack-post.sh [색]     색(danger·good·#rrggbb)을 주면 그 색의 띠를 붙인다
set -euo pipefail

if [ -z "${WEBHOOK:-}" ]; then
  echo "Slack 웹훅 미설정 — 통지를 건너뜁니다."
  cat > /dev/null # 읽지 않고 끝내면 글을 보내던 앞 명령이 끊긴 파이프로 실패한다
  exit 0
fi

jq -Rs --arg color "${1:-}" 'rtrimstr("\n")
  | if $color == "" then {text: .} else {attachments: [{color: $color, text: ., mrkdwn_in: ["text"]}]} end' \
  | curl -sS --fail-with-body --max-time 20 -X POST -H 'Content-type: application/json' --data @- "$WEBHOOK"
echo
