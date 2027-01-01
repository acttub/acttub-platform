#!/usr/bin/env bash
# 명령 하나를 GHCR 에 로그인한 채 돌린다. 저장소가 비공개면 이미지도 비공개라 서버가 로그인해야 받는다.
# 토큰은 표준 입력으로 받는다. 명령줄에 쓰면 서버의 프로세스 목록에 보인다. 로그인 정보는 이 실행만의 임시 폴더에 두고, 명령이
# 실패하거나 연결이 끊겨도 지운다. 서버의 ~/.docker 는 건드리지 않는다.
#
#   <토큰을 내는 명령> | ssh <서버> "cd /svc/acttub/dev && ./with-ghcr-login.sh <GitHub 아이디> ./deploy.sh …"
set -euo pipefail
# shellcheck source=deploy/home/lib.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib.sh"
[ "$#" -ge 2 ] || fail "사용법: with-ghcr-login.sh <GitHub 아이디> <명령> [인자...] — 토큰은 표준 입력으로 준다"
user="$1"; shift
token=""
IFS= read -r token || [ -n "$token" ] || fail "표준 입력에 GHCR 토큰이 없다"

DOCKER_CONFIG="$(mktemp -d "${TMPDIR:-/tmp}/ghcr-login.XXXXXX")"
export DOCKER_CONFIG
forget_login() { rm -rf "$DOCKER_CONFIG"; }
on_exit_run forget_login
printf '%s' "$token" | docker login ghcr.io -u "$user" --password-stdin >/dev/null || fail "GHCR 로그인이 실패했다"
unset token
"$@" < /dev/null
