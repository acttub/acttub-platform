#!/usr/bin/env bash
# 전날(한국 시각 00:00~24:00) dev 로 머지된 PR 을 Slack 웹훅 하나로 모아 보낸다. 머지가 없으면 보내지 않는다.
# dev-merge-digest.yml 이 매일 09:00 KST 에 부른다. 테스트는 dev-merge-digest-test.sh.
#   env: WEBHOOK(비면 건너뜀), GH_TOKEN, GITHUB_REPOSITORY, DAY(YYYY-MM-DD, 없으면 한국 시각의 어제)
set -euo pipefail

if [ -z "${WEBHOOK:-}" ]; then
  echo "SLACK_WEBHOOK_DEV_NEWS 미설정 — 통지를 건너뜁니다."
  exit 0
fi

day="${DAY:-$(TZ=Asia/Seoul date -d yesterday +%F)}"
prs="$(gh pr list --repo "$GITHUB_REPOSITORY" --base dev --state merged --limit 100 \
  --search "merged:${day}T00:00:00+09:00..${day}T23:59:59+09:00" \
  --json number,title,url,author,mergedAt)"

if [ "$(jq length <<< "$prs")" -eq 0 ]; then
  echo "${day} dev 머지 없음 — 통지하지 않습니다."
  exit 0
fi

# Slack mrkdwn 은 & < > 를 링크 문법에 쓰므로 제목은 이스케이프한다. 작성자는 @ 없이 GitHub 아이디만 적어 아무도 부르지 않는다.
jq --arg day "$day" '
  def esc: gsub("&"; "&amp;") | gsub("<"; "&lt;") | gsub(">"; "&gt;");
  sort_by(.mergedAt)
  | {text: ([":package: *\($day) dev 머지* \(length)건"]
      + map("• <\(.url)|#\(.number) \(.title | esc)> · \(.author.login)") | join("\n"))}' <<< "$prs" \
  | curl -sS --fail-with-body -X POST -H 'Content-type: application/json' --data @- "$WEBHOOK"
echo
