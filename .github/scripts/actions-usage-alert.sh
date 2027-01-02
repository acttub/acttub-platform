#!/usr/bin/env bash
# 이번 달 GitHub Actions 사용량이 ALERT_USD 를 넘으면 Slack 에 알린다. 무료 몫(월 12달러)을 다 쓰면 카드가 없어 배포와 이 알림까지
# 함께 멈추므로 그 전에 알린다. dev-merge-digest.yml 이 매일 부르고, 넘은 동안은 날마다 한 번씩 온다.
# 조직의 저장소를 모두 더한다(무료 몫을 같이 쓴다). 파일 보관은 무료 몫이 따로라 빼고 러너 시간만 센다.
# 테스트는 actions-usage-alert-test.sh.
#   env: GH_TOKEN(조직 Administration 읽기. 비면 건너뜀), WEBHOOK, ORG, ALERT_USD
#        COUNT_FROM(YYYY-MM-DD, 저장소를 비공개로 바꾼 UTC 날짜. 공개일 때 쓴 것은 무료 몫에서 나가지 않는데 기록에는 같은 금액으로
#        남는다. 비면 이번 달을 모두 센다)
#        TODAY(YYYY-MM-DD, 없으면 UTC 의 오늘. 사용량 기록의 날짜가 UTC 다)
set -euo pipefail

if [ -z "${GH_TOKEN:-}" ]; then
  echo "사용량을 읽을 토큰 미설정 — 건너뜁니다."
  exit 0
fi

post() { "$(dirname "${BASH_SOURCE[0]}")/slack-post.sh" danger; }

today="${TODAY:-$(date -u +%F)}"
month=$((10#${today:5:2}))
if ! used="$(gh api "/organizations/${ORG}/settings/billing/usage?year=${today:0:4}&month=${month}" \
  | jq -er --arg from "${COUNT_FROM:-}" '[.usageItems[]
      | select(.product == "actions" and .unitType == "Minutes" and .date[0:10] >= $from) | .grossAmount] | add // 0')"; then
  echo ":warning: GitHub Actions 사용량을 읽지 못했습니다. 비밀값 \`ACTIONS_USAGE_TOKEN\`이 만료됐는지 확인해 주세요." | post
  exit 1
fi

printf '%s월 사용량 %.2f달러(알림 기준 %s달러)\n' "$month" "$used" "$ALERT_USD"
if jq -en --argjson used "$used" --argjson alert "$ALERT_USD" '$used > $alert' > /dev/null; then
  printf ':warning: *GitHub Actions를 이번 달 %.1f달러어치 썼습니다.* 무료 12달러를 다 쓰면 다음 달까지 배포와 검사가 멈추고 Slack 배포 알림도 오지 않습니다. 꼭 필요한 배포만 해 주세요.\n' "$used" | post
fi
