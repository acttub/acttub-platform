#!/usr/bin/env bash
# Deploy workflow 의 입력 검증. GITHUB_OUTPUT 에 홈서버 환경과 이미지 이름(웹은 앞부분)을 한 번만 정한다.
set -euo pipefail
fail() { echo "::error::$*" >&2; exit 1; }
resolved="${INPUT_ENV:-}"
if [ -z "$resolved" ]; then
  case "${GITHUB_REF:-}" in
    refs/heads/main) resolved=prod ;;
    refs/heads/dev) resolved=dev ;;
    *) fail "자동 배포 브랜치는 main 또는 dev 여야 한다" ;;
  esac
fi
case "$resolved" in dev|prod) ;; *) fail "배포 환경은 dev 또는 prod 여야 한다" ;; esac
# ref 가 잘못돼도 실패 알림에는 선택한 환경을 남긴다.
echo "environment=$resolved" >> "$GITHUB_OUTPUT"
# 저장소 변수 이름의 앞부분이다(DEV_HOME_PUBLIC_URL). 무료 요금제의 비공개 저장소에는 GitHub 배포 환경의 변수가 없다.
echo "var_prefix=$(printf '%s' "$resolved" | tr '[:lower:]' '[:upper:]')" >> "$GITHUB_OUTPUT"
if [ "$resolved" = prod ] && [ "${GITHUB_REF:-}" != refs/heads/main ]; then
  fail "운영 배포는 main 브랜치에서만 실행할 수 있다 — --ref main 으로 실행한다"
fi
[[ "${GITHUB_SHA:-}" =~ ^[0-9a-f]{40}$ ]] || fail "GITHUB_SHA 는 40자 커밋 SHA 여야 한다"
# GHCR 의 새 패키지는 만들 때의 저장소를 따라 공개나 비공개가 되고, 공개한 것은 비공개로 되돌릴 수 없다. 그래서 비공개용 이름은
# 저장소가 비공개일 때만 쓴다. 공개일 때 쓰면 그 이름이 공개로 굳는다. 옛 공개 패키지를 지울 때 이 갈래도 지운다.
case "${REPO_PRIVATE:-}" in
  true) prefix=ghcr.io/acttub/acttub-home ;;
  false) prefix=ghcr.io/acttub/acttub-platform ;;
  *) fail "REPO_PRIVATE 는 true 또는 false 여야 한다" ;;
esac
# 태그는 커밋이 아니라 그 이미지에 들어가는 입력의 지문이다(deploy/image-tag.sh). 입력이 그대로면 GHCR 에 있어 굽지 않고, 서버도
# 같은 이미지라 컨테이너를 그대로 둔다. 워크플로는 GITHUB_SHA 를 체크아웃하므로 HEAD 가 그 커밋이다. 웹은 환경의 굽는 값도 세야
# 해서 그 값이 보이는 build_web 이 image_prefix 로 이름을 짓는다.
tag() { (cd "$(dirname "$0")/.." && deploy/image-tag.sh "$1") || fail "$1 이미지 태그를 정하지 못했다"; }
api_tag="$(tag api)"
backup_tag="$(tag backup)"
pron_tag="$(tag pron)"
{
  echo "image_prefix=$prefix"
  echo "api_image=$prefix/api:$api_tag"
  echo "backup_image=$prefix/backup:$backup_tag"
  echo "pron_image=$prefix/pron:$pron_tag"
} >> "$GITHUB_OUTPUT"
echo "배포 환경: $resolved / 경로: home / ref: $GITHUB_REF"
