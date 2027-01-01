#!/usr/bin/env bash
# 배포가 읽는 저장소 변수가 모두 있는지 굽기 전에 본다. 없는 변수는 빈 값으로 읽혀 오류 수집이나 통계가 꺼진 웹이 조용히 나간다.
# deploy.yml 의 guard 가 부른다. 저장소 변수 이름은 <DEV|PROD>_<아래 이름>이다(docs/deploy/DEPLOY-HOME.md §3).
#
#   env: VAR_PREFIX(DEV 또는 PROD)와 아래 이름의 값
set -euo pipefail
required=(HOME_PUBLIC_URL NEXT_PUBLIC_SITE_URL SENTRY_DSN_WEB OPS_HOST OPS_ADS_HOSTS)
# dev 에는 PostHog 프로젝트를 두지 않아 키가 없어도 된다.
[ "$VAR_PREFIX" != PROD ] || required+=(POSTHOG_KEY_WEB)

missing=()
for key in "${required[@]}"; do [ -n "${!key:-}" ] || missing+=("${VAR_PREFIX}_$key"); done
if [ "${#missing[@]}" -gt 0 ]; then
  echo "::error::저장소 변수가 없다: ${missing[*]} — Settings → Secrets and variables → Actions → Variables 에 만든다" >&2
  exit 1
fi
if [[ ! "$HOME_PUBLIC_URL" =~ ^https://[a-zA-Z0-9.-]+/?$ ]]; then
  echo "::error::저장소 변수 ${VAR_PREFIX}_HOME_PUBLIC_URL 은 https://호스트 꼴이어야 한다" >&2
  exit 1
fi
echo "✔ ${VAR_PREFIX}_ 저장소 변수 ${#required[@]}개가 있다"
