#!/usr/bin/env bash
# deploy.sh 의 입력 및 실패 전파를 docker 명령 경계에서 검증한다. 실제 스택과 무중단 전환은 smoke.sh 가 검증한다.
# 가짜 docker 는 컨테이너를 상태 디렉토리의 파일 하나로 흉내 낸다(서비스·설정 해시·health·이름).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir "$WORK/bin"
cat > "$WORK/bin/docker" <<'MOCK'
#!/usr/bin/env bash
set -euo pipefail
S="$TEST_STATE"
call() { echo "$*" >> "$TEST_CALLS"; }
field() { [ -f "$S/$1" ] && sed -n "${2}p" "$S/$1"; }   # 1 서비스 · 2 해시 · 3 health · 4 이름
ids_of() { local f; for f in "$S"/*; do [ -f "$f" ] && [ "$(sed -n 1p "$f")" = "$1" ] && echo "${f##*/}"; done; true; }
create() {  # <서비스> <해시> <health>
  local n=$(( $(cat "$S/.seq" 2>/dev/null || echo 0) + 1 ))
  echo "$n" > "$S/.seq"
  printf '%s\n%s\n%s\n%s\n%s\n' "$1" "$2" "$3" "proj-$1-$n" "${TEST_IMAGE_ID:-image-v1}" > "$S/$1$n"
}
case "$1" in
  image)
    case "$2" in
      # -f 의 형식으로 무엇을 묻는지 가른다 — 이미지 ID, 또는 이미지에 구운 환경(커밋).
      inspect)
        case "$4" in
          *Config.Env*) printf 'PATH=/usr/bin\n%s\n' "${TEST_IMAGE_ENV-RENDER_GIT_COMMIT=0123456789abcdef}" ;;
          *) echo "${TEST_IMAGE_ID:-image-v1}" ;;
        esac ;;
      ls) [ "${TEST_IMAGE_LS_FAILURE:-false}" != true ] && printf '%s\n' ${TEST_IMAGES:-} ;;
      rm) echo "image rm $3" >> "$TEST_CALLS"; [ "$3" != "${TEST_IMAGE_IN_USE:-}" ] ;;
      *) exit 2 ;;
    esac
    exit ;;
  inspect)
    case "$3" in
      *Health.Log*) printf '.env 에 ops 값이 없다: OPS_GITHUB_TOKEN\nconnect postgres://db-user:db-secret@db\n' ;;
      *ExitCode*) echo 'exited, 종료 코드 1, 메모리 초과 false' ;;
      *Health*) field "$4" 3 ;;
      *.Name*) echo "/$(field "$4" 4)" ;;
      *.Image*) field "$4" 5 ;;
      *config-hash*) field "$4" 2 ;;
      *) exit 2 ;;
    esac
    exit ;;
  login)
    cat > "$DOCKER_CONFIG/config.json"
    printf '%s\n' "$DOCKER_CONFIG" > "$S/.login-dir"; call "login $2 $4"
    [ "${TEST_LOGIN_FAILURE:-false}" != true ]; exit ;;
  rm) shift; [ "$1" != -f ] || shift; call "rm $*"; for id in "$@"; do rm -f "$S/$id"; done; exit ;;
  stop) call "stop $2"; exit ;;
  logs) printf 'user=someone@example.com\ncom.zaxxer.hikari.pool.HikariPool$PoolInitializationException: password for "db-user"\n'; exit ;;
  compose) shift ;;
  *) exit 2 ;;
esac
while [ "${1:-}" = --env-file ]; do shift 2; done
case "${1:-}" in
  version) exit 0 ;;
  config)
    [ "${TEST_CONFIG_FAILURE:-false}" != true ] || exit 1
    # --hash 는 proxy 의 라벨 비교에만, 서비스 하나의 config 출력은 api·web 의 지문(deploy.sh 가 cksum)에 쓰인다.
    if [ "${2:-}" = --hash ]; then echo "$3 ${TEST_PROXY_HASH:-p1}"; exit; fi
    if [ "${2:-}" != --no-env-resolution ]; then
      # 실제 compose 처럼 depends_on 의 서비스 블록도 함께 낸다(web 은 api 에 기댄다). 지문은 그 서비스 자신의 블록만 센다.
      printf 'services:\n  api:\n    test: %s\n' "${TEST_HASH:-h1}"
      [ "$2" != web ] || printf '  web:\n    test: %s\n' "${TEST_WEB_HASH:-${TEST_HASH:-h1}}"
      printf 'networks:\n  default:\n    name: proj_default\n'
      exit
    fi
    printf 'api\nweb\ndb\nproxy\ncloudflared\n'
    [ "${TEST_BACKUP_ACTIVE:-false}" != true ] || echo backup
    [ "${TEST_PRON_ACTIVE:-false}" != true ] || echo pron
    [ "${TEST_OPS_ACTIVE:-false}" != true ] || echo ops ;;
  # TEST_PULL_FAILURE 번째까지의 pull 은 실패한다(GHCR 시간 초과). run_deploy 가 배포마다 횟수를 0 으로 돌린다.
  pull)
    call "$*"
    n=$(( $(cat "$S/.pull" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$S/.pull"
    [ "$n" -gt "${TEST_PULL_FAILURE:-0}" ] ;;
  up)
    call "$*"
    svc="${!#}"
    # --wait 가 0 으로 끝난 뒤 남는 health. TEST_STARTING 의 서비스는 starting 그대로다 — Compose 5.1.3 은 --wait-timeout 이
    # 끝날 때 아직 starting 인 서비스를 두고도 가끔 0 으로 끝난다(SOMA-1397).
    left() { if [ "$1" = "${TEST_STARTING:-}" ]; then echo starting; else echo healthy; fi; }
    # db·cloudflared·프로필 서비스는 컨테이너 하나를 <서비스>0 으로 둔다 — .seq 를 쓰지 않아 api·web 의 번호가 그대로다.
    settle() {
      local a skip=false
      shift
      for a in "$@"; do
        if $skip; then skip=false
        elif [ "$a" = --wait-timeout ]; then skip=true
        elif [[ "$a" != -* ]]; then printf '%s\n-\n%s\nproj-%s-0\nimage-v1\n' "$a" "$(left "$a")" "$a" > "$S/${a}0"
        fi
      done
    }
    case "$svc" in
      api|web)
        [ "${TEST_UP_FAILURE:-false}" != true ] || exit 1
        # Compose 2.38 처럼 env_file 이 있는 서비스는 라벨이 config --hash 와 다르게 남는다 — deploy.sh 가 라벨에 기대면 걸린다.
        create "$svc" "label-${TEST_HASH:-h1}" "${TEST_NEW_HEALTH:-healthy}" ;;
      proxy) rm -f "$S"/proxy*; create proxy "${TEST_PROXY_HASH:-p1}" "$(left proxy)" ;;
      cloudflared) [ "${TEST_TUNNEL_FAILURE:-false}" != true ] && settle "$@" ;;
      # 넘긴 뒤의 backup 단계만 --remove-orphans 를 쓴다(3단계의 db 와 가른다).
      *) { [[ " $* " != *" --remove-orphans "* ]] || [ "${TEST_PROFILE_FAILURE:-false}" != true ]; } && settle "$@" ;;
    esac ;;
  ps)
    if [ "${2:-}" = --services ]; then
      [ "$*" = 'ps --services --status running --status restarting' ] || exit 2
      [ "${TEST_RUNNING_FAILURE:-false}" != true ] || exit 1
      if [ -f "$S/.running-asked" ]; then printf '%s\n' ${TEST_RUNNING_LATER-${TEST_RUNNING:-}}; else : > "$S/.running-asked"; printf '%s\n' ${TEST_RUNNING:-}; fi
      exit
    fi
    [ "${TEST_PS_FAILURE:-false}" != true ] || exit 1
    [ "${2:-}" = -a ] && shift
    if [ "${2:-}" = -q ]; then ids_of "$3"; fi ;;
  exec)
    call "$*"
    svc="$3"; shift 3
    if [ "$svc" = api ]; then
      # 진짜 compose 처럼 release.env 의 값을 보여 준다. 연습 알림만 컨테이너 이름이 다르다.
      key="$2"
      case "$key" in ACTTUB_PRACTICE_REMINDER_ENABLED) echo '.env 의 값'; exit ;; PRACTICE_REMINDER_ENABLED) key="ACTTUB_$key" ;; esac
      [ -z "${TEST_SWITCH_VALUE:-}" ] || { printf '%s\n' "$TEST_SWITCH_VALUE"; exit; }
      [ "${TEST_SWITCH_MISSING:-false}" != true ] || exit 1
      sed -n "s/^$key=//p" release.env
    else
      case "$1" in
        pgrep) echo 11 ;;
        nginx)
          # 배포 중 SSH 가 끊긴 것을 흉내 낸다 — 이 docker 를 부른 deploy.sh 에 HUP 을 보낸다.
          if [ "${TEST_HUP:-false}" = true ] && [ "$4" = -t ]; then kill -HUP "$PPID"; fi
          [ "$4" != -s ] || cp proxy/nginx.conf "$S/.nginx-conf"
          [ "${TEST_NGINX_FAILURE:-false}" != true ] ;;
        wget) [ "${TEST_STATUS:-200}" = 200 ] && printf '{"status":"ok","commit":"%s"}' "${TEST_COMMIT:-0123456}" ;;
        sh)
          if [[ "${3:-}" == *"kill -0"* ]]; then
            # 드레인 확인 — TEST_WORKERS_ALIVE 번까지는 옛 worker 가 아직 살아 있다고 답한다(처리 중인 요청이 있다).
            [ "${TEST_DRAIN_FAILURE:-false}" != true ] || exit 1
            n=$(( $(cat "$S/.sh" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$S/.sh"
            if [ "$n" -le "${TEST_WORKERS_ALIVE:-0}" ]; then echo busy; else echo done; fi
          fi ;;  # reload 확인 — 새 worker 만 손님을 받는다
        *) exit 2 ;;
      esac
    fi ;;
  logs) : ;;
  *) exit 2 ;;
esac
MOCK
chmod +x "$WORK/bin/docker"
mkdir "$WORK/state" "$WORK/proxy"
printf 'services: {}\n' > "$WORK/compose.yml"
printf '# test\n' > "$WORK/proxy/nginx.conf"
printf 'COMPOSE_PROFILES=edge\n' > "$WORK/.env"
ARGS=()
DEPLOY_SH="$ROOT/deploy/home/deploy.sh"
# GitHub 러너는 SIGPIPE 를 무시한 채 셸을 띄우고, 무시된 신호는 bash 가 trap 하지 못한다. SSH 로 뜬 셸처럼 기본값으로 되돌려 부른다.
PIPE_DEFAULT='import os, signal, sys; signal.signal(signal.SIGPIPE, signal.SIG_DFL); os.execvp(sys.argv[1], sys.argv[1:])'
run_deploy() {
  rm -f "$WORK/state/.pull" "$WORK/state/.running-asked"
  (cd "$WORK" && env PATH="$WORK/bin:$PATH" TEST_CALLS="$WORK/calls" TEST_STATE="$WORK/state" \
    API_IMAGE=example/api:0123456 WEB_IMAGE=example/web:0123456 \
    BACKUP_IMAGE= PRON_IMAGE= OPS_IMAGE= DEPLOY_PULL_POLICY=missing DEPLOY_WAIT_SECONDS=180 DEPLOY_PULL_RETRY_SECONDS=0 DEPLOY_SWITCHES= DEPLOY_CPU_SHARES= "$@" \
    python3 -c "$PIPE_DEFAULT" "$DEPLOY_SH" ${ARGS[@]+"${ARGS[@]}"}) > "$WORK/log" 2>&1
}
success() { run_deploy "$@" || { cat "$WORK/log"; exit 1; }; }
failure() { if run_deploy "$@"; then cat "$WORK/log"; echo "deploy.sh 가 잘못된 입력/실패를 허용했다: $*"; exit 1; fi; }
# containers <서비스> → 그 서비스의 가짜 컨테이너 ID 목록(한 줄)
containers() { (cd "$WORK/state" && for f in *; do [ -f "$f" ] && [ "$(sed -n 1p "$f")" = "$1" ] && printf '%s ' "$f"; done; true); }
active() { sed -n "s/^map [$]host [$]$1_upstream { default \([^: ;]*\):.*/\1/p" "$WORK/proxy/active.conf"; }

failure API_IMAGE=$'example/api:tag\nADMIN_OPS_TOKEN=oops'
failure WEB_IMAGE='example/web:tag with spaces'
failure DEPLOY_WAIT_SECONDS=0
failure DEPLOY_WAIT_SECONDS=oops
failure DEPLOY_PULL_POLICY=never
failure DEPLOY_PULL_RETRY_SECONDS=oops
for switches in INVITE_ENABLED=invalid INVITE_ENABLED= INVITE_ENABLED 'INVITE_ENABLED=true,X_ENABLED=true' API_IMAGE=true \
  $'INVITE_ENABLED=true\nAPI_IMAGE=oops' 'INVITE_ENABLED=true *'; do
  failure DEPLOY_SWITCHES="$switches"
  grep -q 'DEPLOY_SWITCHES 는' "$WORK/log"
done
failure DEPLOY_CPU_SHARES=oops
failure DEPLOY_CPU_SHARES=0
printf 'previous-release\n' > "$WORK/release.env"
failure TEST_BACKUP_ACTIVE=true
grep -qx previous-release "$WORK/release.env"
failure TEST_PRON_ACTIVE=true
grep -q 'pron 프로필에는 4번째 인자 또는 PRON_IMAGE 가 필요하다' "$WORK/log"
grep -qx previous-release "$WORK/release.env"
failure TEST_PRON_ACTIVE=true PRON_IMAGE='example/pron:tag with spaces'
failure TEST_OPS_ACTIVE=true
grep -q 'ops 프로필에는 5번째 인자 또는 OPS_IMAGE 가 필요하다' "$WORK/log"
grep -qx previous-release "$WORK/release.env"
failure TEST_OPS_ACTIVE=true OPS_IMAGE='example/ops:tag with spaces'
ARGS=(example/api:0123456 example/web:0123456 '' '' example/ops:0123456 extra)
failure
grep -q '다섯까지 받는다' "$WORK/log"
ARGS=()
failure TEST_CONFIG_FAILURE=true
grep -qx previous-release "$WORK/release.env"
# 컨테이너를 만들기 전의 실패도 release.env 를 직전 것으로 되돌린다. pull 은 세 번까지 시도한 뒤 멈춘다.
: > "$WORK/calls"
failure TEST_PULL_FAILURE=3
[ "$(grep -c '^pull ' "$WORK/calls")" = 3 ]
grep -q '이미지를 3번 받지 못했다' "$WORK/log"
grep -qx previous-release "$WORK/release.env"
! grep -q '^up ' "$WORK/calls" || exit 1
failure TEST_UP_FAILURE=true
grep -qx previous-release "$WORK/release.env"
# 커밋은 인자가 아니라 api 이미지에서 읽는다. 구운 커밋이 없는 이미지는 컨테이너를 만들기 전에 멈추고 release.env 를 되돌린다.
: > "$WORK/calls"
failure TEST_IMAGE_ENV=
grep -q 'api 이미지에 구워진 커밋(RENDER_GIT_COMMIT)이 없다' "$WORK/log"
grep -qx previous-release "$WORK/release.env"
! grep -q '^up -d --no-deps.* api$' "$WORK/calls" || exit 1
# 이전 사용법(deploy.sh <sha> <api> <web>)처럼 커밋을 첫 인자로 주면 이미지로 읽지 않고 멈춘다.
failure API_IMAGE=0123456789abcdef
grep -q '커밋 sha 는 받지 않는다' "$WORK/log"
[ -z "$(containers api)" ] || exit 1
# 첫 배포: 옛 판이 없으니 바로 만들고, proxy 를 새로 띄운다(reload 할 것이 없다).
: > "$WORK/calls"
success
grep -qx 'pull --policy missing api web' "$WORK/calls"
! grep -q '^BACKUP_IMAGE=' "$WORK/release.env" || exit 1
# 배포마다 바뀌는 커밋은 release.env 에 쓰지 않는다 — api 이미지가 담는다.
! grep -q -e '^RENDER_GIT_COMMIT=' -e '^SENTRY_RELEASE=' "$WORK/release.env" || exit 1
grep -q '✔ 배포 완료 — .* commit 0123456$' "$WORK/log"
[ ! -e "$WORK/release.env.prev" ] || exit 1
[ "$(active api)" = proj-api-1 ]
[ "$(active web)" = proj-web-2 ]
grep -q '^# config-hash api [0-9]*-[0-9]*$' "$WORK/proxy/active.conf"
grep -q '^up -d --no-deps --wait --wait-timeout 180 proxy$' "$WORK/calls"
! grep -q 'reload' "$WORK/calls" || exit 1
# 같은 설정으로 다시: 새 컨테이너 없이 reload 만 하고 아무것도 내리지 않는다(멱등).
: > "$WORK/calls"
success
[ "$(containers api)" = "api1 " ]
[ "$(containers web)" = "web2 " ]
! grep -q -- '--scale' "$WORK/calls" || exit 1
! grep -q '^stop ' "$WORK/calls" || exit 1
grep -q 'nginx -c /etc/nginx/acttub/nginx.conf -s reload' "$WORK/calls"
# 처음 pull 이 GHCR 시간 초과로 실패해도 다시 받아 배포를 이어 간다.
: > "$WORK/calls"
success TEST_PULL_FAILURE=1
[ "$(grep -c '^pull ' "$WORK/calls")" = 2 ]
grep -q '다시 받는다 (2/3번째 시도)' "$WORK/log"
grep -q '✔ 배포 완료' "$WORK/log"
[ "$(containers api)" = "api1 " ]
# 설정이 바뀌면 옆에 띄우고 → 넘기고 → 옛 worker 가 처리 중인 요청을 끝낸 뒤 → 옛 것을 내린다.
: > "$WORK/calls"
rm -f "$WORK/state/.sh"
success TEST_HASH=h2 TEST_WORKERS_ALIVE=2
grep -qx 'up -d --no-deps --no-recreate --scale api=2 api' "$WORK/calls"
grep -qx 'up -d --no-deps --no-recreate --scale web=2 web' "$WORK/calls"
[ "$(active api)" = proj-api-4 ]
[ "$(active web)" = proj-web-5 ]
grep -qx 'stop api1' "$WORK/calls"
grep -qx 'stop web2' "$WORK/calls"
# 터널은 옛 web 을 내리기 전에 맞춘다 — 망을 옮기는 배포에서 옛 cloudflared 는 옛 web 으로 직접 간다.
tunnel_at="$(grep -n -x 'up -d --no-deps --wait --wait-timeout 180 cloudflared' "$WORK/calls" | cut -d: -f1)"
stop_at="$(grep -n -x 'stop web2' "$WORK/calls" | cut -d: -f1)"
[ "$tunnel_at" -lt "$stop_at" ]
# 옛 worker 가 살아 있다고 답한 동안은 옛 컨테이너를 멈추지 않는다(드레인). 세 번째 물음에서야 끝났다고 답한다.
[ "$(grep -c '^exec -T proxy sh -c for p in' "$WORK/calls")" = 3 ]
drained_at="$(grep -n '^exec -T proxy sh -c for p in' "$WORK/calls" | tail -1 | cut -d: -f1)"
[ "$drained_at" -lt "$(grep -n -x 'stop api1' "$WORK/calls" | cut -d: -f1)" ]
# reload 뒤 손님을 받는 worker 가 모두 새 것임을 확인한 다음에 commit 을 대조한다.
reloaded_at="$(grep -n '^exec -T proxy sh -c old=' "$WORK/calls" | head -1 | cut -d: -f1)"
[ "$reloaded_at" -lt "$(grep -n '^exec -T proxy wget' "$WORK/calls" | head -1 | cut -d: -f1)" ]
# 넘긴 뒤 commit 이 다르면 proxy 를 옛 컨테이너로 되돌리고 새 것을 지우고 release.env 를 되돌린다.
cp "$WORK/release.env" "$WORK/committed-release.env"
: > "$WORK/calls"
rm -f "$WORK/state/.sh"
failure TEST_HASH=h3 TEST_COMMIT=fffffff TEST_IMAGES=example/api:aaaaaaa TEST_WORKERS_ALIVE=2
grep -q '✗.*commit.*다르다' "$WORK/log"
[ "$(active api)" = proj-api-4 ]
[ "$(active web)" = proj-web-5 ]
[ "$(containers api)" = "api4 " ]
[ "$(containers web)" = "web5 " ]
cmp "$WORK/committed-release.env" "$WORK/release.env"
! grep -q '^image rm' "$WORK/calls" || exit 1
! grep -q '^stop ' "$WORK/calls" || exit 1
# 역방향 reload도 새 요청의 전환과 진행 중 요청의 종료를 확인한 뒤 새 컨테이너를 지운다.
[ "$(grep -c '^exec -T proxy sh -c for p in' "$WORK/calls")" = 3 ]
# 새 컨테이너의 로그는 서버의 파일에만 남긴다. 배포 출력(공개된 Actions 기록)에는 파일 자리와 종료 상태, 오류 종류만 나온다.
grep -q 'someone@example.com' "$WORK/failed.log"
! grep -q -e 'someone@example.com' -e 'db-user' "$WORK/log" || { echo "배포 출력에 컨테이너 로그가 나왔다"; exit 1; }
grep -q "로그는 서버의 .*/failed.log" "$WORK/log"
grep -q 'exited, 종료 코드 1' "$WORK/log"
grep -q '오류 종류: com.zaxxer.hikari.pool.HikariPool$PoolInitializationException$' "$WORK/log"
[ -z "$(find "$WORK/failed.log" -perm +077 2>/dev/null || find "$WORK/failed.log" -perm /077)" ] || { echo "failed.log 를 다른 사용자가 읽을 수 있다"; exit 1; }
undo_drain_at="$(grep -n '^exec -T proxy sh -c for p in' "$WORK/calls" | tail -1 | cut -d: -f1)"
[ "$undo_drain_at" -lt "$(grep -n '^rm api6$' "$WORK/calls" | cut -d: -f1)" ]
failure TEST_HASH=h3 TEST_STATUS=503
[ "$(containers api)" = "api4 " ] || exit 1
# 새 컨테이너가 healthy 가 못 되면 넘기지 않는다 — proxy 를 건드리지 않고 옛 판이 그대로다.
for state in starting unhealthy; do
  : > "$WORK/calls"
  failure TEST_HASH=h3 TEST_NEW_HEALTH="$state" DEPLOY_WAIT_SECONDS=1
  grep -q 'healthy 가 되지 않았다' "$WORK/log"
  ! grep -q '^exec ' "$WORK/calls" || exit 1
  [ "$(containers api)" = "api4 " ]
  [ "$(active api)" = proj-api-4 ]
  cmp "$WORK/committed-release.env" "$WORK/release.env"
done
failure TEST_HASH=h3 TEST_NGINX_FAILURE=true
# 역방향 reload까지 실패하면 응답 중일 수 있는 새 판도 남겨 수동 복구할 수 있게 한다.
[ -f "$WORK/state/web5" ] && [ -f "$WORK/state/web15" ]
[ "$(containers web | wc -w | tr -d ' ')" = 2 ]
# 설정 검사에서 멈춰도 active.conf 는 옛 컨테이너를 가리켜야 한다 — 낡은 이름이 남으면 다음 배포가 응답 중인 판을 지운다.
[ "$(active api)" = proj-api-4 ]
[ "$(active web)" = proj-web-5 ]
failure TEST_PS_FAILURE=true
# 넘긴 뒤의 실패는 새 판을 되돌리지 않는다. 터널이 실패하면 옛 컨테이너가 남고, 다음 배포가 그것을 지운다.
failure TEST_HASH=h4 TEST_TUNNEL_FAILURE=true
grep -q '이미 새 판이다' "$WORK/log"
[ "$(active api)" = proj-api-16 ]
[ "$(containers api | wc -w | tr -d ' ')" = 2 ]
: > "$WORK/calls"
success TEST_HASH=h4 TEST_BACKUP_ACTIVE=true BACKUP_IMAGE=example/backup:0123456
grep -qx 'pull --policy missing api web backup' "$WORK/calls"
grep -qx 'BACKUP_IMAGE=example/backup:0123456' "$WORK/release.env"
grep -qx 'up -d --no-deps --wait --wait-timeout 180 cloudflared' "$WORK/calls"
grep -qx 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db backup' "$WORK/calls"
grep -qx 'rm api4' "$WORK/calls"
[ "$(containers api)" = "api16 " ]
[ "$(containers web)" = "web17 " ]
# 채점 서비스(pron 프로필): 이미지를 release.env 에 쓰고 함께 당기며, 새 api 가 응답한 뒤(9단계)에 바꾼다. 옛 트리 태그는 지운다.
PRON_TAG=example/pron:0123456789abcdef0123456789abcdef01234567
: > "$WORK/calls"
success TEST_HASH=h4 TEST_PRON_ACTIVE=true PRON_IMAGE="$PRON_TAG" \
  TEST_IMAGES="$PRON_TAG example/pron:89abcdef0123456789abcdef0123456789abcdef"
grep -qx 'pull --policy missing api web pron' "$WORK/calls"
grep -qx "PRON_IMAGE=$PRON_TAG" "$WORK/release.env"
pron_at="$(grep -n -x 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db pron' "$WORK/calls" | cut -d: -f1)"
[ "$pron_at" -gt "$(grep -n '^exec -T proxy wget' "$WORK/calls" | tail -1 | cut -d: -f1)" ]
[ "$(grep '^image rm' "$WORK/calls")" = 'image rm example/pron:89abcdef0123456789abcdef0123456789abcdef' ]
[ "$(containers api)" = "api16 " ]
# pron 프로필이 없는 환경은 이미지를 받아도 당기지도 띄우지도 않는다.
: > "$WORK/calls"
success TEST_HASH=h4 PRON_IMAGE="$PRON_TAG"
grep -qx 'pull --policy missing api web' "$WORK/calls"
! grep -q ' pron$' "$WORK/calls" || exit 1
# 운영 대시보드(ops 프로필): 워크플로처럼 5번째 인자로 받은 이미지를 release.env 에 쓰고 함께 당기며, 새 api 가 응답한 뒤(9단계)에
# 맞춘다. 같은 저장소의 옛 <env>-<지문> 태그는 지운다.
OPS_TAG=example/ops:dev-0123456789abcdef0123456789abcdef01234567
ARGS=(example/api:0123456 example/web:0123456 '' '' "$OPS_TAG")
: > "$WORK/calls"
success TEST_HASH=h4 TEST_OPS_ACTIVE=true \
  TEST_IMAGES="$OPS_TAG example/ops:dev-89abcdef0123456789abcdef0123456789abcdef example/ops:prod-89abcdef0123456789abcdef0123456789abcdef"
ARGS=()
grep -qx 'pull --policy missing api web ops' "$WORK/calls"
grep -qx "OPS_IMAGE=$OPS_TAG" "$WORK/release.env"
ops_at="$(grep -n -x 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db ops' "$WORK/calls" | cut -d: -f1)"
[ "$ops_at" -gt "$(grep -n '^exec -T proxy wget' "$WORK/calls" | tail -1 | cut -d: -f1)" ]
[ "$(grep '^image rm' "$WORK/calls")" = "$(printf 'image rm %s\n' example/ops:dev-89abcdef0123456789abcdef0123456789abcdef example/ops:prod-89abcdef0123456789abcdef0123456789abcdef)" ]
# 프로필 셋이 함께 켜지면 9단계가 한 번에 맞춘다.
: > "$WORK/calls"
success TEST_HASH=h4 TEST_BACKUP_ACTIVE=true TEST_PRON_ACTIVE=true TEST_OPS_ACTIVE=true \
  BACKUP_IMAGE=example/backup:0123456 PRON_IMAGE="$PRON_TAG" OPS_IMAGE="$OPS_TAG"
grep -qx 'pull --policy missing api web backup pron ops' "$WORK/calls"
grep -qx 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db backup pron ops' "$WORK/calls"
# ops 프로필이 없는 환경은 이미지를 받아도 당기지도 띄우지도 않는다.
: > "$WORK/calls"
success TEST_HASH=h4 OPS_IMAGE="$OPS_TAG"
grep -qx 'pull --policy missing api web' "$WORK/calls"
grep -qx "OPS_IMAGE=$OPS_TAG" "$WORK/release.env"
! grep -q ' ops$' "$WORK/calls" || exit 1
: > "$WORK/calls"
success TEST_HASH=h4 TEST_RUNNING='api db ops pron proxy web' PRON_IMAGE="$PRON_TAG" OPS_IMAGE="$OPS_TAG"
grep -qx 'pull --policy missing api web pron ops' "$WORK/calls"
grep -qx 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db pron ops' "$WORK/calls"
grep -qx '  pron — 프로필은 꺼져 있지만 떠 있어 이번 판으로 맞춘다' "$WORK/log"
: > "$WORK/calls"
success TEST_HASH=h4 TEST_RUNNING='api db ops pron proxy web' TEST_RUNNING_LATER='api db ops proxy web' \
  PRON_IMAGE="$PRON_TAG" OPS_IMAGE="$OPS_TAG"
grep -qx 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db ops' "$WORK/calls"
grep -qx '  pron — 배포 중에 내려져 다시 띄우지 않는다' "$WORK/log"
: > "$WORK/calls"
success TEST_HASH=h4 TEST_BACKUP_ACTIVE=true TEST_RUNNING='api backup db pron proxy web' \
  BACKUP_IMAGE=example/backup:0123456 PRON_IMAGE="$PRON_TAG"
grep -qx 'pull --policy missing api web backup pron' "$WORK/calls"
grep -qx 'up -d --no-deps --remove-orphans --wait --wait-timeout 180 db backup pron' "$WORK/calls"
! grep -q 'backup — 프로필은 꺼져' "$WORK/log" || exit 1
cp "$WORK/release.env" "$WORK/before-on-demand.env"
failure TEST_HASH=h4 TEST_RUNNING='api db pron proxy web'
grep -q 'pron 프로필에는 4번째 인자 또는 PRON_IMAGE 가 필요하다' "$WORK/log"
cmp "$WORK/before-on-demand.env" "$WORK/release.env"
failure TEST_HASH=h4 TEST_RUNNING_FAILURE=true
grep -q '도는 서비스를 읽지 못했다' "$WORK/log"
cmp "$WORK/before-on-demand.env" "$WORK/release.env"
# 9단계가 실패하면 맞추지 못한 서비스 이름으로 멈춘다(새 판은 그대로다).
failure TEST_HASH=h4 TEST_OPS_ACTIVE=true OPS_IMAGE="$OPS_TAG" TEST_PROFILE_FAILURE=true
grep -q '✗ 프로필 서비스(ops)가 180초 안에 healthy 가 되지 않았다 — web·api 는 이미 새 판이다' "$WORK/log"
# healthcheck 출력도 서버의 파일에만 남기고, ops 가 찍는 빠진 .env 이름만 보여 준다.
grep -q 'db-secret' "$WORK/failed.log"
! grep -q 'db-secret' "$WORK/log" || { echo "배포 출력에 healthcheck 출력이 나왔다"; exit 1; }
grep -q '  .env 에 ops 값이 없다: OPS_GITHUB_TOKEN$' "$WORK/log"
# compose up --wait 가 0 으로 끝나도 서비스가 healthy 가 아니면 같은 실패다 — Compose 5.1.3 은 --wait-timeout 이 끝날 때 아직
# starting 인 서비스를 두고 가끔 0 으로 끝난다(SOMA-1397).
failure TEST_HASH=h4 TEST_OPS_ACTIVE=true OPS_IMAGE="$OPS_TAG" TEST_STARTING=ops
grep -q '✗ 프로필 서비스(ops)가 180초 안에 healthy 가 되지 않았다 — web·api 는 이미 새 판이다' "$WORK/log"
failure TEST_HASH=h4 TEST_STARTING=db
grep -q '✗ db 가 180초 안에 healthy 가 되지 않았다' "$WORK/log"
failure TEST_HASH=h4 TEST_STARTING=cloudflared
grep -q '✗ cloudflared 가 180초 안에 healthy 가 되지 않았다 — web·api 는 이미 새 판이다' "$WORK/log"
# active.conf 가 없는 컨테이너를 가리켜도(손으로 고침·중단) 응답 중인 healthy 컨테이너를 지우지 않고 옆에 띄운다.
printf 'map $host $api_upstream { default proj-api-999:8080; }\nmap $host $web_upstream { default proj-web-999:3000; }\n' > "$WORK/proxy/active.conf"
: > "$WORK/calls"
success TEST_HASH=h4b
grep -qx 'up -d --no-deps --no-recreate --scale api=2 api' "$WORK/calls"
grep -qx 'stop api16' "$WORK/calls"
[ "$(containers api | wc -w | tr -d ' ')" = 1 ]
# backup 이 실패해도 새 판은 그대로이고, 옛 판은 그 전에 이미 내려갔다.
failure TEST_HASH=h5 TEST_PROFILE_FAILURE=true
grep -q '이미 새 판이다' "$WORK/log"
[ "$(containers api)" = "api20 " ]
[ "$(active api)" = proj-api-20 ]
# 기능 스위치: 준 값만 release.env 에 쓰고 api 에 들어갔는지 대조한다. 비우면 .env 를 따른다. 컨테이너 이름이 다른 연습 알림은
# 진짜 compose.yml 에서 그 이름을 찾는다.
cp "$ROOT/deploy/home/compose.yml" "$WORK/compose.yml"
switches='INVITE_ENABLED=true ACTTUB_GUEST_DAILY_ANALYSIS_LIMIT_ENABLED=false ACTTUB_PRACTICE_REMINDER_ENABLED=true '
success TEST_HASH=h4 DEPLOY_SWITCHES="$switches"
for switch in $switches; do
  grep -qx "$switch" "$WORK/release.env"
  grep -q "스위치 확인: $switch" "$WORK/log"
done
cp "$WORK/release.env" "$WORK/enabled-release.env"
success TEST_HASH=h4 DEPLOY_SWITCHES="$switches"
cmp "$WORK/enabled-release.env" "$WORK/release.env"
failure TEST_HASH=h4 DEPLOY_SWITCHES=INVITE_ENABLED=true TEST_SWITCH_VALUE=false
grep -q '스위치가 반영되지 않았다: 기대 INVITE_ENABLED=true, 실제 false' "$WORK/log"
failure TEST_HASH=h4 DEPLOY_SWITCHES=INVITE_ENABLED=true TEST_SWITCH_MISSING=true
grep -q '스위치 INVITE_ENABLED 가 없다' "$WORK/log"
printf 'services: {}\n' > "$WORK/compose.yml"
success TEST_HASH=h4
! grep -q '_ENABLED=' "$WORK/release.env" || exit 1
! grep -q '_CPU_SHARES=' "$WORK/release.env" || exit 1
success TEST_HASH=h4 DEPLOY_CPU_SHARES=256
grep -qx 'API_CPU_SHARES=256' "$WORK/release.env"
grep -qx 'WEB_CPU_SHARES=256' "$WORK/release.env"
grep -qx 'PRON_CPU_SHARES=256' "$WORK/release.env"
grep -qx 'OPS_CPU_SHARES=256' "$WORK/release.env"
# ls 가 다른 저장소를 섞어 돌려줘도 이번 이미지의 저장소에 있는 릴리스 태그만 지우고, 쓰는 중인 이미지의 거부는 무시한다.
: > "$WORK/calls"
success TEST_HASH=h4 TEST_IMAGES='example/api:0123456 example/api:aaaaaaa example/api:soma489-smoke-1 example/web:0123456 example/web:dev-bbbbbbb other/api:ccccccc example/api:ddddddd' \
  TEST_IMAGE_IN_USE=example/api:ddddddd
[ "$(grep '^image rm' "$WORK/calls")" = "$(printf 'image rm %s\n' example/api:aaaaaaa example/api:ddddddd example/web:dev-bbbbbbb)" ]
grep -qx '  지움 example/api:aaaaaaa' "$WORK/log"
! grep -q 'ddddddd' "$WORK/log" || exit 1
success TEST_HASH=h4 TEST_IMAGE_LS_FAILURE=true
# 설정·태그가 같아도 이미지 ID가 달라지면 API·웹을 교체하고, 다시 실행하면 그대로 유지한다.
before_api="$(containers api)" before_web="$(containers web)"
success TEST_HASH=h4 TEST_IMAGE_ID=image-v2
[ "$(containers api)" != "$before_api" ] && [ "$(containers web)" != "$before_web" ]
before_api="$(containers api)" before_web="$(containers web)"
success TEST_HASH=h4 TEST_IMAGE_ID=image-v2
[ "$(containers api)" = "$before_api" ] && [ "$(containers web)" = "$before_web" ]
# web 만 바뀌면 api 는 그대로다 — config web 의 출력에 web 이 기대는 api 블록이 함께 나와도 web 자신의 블록만 센다.
success TEST_HASH=h4 TEST_WEB_HASH=w1 TEST_IMAGE_ID=image-v2
[ "$(containers api)" = "$before_api" ] && [ "$(containers web)" != "$before_web" ]
before_web="$(containers web)"
# api 만 바뀌면 web 은 그대로다. api 가 새 이미지면 /health 는 그 이미지에 구운 커밋을 답하고, 대조도 그 커밋으로 한다.
success TEST_HASH=h6 TEST_WEB_HASH=w1 TEST_IMAGE_ID=image-v2 TEST_IMAGE_ENV=RENDER_GIT_COMMIT=89abcdef01234567 TEST_COMMIT=89abcde
[ "$(containers api)" != "$before_api" ] && [ "$(containers web)" = "$before_web" ]
grep -q '기대 89abcde' "$WORK/log"
# drain 상태를 읽지 못한 롤백은 새 판을 삭제하거나 릴리스 설정을 덮어 되돌리지 않는다.
failure TEST_HASH=h5 TEST_IMAGE_ID=image-v2 TEST_COMMIT=fffffff TEST_DRAIN_FAILURE=true
grep -q '새 컨테이너를 남긴다' "$WORK/log"
[ "$(containers api | wc -w | tr -d ' ')" = 2 ]
[ "$(containers web | wc -w | tr -d ' ')" = 2 ]
[ -f "$WORK/release.env.prev" ]
# proxy 를 다시 만드는 배포도 compose 의 종료 코드만 믿지 않는다(SOMA-1397). 새 컨테이너 번호가 밀리지 않게 맨 끝에 둔다.
failure TEST_HASH=h4 TEST_PROXY_HASH=p2 TEST_STARTING=proxy
grep -q '✗ proxy 가 180초 안에 healthy 가 되지 않았다' "$WORK/log"
# 연결이 끊겨 죽어도 실패와 같은 길로 되돌린다. PIPE 는 출력을 받는 쪽을 닫고, HUP 은 넘기는 도중에 보낸다.
success TEST_HASH=h7
cp "$WORK/release.env" "$WORK/committed-release.env"
kept="$(containers api)/$(containers web)/$(active api)/$(active web)"
rolled_back() {
  [ "$(containers api)/$(containers web)/$(active api)/$(active web)" = "$kept" ] || { cat "$WORK/disconnected.log"; echo "$1: 옛 판으로 되돌리지 않았다"; exit 1; }
  cmp "$WORK/committed-release.env" "$WORK/release.env"
  grep -q 'proxy 를 옛 컨테이너로 되돌렸다' "$WORK/disconnected.log"
  rm "$WORK/disconnected.log"
}
rm -f "$WORK/log"; mkfifo "$WORK/log"
sed '/^▶ proxy 넘기기/q' "$WORK/log" > /dev/null & reader=$!
if run_deploy TEST_HASH=h8; then echo '출력이 끊긴 배포가 성공으로 끝났다'; exit 1; else status=$?; fi
wait "$reader"; rm "$WORK/log"
[ "$status" = 141 ]
rolled_back PIPE
if run_deploy TEST_HASH=h8 TEST_HUP=true; then echo '연결이 끊긴 배포가 성공으로 끝났다'; exit 1; else status=$?; fi
[ "$status" = 129 ]
rolled_back HUP
# 워크플로는 새 파일을 incoming/ 에 풀고 거기 있는 deploy.sh 를 부른다. 실패하면 옛 파일로 돌아가고(역방향 reload 도 옛
# nginx.conf 를 읽는다), 성공하면 새 파일이 제자리에 있고 incoming/·previous/ 는 남지 않는다.
incoming() {
  mkdir -p "$WORK/incoming/proxy"
  cp "$ROOT"/deploy/home/{lib.sh,deploy.sh,with-ghcr-login.sh,restore-db.sh,db-manifest.sql} "$WORK/incoming/"
  printf 'services: {} # new\n' > "$WORK/incoming/compose.yml"
  printf '# new\n' > "$WORK/incoming/proxy/nginx.conf"
}
# 보내는 목록과 놓는 목록이 같아야 한다 — 놓는 쪽에 빠지면 서버에는 옛 파일이 남는다.
sent="$(sed -n '/tar -C deploy\/home -cf -/,/| ssh/p' "$ROOT/.github/workflows/deploy.yml" | grep -oE '[a-z/-]+\.(yml|conf|sh|sql)' | sort)"
[ "$sent" = "$(sed -n 's/^FILES=(\(.*\))$/\1/p' "$ROOT/deploy/home/deploy.sh" | tr ' ' '\n' | sort)" ]
DEPLOY_SH="$WORK/incoming/deploy.sh"
incoming
failure TEST_HASH=h8 TEST_CONFIG_FAILURE=true
grep -qx 'services: {}' "$WORK/compose.yml"
failure TEST_HASH=h8 TEST_COMMIT=fffffff
grep -qx 'services: {}' "$WORK/compose.yml"
grep -qx '# test' "$WORK/proxy/nginx.conf"
grep -qx '# test' "$WORK/state/.nginx-conf"
[ "$(containers api)/$(containers web)/$(active api)/$(active web)" = "$kept" ]
success TEST_HASH=h8
grep -qx 'services: {} # new' "$WORK/compose.yml"
grep -qx '# new' "$WORK/proxy/nginx.conf"
grep -qx '# new' "$WORK/state/.nginx-conf"
[ -x "$WORK/deploy.sh" ] && [ -x "$WORK/restore-db.sh" ] && [ -f "$WORK/lib.sh" ]
[ ! -e "$WORK/incoming" ] && [ ! -e "$WORK/previous" ]
DEPLOY_SH="$WORK/deploy.sh"
success TEST_HASH=h8
# 같은 환경에서 배포나 복원이 도는 동안에는 둘 다 시작하지 않는다. macOS 에는 flock 이 없어 같은 잠금을 거는 것을 대신 둔다.
if ! command -v flock > /dev/null; then
  printf '#!/usr/bin/env python3\nimport fcntl, sys\ntry: fcntl.flock(int(sys.argv[2]), fcntl.LOCK_EX | fcntl.LOCK_NB)\nexcept OSError: sys.exit(1)\n' > "$WORK/bin/flock"
  chmod +x "$WORK/bin/flock"
fi
: > "$WORK/calls"
echo dump > "$WORK/dump"
(
  exec 9> "$WORK/.deploy.lock"
  PATH="$WORK/bin:$PATH" flock -n 9
  failure TEST_HASH=h8
  grep -q '다른 배포나 복원이 돌고 있다' "$WORK/log"
  if (cd "$WORK" && PATH="$WORK/bin:$PATH" TEST_CALLS="$WORK/calls" TEST_STATE="$WORK/state" ./restore-db.sh dump) > "$WORK/log" 2>&1; then exit 1; fi
  grep -q '다른 배포나 복원이 돌고 있다' "$WORK/log"
)
[ ! -s "$WORK/calls" ]
success TEST_HASH=h8
# with-ghcr-login.sh: 배포가 성공하든, 실패하든, 연결이 끊기든 로그인 정보가 서버에 남지 않고 토큰이 출력에 나오지 않는다.
mkdir "$WORK/tmp"
logged_in_deploy() {
  : > "$WORK/calls"; rm -f "$WORK/state/.login-dir" "$WORK/state/.pull" "$WORK/state/.running-asked"
  local status=0
  (cd "$WORK" && printf 'secret-token\n' | env PATH="$WORK/bin:$PATH" TMPDIR="$WORK/tmp" TEST_CALLS="$WORK/calls" TEST_STATE="$WORK/state" \
    DEPLOY_PULL_POLICY=missing DEPLOY_PULL_RETRY_SECONDS=0 DEPLOY_SWITCHES= DEPLOY_CPU_SHARES= "$@" \
    python3 -c "$PIPE_DEFAULT" ./with-ghcr-login.sh actor ./deploy.sh example/api:0123456 example/web:0123456) > "$WORK/log" 2>&1 || status=$?
  # 로그인은 실제로 임시 폴더에 쓰였고, 끝난 뒤에는 그 폴더가 없다.
  [[ "$(cat "$WORK/state/.login-dir")" == "$WORK"/tmp/ghcr-login.* ]] && grep -qx 'login ghcr.io actor' "$WORK/calls"
  [ -z "$(ls -A "$WORK/tmp")" ] || { echo "로그인 정보가 남았다: $*"; exit 1; }
  ! grep -rq secret-token "$WORK" || { echo "토큰이 서버 파일이나 출력에 남았다: $*"; exit 1; }
  return "$status"
}
cp "$ROOT/deploy/home/with-ghcr-login.sh" "$WORK/"
logged_in_deploy TEST_HASH=h8 || { cat "$WORK/log"; exit 1; }
grep -q '^pull ' "$WORK/calls"
if logged_in_deploy TEST_HASH=h8 TEST_PULL_FAILURE=3; then echo '실패한 배포가 성공으로 끝났다'; exit 1; fi
grep -q '이미지를 3번 받지 못했다' "$WORK/log"
if logged_in_deploy TEST_HASH=h9 TEST_HUP=true; then echo '연결이 끊긴 배포가 성공으로 끝났다'; exit 1; else status=$?; fi
[ "$status" = 129 ]
if logged_in_deploy TEST_HASH=h8 TEST_LOGIN_FAILURE=true; then echo '로그인 실패를 허용했다'; exit 1; fi
grep -q 'GHCR 로그인이 실패했다' "$WORK/log"
! grep -q '^pull ' "$WORK/calls" || exit 1
if (cd "$WORK" && PATH="$WORK/bin:$PATH" ./with-ghcr-login.sh actor true < /dev/null) > "$WORK/log" 2>&1; then echo '빈 토큰을 허용했다'; exit 1; fi
grep -q '토큰이 없다' "$WORK/log"
# 도는 중에 감싼 스크립트가 신호를 받아도 명령이 끝난 뒤에 지운다 — 먼저 지우면 도는 배포가 이미지를 받지 못한다.
printf '#!/usr/bin/env bash\nkill -HUP "$PPID"; sleep 0.3; [ -s "$DOCKER_CONFIG/config.json" ] && echo kept > kept\n' > "$WORK/slow.sh"; chmod +x "$WORK/slow.sh"
if (cd "$WORK" && echo secret-token | env PATH="$WORK/bin:$PATH" TMPDIR="$WORK/tmp" TEST_CALLS="$WORK/calls" TEST_STATE="$WORK/state" ./with-ghcr-login.sh actor ./slow.sh) 2>/dev/null; then exit 1; fi
grep -qx kept "$WORK/kept"
[ -z "$(ls -A "$WORK/tmp")" ]
echo '✔ with-ghcr-login.sh: 성공·실패·끊김 모두 로그인 정보를 남기지 않는다'
echo '✔ deploy.sh: 연결 끊김의 되돌리기·새 설정 파일과 실패 때의 옛 파일·겹침 거부·입력 거부·이미지 받기 재시도·이미지의 커밋·backup·pron·ops 프로필·첫 배포·멱등·바뀐 서비스만 옆에 띄워 넘기기·넘기기 전후 실패의 되돌리기·스위치 대조·옛 이미지 정리 검증 통과'
