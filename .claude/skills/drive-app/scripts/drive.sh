#!/usr/bin/env bash
# drive-app 하네스. 명령과 쓰는 순서는 ../SKILL.md 가 정본이다.
#
#   drive.sh up                      로컬 API(전용 DB) + 웹 개발 서버를 띄우고 준비될 때까지 기다린다
#   drive.sh doctor                  지금 떠 있는 것이 이 실행이 띄운 것이고 쓸 만한지 읽기만 하고 본다
#   drive.sh down                    이 실행이 띄운 것만 끄고 지운다. 증거 폴더는 남긴다
#   drive.sh evidence                이번 실행의 증거 폴더 경로
#   drive.sh web-run <journey.js>    Aside 에이전트 탭에서 웹 흐름 하나를 돌리고 증거를 남긴다
#   drive.sh api <METHOD> <path> [json] [--token T] [--save NAME]
#   drive.sh dev-login <id>          개발용 로그인(provider development)으로 토큰을 받는다
#   drive.sh sql "<select>" [--save NAME]   전용 DB 를 읽기 전용으로 조회한다
#   drive.sh mobile-build            iOS 시뮬레이터용 development build 를 만든다(처음 한 번, 약 20~30분)
#   drive.sh mobile-up [--clone]     Metro 를 띄우고 시뮬레이터에 앱을 깔아 켠다(Metro 가 떠 있으면 앱만 다시 깐다)
#   drive.sh mobile-down             모바일만 내린다(Metro·조작용 앱·복제 기기·비계). 기기를 바꿀 때
#   drive.sh mobile-clean            mobile-build 가 만든 ios/·가짜 plist·빌드 로그를 지운다
#   drive.sh axe <axe 인자...>       시뮬레이터 조작(AXe). --udid 는 붙여 준다. 누르기 전 앞 앱이 조작용 앱인지 본다
#   drive.sh wait-ui "<글자>" [초]   시뮬레이터 화면에 글자가 나올 때까지 기다린다
#   drive.sh shot <name>             시뮬레이터 화면 + 접근성 트리를 증거로 남긴다
#   drive.sh note "<글>"             증거 폴더 actions.log 에 한 줄 남긴다
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO="$(git -C "$SKILL_DIR" rev-parse --show-toplevel)"
MOBILE="$REPO/apps/mobile"
API_DIR="$REPO/apps/api"
WEB_DIR="$REPO/apps/web"
STATE="$REPO/.scratch/drive-app/state"
EVIDENCE_ROOT="${DRIVE_EVIDENCE_ROOT:-$REPO/.scratch/drive-app/evidence}"
PG_ADMIN_URL="${DRIVE_PG_URL:-postgresql://postgres@127.0.0.1:5432}"
SIM_NAME="${DRIVE_SIM_NAME:-iPhone 18 Pro}"
# 워크트리마다 번들 id·이름을 따로 둔다. 같으면 다른 워크트리의 drive-app 이 같은 기기에서 이 앱을 덮어 깔거나 지우고,
# 앞 앱 확인(cmd_axe)도 그 앱을 이 실행의 앱으로 여긴다.
DRIVE_TAG="$(printf '%s' "$REPO" | shasum | cut -c1-6)"
APP_ID="com.acttub.app.drive.$DRIVE_TAG"
APP_LABEL="Acttub drive $DRIVE_TAG"
APP_VERSION="$(sed -n 's/.*"version": *"\([0-9.]*\)".*/\1/p' "$MOBILE/app.json" | head -1)"
CLIENT_HEADER="X-Acttub-Client: app/${APP_VERSION}"
CONTRACT_HEADER="X-Acttub-Contract: three_layers_v1"
SCAFFOLD_MARK="DRIVE SCAFFOLD (drive-app)"
SCAFFOLD_DIR="$MOBILE/.drive-scaffold"
BUILD_DIR="$MOBILE/ios/build/drive"
DRIVE_APP="$BUILD_DIR/ActtubDrive.app"

say() { printf '%s\n' "$*"; }
die() { printf 'drive-app: %s\n' "$*" >&2; exit 1; }
st_get() { [ -f "$STATE/$1" ] && cat "$STATE/$1" || true; }
st_set() { mkdir -p "$STATE"; printf '%s' "$2" > "$STATE/$1"; }
st_del() { rm -f "$STATE/$1"; }
evid() { local r; r="$(st_get run)"; [ -n "$r" ] || die "떠 있는 실행이 없다. 먼저 drive.sh up"; printf '%s/%s' "$EVIDENCE_ROOT" "$r"; }
log_action() { local e; e="$(evid)"; mkdir -p "$e"; printf '%s %s\n' "$(date '+%H:%M:%S')" "$*" >> "$e/actions.log"; }
pid_alive() { [ -n "${1:-}" ] && kill -0 "$1" 2>/dev/null; }
# 포트를 듣는 pid. lsof 는 다른 프로세스 탓에 커널에서 몇 시간씩 멈출 때가 있어 netstat -v 의 process:pid 칸을 읽는다.
listener_pids() {
  netstat -anv -p tcp 2>/dev/null | awk -v p="$1" '$6 == "LISTEN" && $4 ~ ("\\." p "$") {
    for (i = 11; i <= NF; i++) if ($i ~ /:[0-9]+$/) { n = split($i, a, ":"); print a[n]; break } }' | sort -u
}
port_free() { [ -z "$(listener_pids "$1")" ]; }
free_port() { local p="$1"; while ! port_free "$p"; do p=$((p + 1)); [ "$p" -lt $(($1 + 50)) ] || die "$1 근처에 빈 포트가 없다"; done; printf '%s' "$p"; }
descendants() { local c; for c in $(pgrep -P "$1" 2>/dev/null); do printf '%s\n' "$c"; descendants "$c"; done; }
kill_tree() {
  # 이 실행이 띄운 프로세스와 그 자식만 끈다. 프로세스 이름으로 찾지 않는다.
  local pid="$1" kids; pid_alive "$pid" || return 0
  kids="$(descendants "$pid")"
  kill "$pid" $kids 2>/dev/null || true
  for _ in $(seq 1 20); do pid_alive "$pid" || break; sleep 0.5; done
  kill -9 "$pid" $kids 2>/dev/null || true
}
health_ours() { curl -fsS "http://127.0.0.1:$1/health" 2>/dev/null | grep -q "\"commit\":\"$(st_get marker)\""; }
owns_port() {
  # 포트를 듣는 프로세스가 기록한 pid 이거나 그 자손인지 본다.
  local port="$1" root="$2" l tree
  tree="$root $(descendants "$root" | tr '\n' ' ')"
  for l in $(listener_pids "$port"); do case " $tree " in *" $l "*) return 0 ;; esac; done
  return 1
}
wait_for() { # wait_for <초> <지켜볼 pid> <설명> <명령...> — 띄운 프로세스가 죽으면 기다리지 않고 멈춘다
  local secs="$1" pid="$2" what="$3"; shift 3
  for _ in $(seq 1 "$secs"); do
    if "$@" >/dev/null 2>&1; then return 0; fi
    pid_alive "$pid" || die "$what: 프로세스가 기다리는 중에 끝났다(로그는 $STATE/logs)"
    sleep 1
  done
  die "$what: ${secs}초 안에 준비되지 않았다"
}
java25() {
  # java_home -v 25 는 25 가 없으면 다른 판을 돌려주므로 판을 직접 확인한다.
  local h
  for h in "${DRIVE_JAVA_HOME:-}" /opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home "$(/usr/libexec/java_home -v 25 2>/dev/null || true)"; do
    [ -n "$h" ] && [ -x "$h/bin/java" ] && "$h/bin/java" -version 2>&1 | head -1 | grep -q '"25' && { printf '%s/bin/java' "$h"; return; }
  done
  die "JDK 25 가 없다(apps/api toolchain 이 25). DRIVE_JAVA_HOME 으로 알려 준다"
}
eas_env() { # eas.json development 프로필 env 를 export 줄로 낸다(빌드 키가 .env 가 아니라 여기에만 있다)
  python3 -c "import json,shlex;e=json.load(open('$MOBILE/eas.json'))['build']['development']['env'];print('\n'.join(f'export {k}={shlex.quote(v)}' for k,v in e.items()))"
}
sim_udid() {
  local u; u="$(st_get sim_udid)"; [ -n "$u" ] && { printf '%s' "$u"; return; }
  xcrun simctl list devices available -j | python3 -c "
import json,sys
d=json.load(sys.stdin)['devices']
hits=[x['udid'] for r,xs in d.items() if 'iOS' in r for x in xs if x['name']==sys.argv[1]]
print(hits[0] if hits else '')" "$SIM_NAME"
}

# ── up ─────────────────────────────────────────────────────────────────────────
cmd_up() {
  local api_pid; api_pid="$(st_get api_pid)"
  pid_alive "$api_pid" && die "이 워크트리의 drive-app 실행이 이미 떠 있다($(st_get run)). drive.sh doctor 로 보거나 drive.sh down 뒤 다시"
  # API 만 죽고 웹·Metro·DB·복제 기기가 남은 지난 실행이면, 기록을 지우기 전에 그것들부터 정리한다.
  [ -n "$(st_get run)" ] && { say "지난 실행 $(st_get run) 의 흔적을 먼저 정리한다"; cmd_down >/dev/null; }
  rm -rf "$STATE"; mkdir -p "$STATE/logs"
  command -v psql >/dev/null || die "psql 이 없다(brew postgresql@18)"
  psql "$PG_ADMIN_URL/postgres" -Atqc 'select 1' >/dev/null 2>&1 || die "로컬 Postgres($PG_ADMIN_URL)에 붙지 못했다"
  [ -d "$REPO/node_modules" ] || die "웹 의존성이 없다. 저장소 루트에서 corepack pnpm install --frozen-lockfile"

  local run sha db api_port web_port java
  # 중간에 실패하면 띄운 것을 모두 끄고 DB 를 지운다. 로그는 증거 폴더 logs/ 로 옮겨 남는다.
  trap 'rc=$?; [ $rc -ne 0 ] && { say "up 실패 — 띄운 것을 정리한다"; cmd_down >/dev/null 2>&1 || true; }' EXIT
  local marker
  run="$(date +%Y%m%d-%H%M%S)"; sha="$(git -C "$REPO" rev-parse --short HEAD)"
  # /health 의 commit 칸은 7자로 잘린다. 이 실행만의 7자 표식을 넣어 포트 주인이 이 실행인지 가른다.
  marker="v$(openssl rand -hex 3)"
  db="acttub_drive_${run//-/_}"
  st_set run "$run"; st_set marker "$marker"; st_set head "$(git -C "$REPO" rev-parse HEAD)"; mkdir -p "$EVIDENCE_ROOT/$run"
  say "실행 $run (HEAD $sha) 증거: $EVIDENCE_ROOT/$run"

  say "1/4 API jar 굽기(바뀐 것이 없으면 금방 끝난다)"
  (cd "$API_DIR" && ./gradlew bootJar --no-daemon -q) > "$STATE/logs/bootjar.log" 2>&1 || die "bootJar 실패: $STATE/logs/bootjar.log"
  java="$(java25)"

  say "2/4 전용 DB $db 만들기"
  psql "$PG_ADMIN_URL/postgres" -Atqc "create database $db" >/dev/null
  st_set db "$db"

  api_port="$(free_port "${DRIVE_API_PORT:-18080}")"; web_port="$(free_port "${DRIVE_WEB_PORT:-13000}")"
  st_set api_port "$api_port"; st_set web_port "$web_port"
  say "3/4 API 기동 :$api_port (Flyway 가 빈 DB 를 끝까지 올린다)"
  # 값은 CI 스모크(deploy/home/smoke.sh)와 같은 가짜 키다. AI·파일 저장소는 일부러 붙이지 않는다(SKILL.md 「한계」).
  ( cd "$STATE" && exec env -i PATH="$PATH" HOME="$HOME" TZ=Asia/Seoul \
      SERVER_PORT="$api_port" DATABASE_URL="$PG_ADMIN_URL/$db" SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=10 \
      DEVELOPMENT_AUTH_PROVIDER=1 RENDER_GIT_COMMIT="$marker" \
      JWT_SECRET=drive-jwt-secret ACCOUNT_IDENTITY_HASH_KEY=drive-identity-hash-key \
      ACCOUNT_TOKEN_ENCRYPTION_KEY=drive-token-encryption-key ADMIN_OPS_TOKEN=drive-admin-token \
      SITE_URL="http://127.0.0.1:$web_port" \
      GEMINI_COACH_API_KEY=drive-fake-gemini-key GEMINI_CHALLENGE_API_KEY=drive-fake-gemini-key \
      OPENAI_SCRIPT_SPLIT_API_KEY=drive-fake-openai-key OPENAI_MEMORY_API_KEY=drive-fake-openai-key \
      AUDITION_ENABLED=false \
      "$java" -Dacttub.dotenv.enabled=false -jar "$API_DIR/build/libs/acting-api.jar" ) > "$STATE/logs/api.log" 2>&1 &
  st_set api_pid "$!"
  wait_for 180 "$(st_get api_pid)" "API /health" curl -fsS "http://127.0.0.1:$api_port/health"
  # 준비 = 쓸 수 있음: 개발용 로그인이 가입 단계와 동의 문서를 돌려줘야 한다(행은 만들지 않는다).
  local probe; probe="$(curl -fsS -X POST "http://127.0.0.1:$api_port/v2/auth/login" -H "$CLIENT_HEADER" \
    -H 'Content-Type: application/json' -d '{"provider":"development","id_token":"drive-probe:drive-probe@example.com"}')" \
    || die "개발용 로그인 확인 실패. 로그: $STATE/logs/api.log"
  printf '%s' "$probe" | python3 -c "import json,sys;b=json.load(sys.stdin);sys.exit(0 if b.get('result')=='signup_required' and b.get('documents') else 1)" \
    || die "개발용 로그인이 가입 단계와 동의 문서를 돌려주지 않았다: $(printf '%s' "$probe" | cut -c1-300)"

  say "4/4 웹 개발 서버 :$web_port → API :$api_port"
  # next dev 도 fetch 의 next.revalidate 응답을 이 폴더에 남기고, 키가 API 주소라 지난 실행(다른 DB)의 응답을 먼저 내준다.
  rm -rf "$WEB_DIR/.next/dev/cache/fetch-cache"
  (cd "$WEB_DIR" && node scripts/prepare-public-assets.mjs) > "$STATE/logs/web-assets.log" 2>&1
  # 에이전트 환경 변수(CLAUDECODE 등)를 넘기지 않는다. next dev 는 그것으로 에이전트를 감지하면 apps/web/CLAUDE.md(AGENTS.md
  # 링크)에 안내 덩어리를 덧붙인다.
  ( cd "$WEB_DIR" && exec env -i PATH="$PATH" HOME="$HOME" API_ORIGIN="http://127.0.0.1:$api_port" NEXT_TELEMETRY_DISABLED=1 \
      corepack pnpm exec next dev --hostname 127.0.0.1 --port "$web_port" ) > "$STATE/logs/web.log" 2>&1 &
  st_set web_pid "$!"
  wait_for 240 "$(st_get web_pid)" "웹 첫 화면" curl -fsS -o /dev/null "http://127.0.0.1:$web_port/"
  wait_for 30 "$(st_get web_pid)" "웹 → 이 실행의 API 프록시(/health)" \
    health_ours "$web_port"
  log_action "up run=$run head=$sha marker=$marker api=:$api_port web=:$web_port db=$db"
  trap - EXIT
  say "준비됨. 웹 http://127.0.0.1:$web_port  API http://127.0.0.1:$api_port  DB $db"
}

# ── doctor ─────────────────────────────────────────────────────────────────────
cmd_doctor() {
  local bad=0 run api_pid web_pid api_port web_port db head metro_pid metro_port udid marker
  ok() { say "  ok   $*"; }; no() { say "  FAIL $*"; bad=1; }
  run="$(st_get run)"; [ -n "$run" ] || { say "떠 있는 drive-app 실행이 없다(drive.sh up)"; return 1; }
  api_pid="$(st_get api_pid)"; web_pid="$(st_get web_pid)"; api_port="$(st_get api_port)"; web_port="$(st_get web_port)"
  db="$(st_get db)"; head="$(st_get head)"; marker="$(st_get marker)"
  say "실행 $run  증거 $EVIDENCE_ROOT/$run"
  [ "$head" = "$(git -C "$REPO" rev-parse HEAD)" ] && ok "HEAD 가 up 때와 같다" \
    || no "HEAD 가 up 뒤에 바뀌었다(API jar·웹이 옛 코드일 수 있다). down 뒤 up"
  [ -z "$(git -C "$REPO" status --porcelain -- apps/api)" ] || say "  note apps/api 에 커밋 안 한 변경이 있다. up 때 jar 에 들어갔는지는 up 시각과 비교한다"
  pid_alive "$api_pid" && ok "API 프로세스 $api_pid" || no "API 프로세스가 없다"
  owns_port "$api_port" "$api_pid" && ok "API :$api_port 를 이 실행이 듣는다" || no "API :$api_port 를 다른 프로세스가 듣거나 아무도 안 듣는다"
  health_ours "$api_port" && ok "API /health 가 이 실행 표식($marker)을 돌려준다" || no "API /health 응답이 이 실행 것이 아니다"
  psql "$PG_ADMIN_URL/$db" -Atqc "select count(*) from flyway_schema_history where not success" 2>/dev/null | grep -qx 0 \
    && ok "DB $db 마이그레이션 실패 없음" || no "DB $db 를 읽지 못했거나 실패한 마이그레이션이 있다"
  if [ -n "$web_pid" ]; then
    pid_alive "$web_pid" && ok "웹 프로세스 $web_pid" || no "웹 프로세스가 없다"
    owns_port "$web_port" "$web_pid" && ok "웹 :$web_port 를 이 실행이 듣는다" || no "웹 :$web_port 주인이 이 실행이 아니다"
    health_ours "$web_port" && ok "웹 프록시가 이 실행의 API 로 간다" || no "웹 /health 가 이 실행의 API 로 가지 않는다"
  fi
  metro_pid="$(st_get metro_pid)"; metro_port="$(st_get metro_port)"; udid="$(st_get sim_udid)"
  if [ -n "$metro_pid" ]; then
    pid_alive "$metro_pid" && owns_port "$metro_port" "$metro_pid" && ok "Metro :$metro_port 를 이 실행이 듣는다" || no "Metro 가 없거나 포트 주인이 다르다"
    curl -fsS "http://127.0.0.1:$metro_port/status" 2>/dev/null | grep -q running && ok "Metro 응답" || no "Metro /status 가 running 이 아니다"
    xcrun simctl list devices -j | python3 -c 'import json,sys
d=json.load(sys.stdin)["devices"]; sys.exit(0 if any(x["udid"]==sys.argv[1] and x["state"]=="Booted" for xs in d.values() for x in xs) else 1)' "$udid" && ok "시뮬레이터 $udid 켜짐" || no "시뮬레이터 $udid 가 꺼져 있다"
    xcrun simctl get_app_container "$udid" "$APP_ID" >/dev/null 2>&1 && ok "$APP_ID 설치됨" || no "$APP_ID 가 설치돼 있지 않다"
    pgrep -x DeviceHub >/dev/null && no "Device Hub 창이 열려 있다. 열려 있으면 AXe 탭이 앱에 안 들어간다(닫는다)" || ok "Device Hub 창 없음"
    grep -qs "$SCAFFOLD_MARK" "$STATE/logs/metro.log" && ok "Metro 가 개발용 로그인 비계(scaffold)를 읽었다" || say "  note Metro 가 개발용 로그인 비계를 읽지 않았다(mobile-up 을 DRIVE_DEV_LOGIN=0 으로 띄웠으면 정상)"
  fi
  return "$bad"
}

# ── down ───────────────────────────────────────────────────────────────────────
mobile_teardown() {
  # Metro 를 끄고, 조작용 앱을 지우고, 복제 기기면 기기째 지우고, 비계를 걷는다. 기기의 다른 앱은 건드리지 않는다.
  local udid; kill_tree "$(st_get metro_pid)"; udid="$(st_get sim_udid)"
  if [ -n "$udid" ]; then
    xcrun simctl terminate "$udid" "$APP_ID" >/dev/null 2>&1 || true
    xcrun simctl uninstall "$udid" "$APP_ID" >/dev/null 2>&1 || true
    if [ "$(st_get sim_clone)" = 1 ]; then xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true; xcrun simctl delete "$udid" >/dev/null 2>&1 || true; fi
  fi
  remove_scaffold
  st_del metro_pid; st_del metro_port; st_del sim_udid; st_del sim_clone; st_del login_id
}
cmd_mobile_down() {
  [ -n "$(st_get run)" ] || die "떠 있는 실행이 없다"
  mobile_teardown; log_action "mobile-down"; say "모바일만 내렸다(Metro·조작용 앱·복제 기기·비계). API·웹·DB 는 그대로다"
}
cmd_down() {
  local run db e; run="$(st_get run)"; [ -n "$run" ] || { say "떠 있는 실행이 없다"; return 0; }
  e="$EVIDENCE_ROOT/$run"; [ -d "$e" ] && log_action "down" || true
  kill_tree "$(st_get web_pid)"; mobile_teardown; kill_tree "$(st_get api_pid)"
  db="$(st_get db)"; [ -n "$db" ] && psql "$PG_ADMIN_URL/postgres" -Atqc "drop database if exists $db with (force)" >/dev/null 2>&1 || true
  [ -d "$STATE/logs" ] && mkdir -p "$e/logs" && cp -R "$STATE/logs/." "$e/logs/"
  rm -rf "$STATE"
  say "정리함(API·웹·Metro·앱·DB·비계). 증거는 남김: $e"
  [ -d "$e" ] && find "$e" -type f | sed "s|^$e/|  |" | sort | head -50 || true
}

# ── 증거·API·DB ───────────────────────────────────────────────────────────────
cmd_evidence() { evid; echo; }
cmd_note() { log_action "NOTE $*"; say "기록: $*"; }
save_to() { local name="$1" e; e="$(evid)"; mkdir -p "$e/$(dirname "$name")"; tee "$e/$name"; }
cmd_api() {
  [ $# -ge 2 ] || die "drive.sh api <METHOD> <path> [json] [--token T] [--save NAME]"
  local method="$1" path="$2" body="" token="" save="" port out; shift 2
  while [ $# -gt 0 ]; do case "$1" in --token) token="$2"; shift 2 ;; --save) save="$2"; shift 2 ;; *) body="$1"; shift ;; esac; done
  port="$(st_get api_port)"; [ -n "$port" ] || die "API 가 떠 있지 않다"
  local args=(-sS -X "$method" -H "$CLIENT_HEADER" -H "$CONTRACT_HEADER" -w '\nHTTP %{http_code}\n')
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  out="$(curl "${args[@]}" "http://127.0.0.1:$port$path")"
  log_action "api $method $path -> $(printf '%s' "$out" | tail -1)"
  if [ -n "$save" ]; then printf '%s %s\n%s\n' "$method" "$path" "$out" | save_to "api/$save.txt"; else printf '%s\n' "$out"; fi
}
cmd_dev_login() {
  [ $# -eq 1 ] || die "drive.sh dev-login <id>   (예: drive-a1) — 처음 보는 id 는 signup_required 와 가입 토큰을 받는다"
  cmd_api POST /v2/auth/login "{\"provider\":\"development\",\"id_token\":\"$1:$1@example.com\"}"
}
cmd_sql() {
  [ $# -ge 1 ] || die 'drive.sh sql "<select ...>" [--save NAME]'
  local q="$1" save="" db; shift
  [ "${1:-}" = --save ] && save="$2"
  db="$(st_get db)"; [ -n "$db" ] || die "DB 가 없다"
  log_action "sql $q"
  # 읽기 전용 트랜잭션으로만 조회한다. 실패한 조회는 증거 파일을 만들지 않는다.
  local out; out="$(PGOPTIONS='-c default_transaction_read_only=on' psql "$PG_ADMIN_URL/$db" -v ON_ERROR_STOP=1 -P pager=off -c "$q" 2>&1)" \
    || die "조회 실패: $out"
  if [ -n "$save" ]; then printf -- '-- %s\n%s\n' "$q" "$out" | save_to "db/$save.txt"; else printf '%s\n' "$out"; fi
}

# ── web-run ────────────────────────────────────────────────────────────────────
cmd_web_run() {
  [ $# -ge 1 ] || die "drive.sh web-run <journey.js> — 흐름 파일은 $SKILL_DIR/journeys/ 에 있다"
  local journey="$1" name port e out js
  [ -f "$journey" ] || journey="$SKILL_DIR/journeys/$1"; [ -f "$journey" ] || die "흐름 파일이 없다: $1"
  command -v aside >/dev/null || die "aside CLI 가 없다(~/.agents/env/tools.md)"
  name="$(basename "$journey" .js)"; port="$(st_get web_port)"; [ -n "$port" ] || die "웹이 떠 있지 않다"
  e="$(evid)/web/$name"; mkdir -p "$e"
  js="$(mktemp "${TMPDIR:-/tmp}/drive-web.XXXXXX")"
  # 흐름이 실패하면 그 순간 화면과 글을 failure 로 남기고 실패를 그대로 올린다.
  { printf 'const BASE = %s;\n' "\"http://127.0.0.1:$port\""; cat "$SKILL_DIR/scripts/web-prelude.js"
    printf '\ntry {\n'; cat "$journey"
    printf '\n} catch (err) {\n  console.log("STEP 실패: " + page.url());\n  await shot("failure").catch(() => {});\n  await aria("failure").catch(() => {});\n  await dumpConsole();\n  throw err;\n}\nawait dumpConsole();\nconsole.log("DONE ok");\n'; } > "$js"
  log_action "web-run $name"
  # 기본은 사용자 프로필의 에이전트 탭이다(--incognito 는 그 프로필에 시크릿 창이 열려 있어야 붙는다).
  # 저장소는 origin(http://127.0.0.1:<포트>)마다 따로이고, 머리말이 시작할 때 그 origin 의 저장값을 비운다.
  local mode=(); [ "${DRIVE_ASIDE_INCOGNITO:-0}" = 1 ] && mode=(--incognito)
  # stderr 는 따로 받는다. 섞으면 오류 줄이 긴 base64 줄 한가운데 끼어 그림이 깨진다.
  set +e; out="$(aside repl ${mode[@]+"${mode[@]}"} --agent claude-code --title "drive-app $name" --file "$js" 2>"$js.err")"; local rc=$?; set -e
  printf '%s\n' "$out" | python3 "$SKILL_DIR/scripts/web-evidence.py" "$e"
  [ -s "$js.err" ] && { say "--- stderr"; cat "$js.err"; cat "$js.err" >> "$e/run.log"; }
  rm -f "$js" "$js.err"
  if [ $rc -ne 0 ] || ! printf '%s' "$out" | grep -q '^DONE ok'; then log_action "web-run $name FAILED rc=$rc"; die "흐름 $name 실패(rc=$rc). 로그: $e/run.log"; fi
  log_action "web-run $name ok"; say "흐름 $name 통과. 증거: $e"
}

# ── 모바일 ─────────────────────────────────────────────────────────────────────
ensure_google_plist() {
  # prebuild 는 이 파일이 없으면 ENOENT 로 멈춘다. 저장소에 없는(gitignore) 파일이라 가짜를 둔다.
  # API_KEY 는 정확히 39자(AIzaSy+33자)여야 Firebase 가 실행 즉시 꺼지지 않는다.
  [ -f "$MOBILE/GoogleService-Info.plist" ] && return
  # 키를 한 덩어리 글자로 적지 않고 실행할 때 잇는다. 적어 두면 GitHub 비밀값 탐지가 진짜 구글 API 키로 본다.
  local api_key; api_key="$(printf '%s%s%013d' AIza SyDriveScaffoldFakeKey 0)"
  cat > "$MOBILE/GoogleService-Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!-- DRIVE SCAFFOLD (drive-app): 가짜 Firebase 설정. drive.sh mobile-clean 이 지운다. -->
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>API_KEY</key><string>$api_key</string>
<key>GCM_SENDER_ID</key><string>000000000000</string>
<key>PLIST_VERSION</key><string>1</string>
<key>BUNDLE_ID</key><string>com.acttub.app</string>
<key>PROJECT_ID</key><string>drive-scaffold</string>
<key>STORAGE_BUCKET</key><string>drive-scaffold.appspot.com</string>
<key>IS_ADS_ENABLED</key><false/><key>IS_ANALYTICS_ENABLED</key><false/>
<key>IS_APPINVITE_ENABLED</key><false/><key>IS_GCM_ENABLED</key><false/><key>IS_SIGNIN_ENABLED</key><false/>
<key>GOOGLE_APP_ID</key><string>1:000000000000:ios:0000000000000000</string>
</dict></plist>
PLIST
  plutil -extract API_KEY raw "$MOBILE/GoogleService-Info.plist" | grep -Eq '^AIza[0-9A-Za-z_-]{35}$' || die "가짜 API_KEY 모양이 Firebase 검사(AIza+35자)와 다르다"
}
cmd_mobile_build() {
  command -v xcodebuild >/dev/null && command -v pod >/dev/null || die "Xcode 와 CocoaPods 가 필요하다"
  [ -d "$MOBILE/node_modules" ] || die "apps/mobile 에서 먼저 npm ci"
  mkdir -p "$REPO/.scratch/drive-app/build-logs"; local logs="$REPO/.scratch/drive-app/build-logs"
  eval "$(eas_env)"
  ensure_google_plist
  # prebuild 는 이 파일을 ios/Acttub/ 로 복사해 두고 빌드는 그 사본을 쓴다. 비계 사본이면 지금 것으로 맞춘다.
  grep -qs "$SCAFFOLD_MARK" "$MOBILE/ios/Acttub/GoogleService-Info.plist" && cp "$MOBILE/GoogleService-Info.plist" "$MOBILE/ios/Acttub/GoogleService-Info.plist"
  if [ ! -d "$MOBILE/ios" ]; then
    say "1/4 expo prebuild -p ios"
    # 실패하면 반쯤 만든 ios/ 를 지운다. 남기면 다음 실행이 prebuild 를 건너뛰고, 표식이 없어 mobile-clean 도 못 지운다.
    (cd "$MOBILE" && CI=1 npx expo prebuild -p ios --no-install) > "$logs/prebuild.log" 2>&1 \
      || { rm -rf "$MOBILE/ios"; die "prebuild 실패: $logs/prebuild.log"; }
    printf '%s: drive.sh mobile-build 가 만든 ios/. drive.sh mobile-clean 이 지운다.\n' "$SCAFFOLD_MARK" > "$MOBILE/ios/.drive-created"
  else say "1/4 ios/ 가 이미 있어 prebuild 를 건너뛴다(새로 만들려면 drive.sh mobile-clean 뒤 다시)"; fi
  say "2/4 pod install"
  (cd "$MOBILE/ios" && (pod install || pod install --repo-update)) > "$logs/pod.log" 2>&1 || die "pod install 실패: $logs/pod.log"
  say "3/4 xcodebuild Debug(시뮬레이터, arm64). 처음엔 20분 안팎"
  # 빌드 산출물은 내장 디스크(ios/build)에 둔다. 외장 볼륨이면 SPM rpath 를 dyld 가 열다 멈춘다.
  (cd "$MOBILE/ios" && xcodebuild -workspace Acttub.xcworkspace -scheme Acttub -configuration Debug -sdk iphonesimulator \
      -destination 'generic/platform=iOS Simulator' -derivedDataPath "$BUILD_DIR/dd" ARCHS=arm64 ONLY_ACTIVE_ARCH=NO \
      CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM= build) > "$logs/xcodebuild.log" 2>&1 \
    || die "xcodebuild 실패: $logs/xcodebuild.log (grep -n 'error:' 로 첫 오류를 본다)"
  say "4/4 조작용 사본 $APP_ID 만들기"
  local src="$BUILD_DIR/dd/Build/Products/Debug-iphonesimulator/Acttub.app"
  [ -d "$src" ] || die "빌드 산출물이 없다: $src"
  rm -rf "$DRIVE_APP"; ditto "$src" "$DRIVE_APP"
  # 기본 기기의 com.acttub.app(다른 작업이 쓰는 앱)을 덮지 않게 번들 id 를 바꾼다. 위젯(PlugIns)은 조작 대상이 아니라 뺀다.
  /usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier $APP_ID" -c "Set :CFBundleDisplayName $APP_LABEL" "$DRIVE_APP/Info.plist"
  /usr/libexec/PlistBuddy -c "Delete :NSAppTransportSecurity" "$DRIVE_APP/Info.plist" 2>/dev/null || true
  /usr/libexec/PlistBuddy -c "Add :NSAppTransportSecurity dict" -c "Add :NSAppTransportSecurity:NSAllowsArbitraryLoads bool true" "$DRIVE_APP/Info.plist"
  rm -rf "$DRIVE_APP/PlugIns"
  # 주소 종류(exp+acting-app·acttub·구글 등)를 뺀다. 남기면 같은 기기에서 다른 작업의 `expo start` 가 연 주소를
  # 이 사본이 받아 그 작업을 가로채고 이 사본은 강제로 꺼진다. 개발 서버 주소는 실행 인자(--initialUrl)로 준다.
  /usr/libexec/PlistBuddy -c "Delete :CFBundleURLTypes" "$DRIVE_APP/Info.plist" 2>/dev/null || true
  codesign -f -s - "$DRIVE_APP" >/dev/null 2>&1 || die "codesign 실패"
  git -C "$REPO" rev-parse HEAD > "$BUILD_DIR/built-from"
  say "빌드 끝: $DRIVE_APP ($(git -C "$REPO" rev-parse --short HEAD) 기준. JS 는 Metro 가 지금 트리에서 준다)"
}
write_scaffold() {
  # 시뮬레이터에서 구글 로그인은 비밀번호에서 막힌다. 로그인 화면의 구글 버튼만 개발용 로그인(provider development)으로
  # 바꿔 끼운다. 추적 파일은 고치지 않는다: .drive-scaffold/ 에 Metro 설정과 대체 모듈을 두고, 이 실행의 Metro 에만
  # EXPO_OVERRIDE_METRO_CONFIG 로 그 설정을 준다. 이 폴더는 .gitignore 에 있고 down 이 지운다.
  local id="$1"
  mkdir -p "$SCAFFOLD_DIR"
  cp "$SKILL_DIR/scaffold/metro.config.js" "$SCAFFOLD_DIR/metro.config.js"
  sed "s/__DRIVE_LOGIN_ID__/$id/" "$SKILL_DIR/scaffold/provider-sdk.ts" > "$SCAFFOLD_DIR/provider-sdk.ts"
}
remove_scaffold() { rm -rf "$SCAFFOLD_DIR"; }
cmd_mobile_up() {
  local api_port clone=0 udid metro_port id run dev_login="${DRIVE_DEV_LOGIN:-1}"
  [ "${1:-}" = --clone ] && clone=1
  api_port="$(st_get api_port)"; run="$(st_get run)"
  pid_alive "$(st_get api_pid)" || die "API 가 떠 있지 않다. 먼저 drive.sh up"
  [ -d "$DRIVE_APP" ] || die "조작용 앱이 없다. 먼저 drive.sh mobile-build"
  [ "$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$DRIVE_APP/Info.plist" 2>/dev/null)" = "$APP_ID" ] \
    || die "조작용 앱의 번들 id 가 $APP_ID 가 아니다(옛 빌드). drive.sh mobile-build 를 다시 돌린다"
  [ "$(cat "$BUILD_DIR/built-from" 2>/dev/null)" = "$(git -C "$REPO" rev-parse HEAD)" ] \
    || say "note 앱 네이티브는 $(cut -c1-9 "$BUILD_DIR/built-from") 에서 구웠다. 네이티브(app.json·plugins·package.json)가 바뀌었으면 mobile-clean 뒤 mobile-build"
  if pid_alive "$(st_get metro_pid)"; then
    # 다시 빌드한 앱만 갈아 끼울 때: 떠 있는 Metro·기기·비계를 그대로 쓴다.
    udid="$(st_get sim_udid)"; metro_port="$(st_get metro_port)"; id="$(st_get login_id)"
    say "Metro :$metro_port 가 떠 있어 앱만 다시 설치한다"
  else
    # 여기서 실패하면 Metro·복제 기기·비계를 걷는다. 남기면 다음 mobile-up 이 위의 재사용 길로 가서 비계 확인을 건너뛴다.
    trap 'rc=$?; [ $rc -ne 0 ] && { say "mobile-up 실패 — 모바일을 정리한다"; mobile_teardown >/dev/null 2>&1 || true; }' EXIT
    udid="$(sim_udid)"; [ -n "$udid" ] || die "시뮬레이터 '$SIM_NAME' 이 없다"
    if [ "$clone" = 1 ]; then
      # 켜진 기기는 복제되지 않는다(SimError 405). 기본 기기를 다른 작업이 켜 두었으면 꺼진 다른 기기를 DRIVE_SIM_NAME 으로 고른다.
      xcrun simctl list devices | grep -F "($udid)" | grep -q "(Shutdown)" \
        || die "'$SIM_NAME' 이 켜져 있어 복제할 수 없다. 꺼진 기기를 고른다: DRIVE_SIM_NAME='<기기 이름>' drive.sh mobile-up --clone (목록: xcrun simctl list devices)"
      udid="$(xcrun simctl clone "$udid" "$SIM_NAME drive-$run")" || die "복제 실패"
      st_set sim_clone 1
    fi
    st_set sim_udid "$udid"
    xcrun simctl boot "$udid" 2>/dev/null || true; xcrun simctl bootstatus "$udid" -b >/dev/null
    # mobile-up 마다 새 id 다. 같은 up 안에서는 키체인에 남은 지난 로그인이 이어진다(SKILL.md 「Launch」). 같은 계정은 DRIVE_LOGIN_ID 로 준다.
    id="${DRIVE_LOGIN_ID:-drive-$(date +%H%M%S)}"; st_set login_id "$id"
    [ "$dev_login" = 1 ] && write_scaffold "$id"
    metro_port="$(free_port "${DRIVE_METRO_PORT:-18081}")"; st_set metro_port "$metro_port"
    say "Metro :$metro_port (API http://127.0.0.1:$api_port, 캐시 비움)"
    ( cd "$MOBILE" && eval "$(eas_env)" && export EXPO_PUBLIC_API_URL="http://127.0.0.1:$api_port" EXPO_NO_TELEMETRY=1 \
        && { [ "$dev_login" != 1 ] || export EXPO_OVERRIDE_METRO_CONFIG="$SCAFFOLD_DIR/metro.config.js"; } \
        && exec npx expo start --dev-client --localhost --port "$metro_port" --clear ) < /dev/null > "$STATE/logs/metro.log" 2>&1 &
    st_set metro_pid "$!"
    wait_for 120 "$(st_get metro_pid)" "Metro" sh -c "curl -fsS http://127.0.0.1:$metro_port/status | grep -q running"
    # Expo 가 EXPO_OVERRIDE_METRO_CONFIG 를 무시하면 구글 버튼이 진짜 구글 로그인으로 가서 비밀번호에서 막힌다. 여기서 멈춘다.
    [ "$dev_login" != 1 ] || grep -q "$SCAFFOLD_MARK" "$STATE/logs/metro.log" \
      || die "Metro 가 비계 설정($SCAFFOLD_DIR/metro.config.js)을 읽지 않았다. 로그: $STATE/logs/metro.log"
    trap - EXIT
  fi
  say "앱 설치·실행 ($udid)"
  xcrun simctl uninstall "$udid" "$APP_ID" >/dev/null 2>&1 || true
  xcrun simctl install "$udid" "$DRIVE_APP"
  # 개발 메뉴가 첫 화면을 덮지 않게 한다(expo-dev-menu DevMenuPreferences 의 키. DisableAutoLaunch 는 한 번 읽으면 지워져 실행마다 쓴다).
  local k; for k in "EXDevMenuIsOnboardingFinished -bool YES" "EXDevMenuShowsAtLaunch -bool NO" \
      "EXDevMenuDisableAutoLaunch -bool YES" "EXDevMenuShowFloatingActionButton -bool NO"; do
    # shellcheck disable=SC2086
    xcrun simctl spawn "$udid" defaults write "$APP_ID" $k
  done
  xcrun simctl launch --terminate-running-process "$udid" "$APP_ID" --initialUrl "http://127.0.0.1:$metro_port" >/dev/null
  log_action "mobile-up udid=$udid metro=:$metro_port login_id=$id"
  say "켜짐. 첫 번들은 1~3분 걸린다. 준비 확인: drive.sh axe describe-ui 에 로그인 화면 글자가 보이면 된다"
}
cmd_mobile_clean() {
  # mobile-build 가 만든 것만 지운다(ios/ 는 표식이 있을 때만).
  [ -f "$MOBILE/ios/.drive-created" ] && rm -rf "$MOBILE/ios"
  grep -qs "$SCAFFOLD_MARK" "$MOBILE/GoogleService-Info.plist" && rm -f "$MOBILE/GoogleService-Info.plist"
  rm -rf "$REPO/.scratch/drive-app/build-logs"
  say "모바일 빌드 산출물을 지웠다"
}
cmd_axe() {
  local udid; udid="$(st_get sim_udid)"; [ -n "$udid" ] || die "시뮬레이터가 없다(drive.sh mobile-up)"
  case "${1:-}" in
    tap|touch|swipe|type|key|key-sequence|button|gesture)
      # 같은 기기를 다른 작업이 쓰면 그 앱이 앞으로 나올 수 있다. 앞에 있는 앱이 조작용 앱일 때만 누른다.
      local front; front="$(axe describe-ui --udid "$udid" 2>/dev/null | python3 -c 'import json,sys
d=json.load(sys.stdin); d=d[0] if isinstance(d,list) else d; print(d.get("AXLabel") or "")' 2>/dev/null || true)"
      [ "$front" = "$APP_LABEL" ] || die "앞에 있는 앱이 조작용 앱이 아니다('${front:-없음}'). drive.sh shot 으로 화면을 보고, 다른 작업의 앱이면 기다리거나 mobile-up --clone 으로 옮긴다" ;;
  esac
  log_action "axe $*"
  axe "$@" --udid "$udid"
}
cmd_wait_ui() {
  # 화면 접근성 트리에 글자가 나타날 때까지 기다린다. 첫 번들·화면 전환 대기용.
  [ $# -ge 1 ] || die "drive.sh wait-ui <글자> [초, 기본 60]"
  local udid text="$1" secs="${2:-60}" end; udid="$(st_get sim_udid)"; [ -n "$udid" ] || die "시뮬레이터가 없다"
  end=$(( $(date +%s) + secs ))
  while [ "$(date +%s)" -lt "$end" ]; do
    # JSON 을 풀어 이름·값에서 찾는다. 날 출력은 "/" 를 "\/" 로 적어 글자 그대로 grep 하면 놓친다.
    axe describe-ui --udid "$udid" 2>/dev/null | python3 -c 'import json,sys
def walk(n):
    yield str(n.get("AXLabel") or ""); yield str(n.get("AXValue") or "")
    for c in n.get("children") or []: yield from walk(c)
try: d=json.load(sys.stdin)
except Exception: sys.exit(1)
sys.exit(0 if any(sys.argv[1] in t for r in (d if isinstance(d,list) else [d]) for t in walk(r)) else 1)' "$text" \
      && { say "보임: $text"; return 0; }
    sleep 2
  done
  die "$secs 초 안에 '$text' 가 화면에 없다(drive.sh shot 으로 지금 화면을 남겨 본다)"
}
cmd_shot() {
  [ $# -eq 1 ] || die "drive.sh shot <name>"
  local udid e; udid="$(st_get sim_udid)"; [ -n "$udid" ] || die "시뮬레이터가 없다"
  e="$(evid)/mobile"; mkdir -p "$e"
  xcrun simctl io "$udid" screenshot "$e/$1.png" >/dev/null 2>&1
  axe describe-ui --udid "$udid" > "$e/$1.ui.json" 2>/dev/null || true
  log_action "shot mobile/$1"
  say "$e/$1.png"
}

cmd="${1:-}"; [ $# -gt 0 ] && shift
case "$cmd" in
  up) cmd_up "$@" ;;
  doctor) cmd_doctor "$@" ;;
  down) cmd_down "$@" ;;
  evidence) cmd_evidence ;;
  note) cmd_note "$@" ;;
  api) cmd_api "$@" ;;
  dev-login) cmd_dev_login "$@" ;;
  sql) cmd_sql "$@" ;;
  web-run) cmd_web_run "$@" ;;
  mobile-build) cmd_mobile_build "$@" ;;
  mobile-up) cmd_mobile_up "$@" ;;
  mobile-down) cmd_mobile_down "$@" ;;
  mobile-clean) cmd_mobile_clean "$@" ;;
  axe) cmd_axe "$@" ;;
  shot) cmd_shot "$@" ;;
  wait-ui) cmd_wait_ui "$@" ;;
  *) sed -n '2,20p' "${BASH_SOURCE[0]}"; exit 2 ;;
esac
