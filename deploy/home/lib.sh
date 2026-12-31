# deploy.sh 와 restore-db.sh 가 함께 쓰는 것. 두 스크립트가 자기 옆의 이 파일을 읽는다(워크플로가 함께 보낸다).
# shellcheck shell=bash

step() { printf '▶ %s\n' "$*"; }
fail() { printf '✗ %s\n' "$*" >&2; exit 1; }

RELEASE_FILE=release.env
compose() { docker compose --env-file .env --env-file "$RELEASE_FILE" "$@"; }

# 컨테이너 하나의 health(healthcheck 가 없으면 상태).
state_of() { docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$1"; }

# up_wait [--remove-orphans] <서비스...> — compose up --wait 로 띄우고, 돌아온 뒤 서비스마다 도는 컨테이너가 모두 healthy
# (healthcheck 가 없으면 running)인지 직접 본다. Compose 5.1.3(CI 러너)은 --wait-timeout 이 끝날 때 아직 starting 인 서비스를
# 두고도 가끔 0 으로 끝난다(SOMA-1397). 종료 코드만 믿으면 healthy 가 못 된 서비스를 둔 채 초록이다.
up_wait() {
  local orphans=() svc ids id
  if [ "$1" = --remove-orphans ]; then orphans=(--remove-orphans); shift; fi
  compose up -d --no-deps ${orphans[@]+"${orphans[@]}"} --wait --wait-timeout "$WAIT_SECONDS" "$@" || return 1
  for svc in "$@"; do
    ids="$(compose ps -q "$svc")" && [ -n "$ids" ] || return 1
    for id in $ids; do
      case "$(state_of "$id")" in healthy|running) ;; *) return 1 ;; esac
    done
  done
}

# lock_env — 한 환경에서 배포와 복원이 겹치지 않게 한다. 잠금은 스크립트가 어떻게 끝나든 운영체제가 푼다. macOS 에는 flock 이 없다.
lock_env() {
  command -v flock >/dev/null || return 0
  exec 9> .deploy.lock
  flock -n 9 || fail "이 환경에서 다른 배포나 복원이 돌고 있다 — 끝난 뒤 다시 한다: $PWD"
}

# on_exit_run <함수> — 어떻게 끝나든 <함수> <종료 코드> 를 부르고 그 코드로 끝낸다. 신호를 exit 로 바꾸지 않으면 bash 는 SSH 가
# 끊겨(HUP·PIPE) 죽을 때 EXIT 처리에 종료 코드 0 을 준다. 되돌리는 동안에는 신호를 무시하고, 연결이 끊겨 끝났으면 출력을
# 파일로 돌린다 — 닫힌 출력에 쓰는 docker 가 되돌리기 도중에 죽지 않게.
on_exit_run() {
  exit_handler="$1"
  trap 'exit_status=$?; trap "" HUP INT PIPE TERM; set +e
    case "$exit_status" in 129|141) exec >> disconnected.log 2>&1; date ;; esac
    "$exit_handler" "$exit_status"; exit "$exit_status"' EXIT
  trap 'exit 129' HUP
  trap 'exit 130' INT
  trap 'exit 141' PIPE
  trap 'exit 143' TERM
}
