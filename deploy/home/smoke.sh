#!/usr/bin/env bash
# 홈서버 compose 스택의 스모크 테스트 — 이미지 셋 + 배포 스크립트(deploy.sh) + web·api·db·ops.
#
#   deploy/home/smoke.sh                # 어느 디렉토리에서 실행해도 된다
#   SMOKE_KEEP=1 deploy/home/smoke.sh   # 실패 원인을 보려고 스택·이미지·디렉토리를 남긴다
#   SMOKE_RESTORE=false deploy/home/smoke.sh  # 10 단계(restore-db.sh 왕복)를 건너뛴다 — CI 가 복원과 무관한 PR 에서 쓴다
#   SMOKE_BUILD_ONLY=1 SMOKE_EXPORT_API_IMAGE=… SMOKE_EXPORT_WEB_IMAGE=… deploy/home/smoke.sh
#                                       # 1·2 단계(api·web 이미지 빌드·검사)만 하고 이미지를 남긴다 — CI 모니터링 잡이 쓴다. ops 는 굽지 않는다
#   SMOKE_BUILD_CACHE=read|write deploy/home/smoke.sh  # API 이미지 레이어를 GitHub Actions 캐시에서 읽는다(write 는 쓰기도) — CI 전용(러너 토큰 필요)
#
# 로컬과 CI(ci.yml 의 smoke 잡)가 같은 명령으로 돈다. 임시 디렉토리가 서버의 프로젝트 디렉토리
# (/svc/acttub/<env>: compose.yml·.env·release.env) 노릇을 하고, 스택은 맨손 compose 가 아니라
# **실제 배포 스크립트 deploy.sh 로** 띄운다. 그래서 한 번에 Dockerfile·compose·healthcheck·rewrites·
# Flyway(빈 Postgres 에서 V1 부터)·배포 스크립트의 대기·대조 논리가 함께 걸린다.
#
# 무엇을 판정하나 (SOMA-489 조각 01·02·03·06 수락 조건) — 번호는 아래 본문의 절 번호와 같다
#   1. apps/api 의 jar 로 API 이미지가 빌드되고(구운 커밋을 담는다) ffmpeg·ffprobe·curl·tesseract(한국어) 가 안에 있고
#      자식 자바로 문서를 읽으며 non-root 로 돈다
#   2. 저장소 루트를 컨텍스트로 웹 이미지가 build-arg(사이트 URL·Sentry·PostHog·커밋)를 받아 빌드되고,
#      안에는 standalone·.next/static·public 만 있다 — 소스 트리·.env 가 없고 prebuild 산출물(Pretendard)이
#      들어 있으며 non-root 로 돈다
#   3. 임시 디렉토리에 compose.yml·proxy/nginx.conf 사본과 테스트용 .env 를 둔다(서버의 프로젝트 디렉토리 흉내)
#   4. deploy.sh 가 release.env 를 쓰고 → pull → up → healthy 대기 → proxy 경유 /health 의 commit(api 이미지가 구워진 커밋)
#      대조까지 초록으로 끝난다(빈 볼륨. Flyway 는 api 기동의 일부). 도는 서비스는 api·db·proxy·web 뿐이고
#      호스트 포트를 publish 하지 않는다
#   5. api 컨테이너 안에서 curl /health → 200, "status":"ok", services 목록, commit == 커밋 앞 7자. JVM 의 캐리어 수가 Dockerfile 의 값이고
#      묶임 기록이 돌며 임시 파일은 /dev/shm 에 있다. 부모를 잃은 프로세스가 끝나면 남지 않는다
#   6. web 컨테이너 안에서 GET / → 200(사이트 URL 이 HTML 에 새겨짐), GET /health → 200 이고 본문이 api 의
#      것과 같다(rewrites 가 http://api:8080 으로 넘기고 front 망의 그 이름은 proxy 다), /fonts/pretendard/* → 200.
#      proxy 경유(터널이 보는 길) /health 도 같다 — 그 길은 proxy:3000 → web(rewrites) → proxy:8080 → api 다. 터널이 보는
#      /v2/* 는 proxy:3000 → api 로 바로 가고, 1024바이트가 넘는 JSON 을 gzip 으로 준다.
#      web 안의 api, edge 망의 web 이 proxy 하나로만 풀린다(망 별칭)
#   2-1. 루트 컨텍스트로 ops 이미지가 운영 호스트 build-arg 로 빌드되고(비면 거부한다) dist·운영 의존성만 담으며 non-root 로 돈다
#   6-1. ops(ops 프로필)가 healthy 이고 edge 망의 ops 는 하나로, ops 안의 api 는 proxy 하나로만 풀린다. 터널 자리에서 운영
#      Host·X-Forwarded-Proto: https 로 로그인하면 302 와 Secure 세션 쿠키, ad 주소의 / 는 광고 관리로 넘긴다. 로그인 뒤 관리자 API 만
#      읽는 화면(/ops/blog)이 front 망의 api(proxy:8080)를 거쳐 api 에서 200 을 받는다 — acttub.com 은 컨테이너 안에서 막아 둔다
#   7. Flyway 로그에 V1 부터 db/migration 의 최대 번호까지 적용됐다
#   8. 필수 env 하나가 빠지면 compose 가 컨테이너를 만들기 전에 이름을 찍고 거부한다
#   8-1. ops 필수 값이 빠지면 deploy.sh 가 9단계에서 빨강이고 ops healthcheck 가 찍은 .env 이름을 보여 준다. 되돌리면 초록
#   9. 같은 이미지로 deploy.sh 를 다시 돌리면 초록이고 컨테이너가 하나도 바뀌지 않는다(멱등 — 두 번 해도 결과가 같다).
#      web 이미지만 바꾸면 web 만 새 컨테이너이고 api 는 그대로다
#   9-1. ops 프로필을 끈 배포는 떠 있는 ops 를 새 이미지로 맞추고, 내린 ops 는 띄우지 않는다. 내린 뒤 이름으로 띄우면
#      release.env 의 이미지로 healthy 다(DEPLOY-HOME §3 의 필요할 때만 띄우기)
#  10. restore-db.sh 왕복 — 지금 DB 를 pg_dump -Fc 로 뜬 뒤 바꾸고 복원하면 덤프 시점으로 돌아온다(행 수·manifest 일치,
#      Flyway "up to date", 컨테이너 재생성 없음). 깨진 덤프·행 수 불일치는 exit≠0 이고 원래 DB 가 그대로다
#      (백업 복구와 DB 옮기기가 같은 스크립트를 쓴다). 백업 뒤에 탈퇴한 회원은 --reclose 로 다시 닫힌다
#  11. 무중단 재배포(SOMA-700) — 터널 자리에서 부하를 건 채 다른 커밋의 이미지로 배포하면 실패한 요청이 0 이고, 옛 판과 새 판이
#      둘 다 응답했으며, 끝나면 api·web 이 새 컨테이너 하나씩이고 proxy 는 그대로다. 새 api 의 Flyway 는 up to date
#  12. 새 판이 healthy 가 못 되면(대기 시간 초과) exit≠0 이고 컨테이너·release.env·응답 commit 이 그대로다. api 만 바뀐
#      배포는 web 을 새로 띄우지 않는다
#      (나머지 빨강은 deploy-test.sh 가 가짜 docker 로 반증한다)
#  13. 격리된 모형 앱과 실제 nginx로 commit 불일치 되돌리기·롤백 중 긴 요청·같은 태그 재빌드·재실행 무변경을 검증한다
#   테스트용 .env 의 COMPOSE_PROFILES 는 ops 하나라 cloudflared(edge)·backup·pron 은 빠진다.
#
# 저장소 루트는 스크립트 위치로 찾고, 임시 파일은 mktemp 로 만들며, 프로젝트명·이미지 태그에 pid 를
# 붙여 옆 실행과 섞이지 않는다. 실패하면 컨테이너 로그를 찍고 exit≠0, 정리는 trap 이 보장한다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HOME_DIR="$ROOT/deploy/home"
API_DIR="$ROOT/apps/api"
MIGRATIONS="$API_DIR/src/main/resources/db/migration"

PROJECT="soma489-smoke-$$"
IMAGE="acttub-api:$PROJECT"
WEB_IMAGE="acttub-web:$PROJECT"
OPS_IMAGE="acttub-ops:$PROJECT"
OPS_PASSWORD=smoke-ops-password
# 서버의 /svc/acttub/<env> 노릇. compose.yml 사본·테스트용 .env 가 들어가고 release.env 는 deploy.sh 가 쓴다.
WORK="$(mktemp -d "${TMPDIR:-/tmp}/$PROJECT.XXXXXX")"

# compose 는 두 곳에서 env 를 읽는다 — 파일 안 ${...} 치환은 --env-file 로, 컨테이너 환경은
# compose.yml 의 env_file 로. 둘 다 같은 두 파일을 가리켜야 한다. deploy.sh 도 같은 형태로 부른다.
# compose_with <.env 경로> <compose 인자...>  — 8 단계가 다른 .env 로 같은 명령을 부른다.
compose_with() {
  local env_file="$1"; shift
  docker compose -p "$PROJECT" -f "$WORK/compose.yml" \
    --project-directory "$WORK" \
    --env-file "$env_file" --env-file "$WORK/release.env" "$@"
}
compose() { compose_with "$WORK/.env" "$@"; }

step() { printf '\n▶ %s\n' "$*"; }
fail() { printf '✗ %s\n' "$*" >&2; exit 1; }

# 성공한 앱 이미지를 후속 모니터링 검사에 재사용하는 선택 기능. 기본 정리는 그대로다.
if [ -n "${SMOKE_EXPORT_API_IMAGE:-}${SMOKE_EXPORT_WEB_IMAGE:-}" ]; then
  [ -n "${SMOKE_EXPORT_API_IMAGE:-}" ] && [ -n "${SMOKE_EXPORT_WEB_IMAGE:-}" ] \
    || fail "SMOKE_EXPORT_API_IMAGE·SMOKE_EXPORT_WEB_IMAGE를 함께 지정한다"
  for export_image in "$SMOKE_EXPORT_API_IMAGE" "$SMOKE_EXPORT_WEB_IMAGE"; do
    [[ "$export_image" =~ ^[a-zA-Z0-9][a-zA-Z0-9._/:-]*$ ]] || fail "내보낼 이미지 태그가 유효하지 않다"
  done
fi

cleanup() {
  local status=$?
  if [ "${SMOKE_KEEP:-}" = "1" ]; then
    printf '\n(SMOKE_KEEP=1) 남겨 둔 것: 프로젝트 %s, 이미지 %s·%s·%s, 디렉토리 %s\n' "$PROJECT" "$IMAGE" "$WEB_IMAGE" "$OPS_IMAGE" "$WORK"
    return $status
  fi
  # 실패했으면 내리기 전에 무엇이 떠 있었고 api·web 이 무슨 말을 남겼는지 찍는다 — CI 에서는 이것이 유일한 단서다.
  # 프로젝트 이름만으로 부른다: compose 파일·env 파일 없이도 라벨로 컨테이너·볼륨·네트워크를 찾으므로
  # release.env 가 아직 없을 때(deploy.sh 전에 죽음)도 된다.
  if [ "$status" -ne 0 ]; then
    step "실패 — 컨테이너 상태·로그 (프로젝트 $PROJECT)"
    docker compose -p "$PROJECT" ps -a 2>/dev/null || true
    docker compose -p "$PROJECT" logs --no-color --tail 60 api 2>/dev/null || true
    docker compose -p "$PROJECT" logs --no-color --tail 30 web 2>/dev/null || true
    docker compose -p "$PROJECT" logs --no-color --tail 30 proxy 2>/dev/null || true
    docker compose -p "$PROJECT" logs --no-color --tail 30 ops 2>/dev/null || true
  fi
  step "정리 (down -v, 이미지 삭제)"
  docker rm -f "$PROJECT-load" >/dev/null 2>&1 || true
  docker compose -p "$PROJECT" down -v --remove-orphans >/dev/null 2>&1 || true
  docker image rm -f "$IMAGE" "$WEB_IMAGE" "$OPS_IMAGE" "$IMAGE-next" "$WEB_IMAGE-next" "$IMAGE-third" "$WEB_IMAGE-alt" "$OPS_IMAGE-next" >/dev/null 2>&1 || true
  rm -rf "$WORK"
  return $status
}
trap cleanup EXIT

command -v docker >/dev/null || fail "docker 가 없다"
docker compose version >/dev/null 2>&1 || fail "docker compose 가 없다"
[ -x "$HOME_DIR/deploy.sh" ] || fail "배포 스크립트가 없다: deploy/home/deploy.sh"

# build_image <태그> <docker build 인자...> — 진행 로그는 파일로 받고, 실패했을 때만 끝부분을 보여 준다
# (CI 에서 --quiet 로 지우면 어느 RUN 이 왜 죽었는지 알 수 없다).
build_image() {
  local tag="$1" log="$WORK/build-${1%%:*}.log"; shift
  if ! docker build --progress=plain -t "$tag" "$@" >"$log" 2>&1; then
    tail -80 "$log" >&2
    # 로그 파일은 정리(rm -rf $WORK)와 함께 사라진다 — 경로를 알려 줘도 소용없다.
    fail "이미지 빌드 실패: $tag (위는 로그 끝 80줄. 전체는 SMOKE_KEEP=1 로 다시 돌리면 임시 디렉토리의 build-*.log 에 남는다)"
  fi
}

# 이미지에 굽는 커밋. deploy.sh 는 /health 의 commit 을 api 이미지에 구운 이 값과 대조한다.
COMMIT="$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo 0123456789abcdef0123456789abcdef01234567)"

# ── 1. jar → API 이미지 ────────────────────────────────────────────────────────
step "jar 빌드 (apps/api ./gradlew bootJar)"
# 러너에 데몬을 남기지 않도록 CI 에서만 --no-daemon.
(cd "$API_DIR" && ./gradlew --quiet --console=plain ${CI:+--no-daemon} bootJar)
[ -f "$API_DIR/build/libs/acting-api.jar" ] || fail "jar 가 없다: apps/api/build/libs/acting-api.jar"

step "API 이미지 빌드 → $IMAGE (컨텍스트 apps/api)"
# SMOKE_BUILD_CACHE 가 있으면 apt(ffmpeg·tesseract) 레이어를 Actions 캐시(범위 acttub-api, deploy.yml 과 같다)에서 읽는다.
# 쓰기(write)는 매일 dev schedule 만 한다 — 바뀌는 jar 레이어까지 올려 쓰는 실행은 아끼는 만큼 느려진다. 웹 이미지는 캐시하지
# 않는다 — node_modules 레이어를 받는 시간이 pnpm install 보다 길다(SOMA-1076 실측).
api_cache=()
case "${SMOKE_BUILD_CACHE:-}" in
  read) api_cache=(--cache-from type=gha,scope=acttub-api) ;;
  write) api_cache=(--cache-from type=gha,scope=acttub-api --cache-to type=gha,mode=max,ignore-error=true,scope=acttub-api) ;;
esac
build_image "$IMAGE" ${api_cache[@]+"${api_cache[@]}"} --build-arg GIT_COMMIT="$COMMIT" "$API_DIR"

step "이미지 안에 ffmpeg·ffprobe·curl·tesseract(한국어) 가 있고 non-root 로 돈다"
# ENTRYPOINT 가 java 라 --entrypoint 로 바꿔 부른다. 첫 줄만 보여 준다(head 는 pipefail 과 충돌).
image_has() {
  local cmd="$1" out; shift
  out="$(docker run --rm --entrypoint "$cmd" "$IMAGE" "$@" 2>/dev/null)" || fail "이미지 안에 $cmd 가 없다"
  printf '  %s\n' "${out%%$'\n'*}"
}
image_has ffmpeg -version
image_has ffprobe -version
image_has curl --version
# 그림 PDF 대본의 글자 인식(DocumentText)은 tesseract 가 없으면 조용히 「읽지 못함」으로 돌아간다 — 여기서 잡는다.
langs="$(docker run --rm --entrypoint tesseract "$IMAGE" --list-langs 2>/dev/null)" || fail "이미지 안에 tesseract 가 없다"
grep -qx kor <<<"$langs" || fail "이미지 안에 tesseract 한국어 데이터가 없다"
echo "  tesseract kor"
# 문서를 읽는 자식 자바(DocumentProcess)는 실행 jar 안의 라이브러리를 풀어 띄운다. 시험은 펼친 클래스로 돌아 이 길을 밟지 않는다 — 여기서 잡는다.
read_document='cat > /tmp/sample.pdf && java -Dloader.main=com.acttub.actingapi.integration.document.DocumentText -cp /app/acting-api.jar org.springframework.boot.loader.launch.PropertiesLauncher /tmp/sample.pdf'
document="$(docker run --rm -i --entrypoint sh "$IMAGE" -c "$read_document" 2>/dev/null <<'PDF'
%PDF-1.4
1 0 obj <</Type/Catalog/Pages 2 0 R>> endobj
2 0 obj <</Type/Pages/Kids[3 0 R]/Count 1>> endobj
3 0 obj <</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/Resources<</Font<</F 5 0 R>>>>>> endobj
4 0 obj <</Length 34>> stream
BT /F 12 Tf 9 99 Td (acttub) Tj ET
endstream endobj
5 0 obj <</Type/Font/Subtype/Type1/BaseFont/Helvetica>> endobj
trailer <</Root 1 0 R>>
PDF
)" || fail "이미지 안에서 문서를 읽지 못한다"
[ "$document" = $'text\nacttub' ] || fail "이미지 안에서 읽은 글이 다르다: $document"
echo "  문서 읽기(자식 자바)"
# assert_non_root <이미지> → uid 를 찍고 0 이면 fail. api·web 이미지가 같은 검사를 받는다.
assert_non_root() {
  local uid
  uid="$(docker run --rm --entrypoint id "$1" -u)"
  [ "$uid" != "0" ] || fail "$1 이 root(uid 0)로 돈다"
  echo "  uid=$uid"
}
assert_non_root "$IMAGE"

# ── 2. 웹 이미지 (컨텍스트 = 저장소 루트, 워크스페이스 lockfile 때문) ───────────
step "웹 이미지 빌드 → $WEB_IMAGE (컨텍스트 $ROOT, build-arg 는 테스트 값)"
# build-arg 를 받아 빌드가 통과하는지를 본다. 값이 번들까지 갔는지는 아래 6 단계에서 사이트 URL 하나로
# 확인한다(랜딩 HTML 의 canonical·og:url 에 새겨진다). 호스트는 전부 .invalid — DSN 으로 에러가 나도
# 어디로도 가지 않는다.
SITE_URL=https://smoke.acttub.invalid
build_image "$WEB_IMAGE" -f "$ROOT/apps/web/Dockerfile" \
  --build-arg API_ORIGIN=http://api:8080 \
  --build-arg NEXT_PUBLIC_SITE_URL="$SITE_URL" \
  --build-arg NEXT_PUBLIC_SENTRY_DSN=https://smoke@sentry.invalid/1 \
  --build-arg NEXT_PUBLIC_SENTRY_ENV=smoke \
  --build-arg NEXT_PUBLIC_POSTHOG_KEY=smoke-posthog-key \
  --build-arg NEXT_PUBLIC_APP_COMMIT="$COMMIT" \
  "$ROOT"

step "웹 이미지 안: standalone·static·public 만 있고 소스·.env 가 없다, non-root"
# 런타임 이미지는 node 만 있다(curl 없음). CMD 가 node server.js 라 --entrypoint 로 sh 를 부른다.
web_sh() { docker run --rm --entrypoint sh "$WEB_IMAGE" -c "$1"; }
web_sh 'test -f /app/apps/web/server.js' || fail "standalone 의 server.js 가 없다"
web_sh 'test -d /app/apps/web/.next/static' || fail ".next/static 이 없다(스타일 없는 화면이 뜬다)"
# 디렉토리가 없으면 ls 가 비영이라 $(...) 가 실패한다 — || true 로 받아야 아래 fail 이 메시지를 낸다
# (pipefail 아래서 head 로 자르면 set -e 가 조용히 끝낸다). 첫 줄은 image_has 처럼 ${out%%...} 로 뽑는다.
out="$(web_sh 'ls /app/apps/web/public/fonts/pretendard 2>/dev/null' || true)"
font_ver="${out%%$'\n'*}"
[ -n "$font_ver" ] || fail "public/fonts/pretendard 가 없다 — prebuild(copy-pretendard.mjs)가 돌지 않았다"
echo "  server.js · .next/static · public/fonts/pretendard/$font_ver"
# standalone 에는 Next 가 트레이싱한 데이터 파일 둘이 원래 경로 그대로 들어온다 — OG 이미지 폰트
# (src/lib/seo/fonts/og-font-subset.ttf)와 /admissions 의 notices.json(../api/src/main/resources/...).
# 그래서 src/ 디렉토리 유무가 아니라 소스 파일(.ts/.tsx)·next.config·tests·.git·.env 의 유무로 판정한다.
leaked="$(web_sh 'find /app/apps -path "*/node_modules" -prune -o \( -name "*.ts" -o -name "*.tsx" -o -name "next.config.*" \) -print; for p in /app/apps/web/tests /app/.git; do [ -e "$p" ] && echo "$p"; done; find /app -name ".env*" -print; true')"
[ -z "$leaked" ] || fail "이미지에 소스·설정·.env 가 들어갔다: $leaked"
echo "  소스·설정·.env 없음"
assert_non_root "$WEB_IMAGE"

if [ "${SMOKE_BUILD_ONLY:-}" = 1 ]; then
  [ -n "${SMOKE_EXPORT_API_IMAGE:-}" ] || fail "SMOKE_BUILD_ONLY=1 은 SMOKE_EXPORT_API_IMAGE·SMOKE_EXPORT_WEB_IMAGE 와 함께 쓴다"
  docker tag "$IMAGE" "$SMOKE_EXPORT_API_IMAGE"
  docker tag "$WEB_IMAGE" "$SMOKE_EXPORT_WEB_IMAGE"
  printf '\n✔ 이미지 빌드·검사 통과 (SMOKE_BUILD_ONLY=1) — 보존: %s · %s\n' "$SMOKE_EXPORT_API_IMAGE" "$SMOKE_EXPORT_WEB_IMAGE"
  exit 0
fi

# ── 2-1. ops 이미지 (컨텍스트 = 저장소 루트) ───────────────────────────────────
# 이미지만 굽는 모니터링 잡(SMOKE_BUILD_ONLY)은 api·web 만 쓰므로 그 뒤에 굽는다. 호스트는 운영 값이다 — 6-1 이 운영 Host 로
# 로그인과 광고 주소 이동을 본다. 그 값이 아니면 Astro 가 요청을 http://localhost 로 보고 둘 다 실패한다(allowedDomains).
step "ops 이미지 빌드 → $OPS_IMAGE (컨텍스트 $ROOT, build-arg 는 운영 호스트)"
build_image "$OPS_IMAGE" -f "$ROOT/apps/ops/Dockerfile" \
  --build-arg OPS_HOST=ops.acttub.com \
  --build-arg OPS_ADS_HOSTS=ad.acttub.com,ads.acttub.com \
  "$ROOT"
if docker build -f "$ROOT/apps/ops/Dockerfile" --target build --build-arg OPS_HOST=ops.acttub.com "$ROOT" > "$WORK/build-ops-empty.log" 2>&1; then
  fail "OPS_ADS_HOSTS 없이도 ops 이미지가 빌드됐다"
fi
grep -q 'OPS_HOST·OPS_ADS_HOSTS 가 비어 있다' "$WORK/build-ops-empty.log" || { tail -20 "$WORK/build-ops-empty.log" >&2; fail "빈 build-arg 가 아닌 다른 이유로 실패했다"; }

step "ops 이미지 안: dist·운영 의존성만 있고 소스·테스트 도구·.env 가 없다, non-root"
ops_sh() { docker run --rm --entrypoint sh "$OPS_IMAGE" -c "$1"; }
ops_sh 'test -f /app/apps/ops/dist/server/entry.mjs' || fail "Astro 서버(dist/server/entry.mjs)가 없다"
leaked="$(ops_sh 'find /app/apps/ops -path "*/node_modules" -prune -o \( -name "*.ts" -o -name "*.astro" -o -name "astro.config.*" \) -print; for p in /app/apps/ops/src /app/apps/ops/node_modules/vitest /app/apps/ops/node_modules/typescript; do [ -e "$p" ] && echo "$p"; done; find /app -name ".env*" -print; true')"
[ -z "$leaked" ] || fail "ops 이미지에 소스·개발 의존성·.env 가 들어갔다: $leaked"
echo "  dist/server/entry.mjs · 운영 의존성만"
assert_non_root "$OPS_IMAGE"

# ── 3. 프로젝트 디렉토리 흉내: compose.yml 사본 + 테스트용 .env ─────────────────
# 가짜 값으로 충분해야 한다 — 기동에 실제 외부 호출이 필요하면 이 단계에서 드러난다.
# 웹은 런타임 env 를 받지 않는다(설정은 이미지에 굳어 있다). 그래서 .env 에 웹 몫 키가 없다.
# TUNNEL_TOKEN 은 compose 가 파일 전체를 치환할 때 요구하므로 넣되, COMPOSE_PROFILES 가 ops 하나라
# cloudflared(edge)·backup·pron 은 뜨지 않는다 — 그 값은 어디로도 가지 않는다. ops 값은 합성이다(GitHub 토큰은 쓰이지 않는다).
# release.env 는 여기서 만들지 않는다 — deploy.sh 가 쓰는 것이 이 스모크의 판정 대상이다.
cp "$HOME_DIR/compose.yml" "$WORK/compose.yml"
mkdir "$WORK/proxy" && cp "$HOME_DIR/proxy/nginx.conf" "$WORK/proxy/nginx.conf"
cat > "$WORK/.env" <<ENV
COMPOSE_PROJECT_NAME=$PROJECT
POSTGRES_PASSWORD=smoke-pw
JWT_SECRET=smoke-jwt-secret
ACCOUNT_IDENTITY_HASH_KEY=smoke-identity-hash-key
ACCOUNT_TOKEN_ENCRYPTION_KEY=smoke-token-encryption-key
SITE_URL=$SITE_URL
ADMIN_OPS_TOKEN=smoke-admin-token
GEMINI_COACH_API_KEY=smoke-gemini-key
GEMINI_CHALLENGE_API_KEY=smoke-gemini-key
OPENAI_SCRIPT_SPLIT_API_KEY=smoke-openai-key
OPENAI_MEMORY_API_KEY=smoke-openai-key
AUDITION_ENABLED=false
S3_BUCKET=smoke-bucket
AWS_REGION=ap-northeast-2
AWS_ACCESS_KEY_ID=SMOKEACCESSKEY
AWS_SECRET_ACCESS_KEY=smoke-secret-key
TUNNEL_TOKEN=smoke-tunnel-token-unused
COMPOSE_PROFILES=ops
OPS_ADMIN_PASSWORD=$OPS_PASSWORD
OPS_ADMIN_SECRET=smoke-ops-secret
OPS_ADS_ADMIN_PASSWORD=smoke-ops-ads-password
OPS_GITHUB_TOKEN=smoke-github-token-unused
OPS_TEAM_ACTORS='{"actors":[{"actor":"aaaaaaaa","who":"합성 팀 계정"}]}'
OPS_ADVISORS='{"advisors":[]}'
ENV

# deploy [deploy.sh env...] — 서버에서 부르는 그대로. 이미지는 로컬 태그라 pull 정책만 missing.
deploy() { deploy_images "$IMAGE" "$WEB_IMAGE" "$@"; }
# deploy_images <api 이미지> <web 이미지> [deploy.sh env...] — 9 단계부터 이미지를 바꿔 바뀐 서비스만 새로 띄운다.
deploy_images() {
  local api="$1" web="$2"; shift 2
  (cd "$WORK" && env DEPLOY_PULL_POLICY=missing "$@" "$HOME_DIR/deploy.sh" "$api" "$web" "" "" "$OPS_IMAGE")
}
# api_image_with_commit <태그> <커밋> — 같은 jar 에 다른 커밋을 구운 api 이미지. 다른 커밋의 배포를 흉내 낸다(11·12 단계).
api_image_with_commit() {
  build_image "$1" - <<< "FROM $IMAGE
ENV RENDER_GIT_COMMIT=$2 SENTRY_RELEASE=$2"
}

# ── 4. deploy.sh 로 첫 배포 (빈 볼륨) ──────────────────────────────────────────
step "deploy.sh (빈 볼륨, api 이미지의 커밋 ${COMMIT:0:7}) → release.env·pull·up·healthy 대기·commit 대조"
deploy || fail "deploy.sh 가 첫 배포에서 실패했다"
[ -f "$WORK/release.env" ] || fail "deploy.sh 가 release.env 를 쓰지 않았다"
# 커밋은 release.env 가 아니라 api 이미지가 담는다 — 배포마다 바뀌는 값이 api 설정에 들어가면 바뀐 것이 없어도 다시 띄운다.
! grep -q -e '^RENDER_GIT_COMMIT=' -e '^SENTRY_RELEASE=' "$WORK/release.env" || fail "release.env 에 커밋이 들어갔다"
grep -q "^API_IMAGE=$IMAGE\$" "$WORK/release.env" || fail "release.env 의 API_IMAGE 가 $IMAGE 가 아니다"
grep -q "^WEB_IMAGE=$WEB_IMAGE\$" "$WORK/release.env" || fail "release.env 의 WEB_IMAGE 가 $WEB_IMAGE 가 아니다"
grep -q "^OPS_IMAGE=$OPS_IMAGE\$" "$WORK/release.env" || fail "release.env 의 OPS_IMAGE 가 $OPS_IMAGE 가 아니다"
compose ps

step "켠 프로필(ops)만 떴고(cloudflared·backup·pron 없음) 호스트 포트를 publish 하지 않는다"
running="$(compose ps --services --status running | sort | tr '\n' ' ')"
[ "$running" = "api db ops proxy web " ] || fail "도는 서비스가 api·db·ops·proxy·web 이 아니다: $running"
# EXPOSE 만 된 포트는 "8080/tcp", 호스트에 묶인 포트는 "0.0.0.0:8080->8080/tcp" 로 나온다.
published="$(compose ps --format '{{.Name}} {{.Ports}}' | grep -- '->' || true)"
[ -z "$published" ] || fail "호스트에 publish 된 포트가 있다: $published"
compose ps --format '  {{.Name}} {{.Ports}}'

# ── 5. /health (api 컨테이너 안에서) ───────────────────────────────────────────
step "api 컨테이너 안에서 GET /health"
body="$(compose exec -T api curl -sS -w '\n%{http_code}' http://localhost:8080/health)"
code="${body##*$'\n'}"
json="${body%$'\n'*}"
echo "  $code $json"
[ "$code" = "200" ] || fail "/health 가 $code 를 줬다"
# grep -q/-m1 은 일찍 종료한다. 큰 본문·로그를 printf 로 파이프에 쓰면 SIGPIPE 가 나서
# pipefail 이 정상 응답도 실패로 읽으므로, 변수는 <<< 로 직접 전달한다.
grep -q '"status":"ok"' <<< "$json" || fail "status 가 ok 가 아니다"
grep -Eq '"services":\["[a-z]+"' <<< "$json" || fail "services 목록이 비었다"
grep -q "\"commit\":\"${COMMIT:0:7}\"" <<< "$json" || fail "commit 이 ${COMMIT:0:7} 이 아니다"

step "api 의 JVM 이 이미지에 적은 캐리어 수로 돈다"
carriers="$(grep -oE 'virtualThreadScheduler\.parallelism=[0-9]+' "$API_DIR/Dockerfile" | cut -d= -f2)"
carrier_line="$(compose logs --no-color --no-log-prefix api | grep -F '"virtual thread scheduler"' || true)"
grep -Eq "\"parallelism\":${carriers}[,}]" <<< "$carrier_line" || fail "캐리어 수가 $carriers 가 아니다: $carrier_line"
echo "  parallelism=$carriers"

step "묶임 기록이 돌고(뜰 때 일부러 묶은 줄) 임시 파일이 디스크가 아니라 메모리에 있다"
pin_line="$(compose logs --no-color --no-log-prefix api | grep -F '"carrier pinned"' || true)"
grep -qF 'CarrierPinLog$FirstPin' <<< "$pin_line" || fail "뜰 때 일부러 묶은 줄이 로그에 없다"
compose exec -T api sh -c 'ls /dev/shm/*/*.jfr' || fail "/dev/shm 에 JFR 임시 파일이 없다"

step "api 컨테이너에서 부모를 잃은 프로세스가 끝나면 거둔다(compose 의 init)"
compose exec -T api sh -c 'sleep 0.2 &'
sleep 1
zombies="$(compose exec -T api sh -c 'grep -l "^State:.Z" /proc/[0-9]*/status 2>/dev/null; true')"
[ -z "$zombies" ] || fail "끝난 프로세스가 남아 있다: $zombies"

# ── 6. 웹 경유 (web 컨테이너 안에서) ───────────────────────────────────────────
# 웹 이미지에는 curl 이 없어 node 의 fetch 로 부른다. 서버는 HOSTNAME=0.0.0.0(IPv4)에 묶이므로
# localhost 가 ::1 로 풀리는 경우를 피해 127.0.0.1 로 간다.
# web_get <경로> → 첫 줄 "<상태> <content-type> <바이트>", 그 뒤 본문. 본문은 text/*·json 일 때만 보낸다(앞 200KB
# — 랜딩 HTML·CSS 는 다 들어온다). wasm 같은 이진은 상태 줄만 — NUL 이 $(...) 로 들어오면 bash 5 가 경고를 찍는다.
web_get() {
  compose exec -T web node --input-type=module -e '
    const path = process.argv[1];
    const r = await fetch("http://127.0.0.1:3000" + path);
    const buf = Buffer.from(await r.arrayBuffer());
    const type = r.headers.get("content-type") ?? "-";
    process.stdout.write(`${r.status} ${type} ${buf.length}\n`);
    if (/^(text\/|application\/json)/.test(type)) process.stdout.write(buf.subarray(0, 200_000).toString("utf8"));
  ' -- "$1"
}
# expect_web <경로> <설명> → 200 이 아니면 fail. 본문은 전역 web_body 에 남긴다.
expect_web() {
  local path="$1" what="$2" out status_line
  out="$(web_get "$path")" || fail "web 컨테이너 안에서 GET $path 가 실패했다"
  status_line="${out%%$'\n'*}"
  web_body="${out#*$'\n'}"
  echo "  GET $path → $status_line"
  [ "${status_line%% *}" = "200" ] || fail "$what: GET $path 가 ${status_line%% *} 를 줬다"
}

step "web 컨테이너 안에서 GET / (프리렌더된 랜딩) — build-arg 사이트 URL 이 HTML 에 새겨졌다"
expect_web / "랜딩"
grep -qi '<html' <<< "$web_body" || fail "/ 의 본문이 HTML 이 아니다"
grep -q "$SITE_URL" <<< "$web_body" \
  || fail "/ 의 HTML 에 NEXT_PUBLIC_SITE_URL($SITE_URL)이 없다 — build-arg 가 번들에 들어가지 않았다"

step "web 컨테이너 안에서 GET /health — rewrites 가 api:8080(front 망의 proxy)으로 넘겨 본문이 api 의 것과 같다"
expect_web /health "rewrites"
[ "$web_body" = "$json" ] || fail "web 경유 /health 본문이 api 의 것과 다르다: $web_body"

# proxy_health → 터널이 보는 길(proxy:3000 → web → proxy:8080 → api)의 /health 본문. 런타임 nginx 이미지에는 wget 만 있다.
proxy_health() { compose exec -T proxy wget -q -O - http://127.0.0.1:3000/health; }
proxy_commit() { sed -n 's/.*"commit":"\([^"]*\)".*/\1/p' <<< "$(proxy_health)"; }
step "proxy 안에서 GET :3000/health — 터널이 보는 길의 본문이 api 의 것과 같다"
body="$(proxy_health)" || fail "proxy 경유 /health 를 부르지 못했다"
[ "$body" = "$json" ] || fail "proxy 경유 /health 본문이 api 의 것과 다르다: $body"
echo "  $body"

# 동의 문서 목록은 공개이고 전문을 싣는다(약관 하나가 24KB. api 가 기동할 때 consent-docs/manifest.json 의 판을 심는다) —
# gzip_min_length 1024 를 넘는다. busybox wget 의 -S 는 응답 헤더를 stderr 로 찍는다.
proxy_v2_headers() {
  compose exec -T proxy wget -S -q -O /dev/null --header 'X-Acttub-Client: app/99.0.0' "$@" \
    http://127.0.0.1:3000/v2/consents/documents 2>&1
}
step "proxy 안에서 GET :3000/v2/consents/documents — Accept-Encoding: gzip 이면 gzip·Vary 를 주고, 없으면 압축하지 않는다"
headers="$(proxy_v2_headers --header 'Accept-Encoding: gzip')" || fail "proxy 경유 /v2/consents/documents 가 실패했다: $headers"
grep -qi '^ *Content-Encoding: gzip' <<< "$headers" || fail "Accept-Encoding: gzip 에 gzip 으로 답하지 않았다: $headers"
grep -qi '^ *Vary: .*Accept-Encoding' <<< "$headers" || fail "gzip 응답에 Vary: Accept-Encoding 이 없다: $headers"
headers="$(proxy_v2_headers)" || fail "proxy 경유 /v2/consents/documents 가 실패했다: $headers"
if grep -qi '^ *Content-Encoding:' <<< "$headers"; then
  fail "Accept-Encoding 이 없는데 압축했다: $headers"
fi
echo "  Accept-Encoding: gzip → Content-Encoding: gzip · Vary: Accept-Encoding / 없으면 원문"

# PG 심사 기능은 설정하지 않으면 닫혀 있어야 한다. 두 프록시 모두 API의 JSON 404를 주고,
# 콜백 형태의 쿼리는 프록시·앱 로그에 남기지 않는다. 표식은 실제 키가 아닌 회귀 테스트 문자열이다.
step "PG 심사 기본 비활성·API 직결·콜백 쿼리 로그 비노출"
pg_probe="pg-review-query-probe-$PROJECT"
for pg_port in 3000 8080; do
  compose exec -T web node --input-type=module -e '
    const [port, marker] = process.argv.slice(1);
    const r = await fetch(`http://api:${port}/v2/pg-review/config?authKey=${marker}`, { redirect: "manual" });
    if (r.status !== 404) throw new Error(`PG review must be closed: ${r.status}`);
    await r.json();
  ' -- "$pg_port" "$pg_probe" || fail "PG 심사 경로가 기본 비활성 API로 연결되지 않는다"
done
pg_logs="$(compose logs --no-color proxy api web)"
if grep -Fq "$pg_probe" <<< "$pg_logs"; then
  fail "PG 심사 콜백 쿼리가 컨테이너 로그에 남았다"
fi
echo "  기본 비활성 · 두 API 경로 JSON 404 · 쿼리 표식 비노출"

# 로그 필드(docs/deploy/DEPLOY-HOME.md 「로그」): 터널 자리(proxy:3000)에서 게스트로 요청 하나를 보내면 nginx 의 한 줄(3000)과
# API 의 JSON 요청 줄이 같은 trace_id 를 갖고, API 줄에 내부 사용자 ID 가 있다. 쿼리와 카드 등록 주소의 state 는 어느 로그에도 없다.
step "로그: nginx 한 줄(3000 → api)과 API 줄이 trace_id 로 이어지고 사용자 ID·가린 값이 맞다"
log_probe="log-query-probe-$PROJECT"
guest="$(compose exec -T proxy wget -q -O - --post-data= --header 'X-Acttub-Client: app/99.0.0' \
  http://127.0.0.1:3000/v2/auth/guest)" || fail "게스트를 만들지 못했다"
token="$(sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p' <<< "$guest")"
guest_id="$(sed -n 's/.*"user":{"id":"\([^"]*\)".*/\1/p' <<< "$guest")"
[ -n "$token" ] && [ -n "$guest_id" ] || fail "게스트 응답에서 토큰·ID 를 읽지 못했다: $guest"
compose exec -T proxy wget -q -O /dev/null --header 'X-Acttub-Client: app/99.0.0' --header "Authorization: Bearer $token" \
  --header "X-Acttub-Trace-Id: ffffffffffffffffffffffffffffffff" "http://127.0.0.1:3000/v2/me?probe=$log_probe" || true
# 결제를 켜지 않은 smoke 에서는 빈 주소로 302 를 받아 wget 이 따라가다 실패한다. 로그 줄만 보면 되므로 버린다.
compose exec -T proxy wget -q -O /dev/null --header 'X-Acttub-Client: app/99.0.0' \
  "http://127.0.0.1:3000/v2/billing/web/checkout/state-$log_probe/success?authKey=$log_probe" 2>/dev/null || true
compose logs --no-color --no-log-prefix proxy > "$WORK/proxy.log"
compose logs --no-color --no-log-prefix api > "$WORK/api.log"
python3 - "$guest_id" "$log_probe" "$WORK/proxy.log" "$WORK/api.log" <<'PY' || fail "로그 필드가 맞지 않는다(위 메시지)"
import json, sys
guest_id, probe = sys.argv[1:3]
proxy_log, api_log = (open(path, encoding="utf-8").read() for path in sys.argv[3:5])
def lines(text):
    return [json.loads(l) for l in text.splitlines() if l.startswith("{")]
proxy = [l for l in lines(proxy_log) if l.get("path") == "/v2/me"]
assert len(proxy) == 1 and proxy[0]["port"] == "3000", f"nginx /v2/me 줄이 3000 하나가 아니다: {proxy}"
assert proxy[0]["upstream"].endswith(":8080"), f"3000 의 /v2/me 가 api(8080)로 바로 가지 않았다: {proxy[0]}"
trace = proxy[0]["trace_id"]
assert trace != "f" * 32, f"nginx 줄의 trace_id 가 손님이 보낸 값이다: {trace}"
api = [l for l in lines(api_log) if l.get("message") == "request" and l.get("route") == "/v2/me"]
assert api, "API 의 /v2/me 요청 줄(JSON)이 없다"
assert api[-1]["trace_id"] == trace, f"API 줄의 trace_id 가 nginx 와 다르다: {api[-1]}"
assert api[-1].get("user_id") == guest_id, f"API 줄에 게스트 ID 가 없다: {api[-1]}"
assert any(l.get("path") == "/v2/billing/web/checkout/{state}/success" for l in lines(proxy_log)), "카드 등록 주소의 state 를 가리지 않았다"
assert probe not in proxy_log + api_log, "쿼리나 state 표식이 로그에 남았다"
print(f"  trace_id {trace} · user_id {guest_id} · 쿼리·state 표식 비노출")
PY

# 망 별칭(compose.yml 의 proxy 주석): 진짜 web·api 가 같은 망에 끼어들면 이름이 둘로 풀려 proxy 를 건너뛴다 — 무중단이 조용히
# 깨지는 자리라 망마다 하나로만 풀리는지 본다. edge 망(터널 자리)은 cloudflared 가 없어 웹 이미지의 getent 로 묻는다.
step "망 별칭: web 안의 api 와 edge 망의 web 이 proxy 하나로만 풀린다"
proxy_id="$(compose ps -q proxy)"
proxy_ip() { docker inspect -f "{{(index .NetworkSettings.Networks \"${PROJECT}_$1\").IPAddress}}" "$proxy_id"; }
resolved_from_web="$(compose exec -T web getent ahostsv4 api | awk '{print $1}' | sort -u | tr '\n' ' ')"
[ "$resolved_from_web" = "$(proxy_ip front) " ] || fail "web 안에서 api 가 proxy($(proxy_ip front)) 하나로 풀리지 않는다: $resolved_from_web"
resolved_from_edge="$(docker run --rm --network "${PROJECT}_edge" --entrypoint getent "$WEB_IMAGE" ahostsv4 web | awk '{print $1}' | sort -u | tr '\n' ' ')"
[ "$resolved_from_edge" = "$(proxy_ip edge) " ] || fail "edge 망에서 web 이 proxy($(proxy_ip edge)) 하나로 풀리지 않는다: $resolved_from_edge"
echo "  web → api = ${resolved_from_web}· edge → web = ${resolved_from_edge}"

step "prebuild 산출물이 서빙된다 — /fonts/pretendard/*"
expect_web "/fonts/pretendard/$font_ver/pretendard.css" "Pretendard"
grep -q '@font-face' <<< "$web_body" || fail "pretendard.css 에 @font-face 가 없다"

# ── 6-1. ops (ops 프로필) ───────────────────────────────────────────────────────
# 터널 자리(edge 망)에서 부른다 — 운영의 cloudflared 가 부르는 http://ops:4321 이다. cloudflared 는 원래 Host 를 넘기고 Cloudflare 가
# X-Forwarded-Proto: https 를 붙인다. 그 둘이 있어야 Astro 가 운영 호스트로 본다(allowedDomains). ops·웹 이미지에는 curl 이 없어
# api 이미지의 curl 을 edge 망에 띄워 쓴다.
step "ops: healthy, edge 망의 ops 는 하나로, ops 안의 api 는 proxy 하나로 풀린다"
ops_health="$(compose ps --format '{{.Service}} {{.Health}}' ops)"
[ "$ops_health" = "ops healthy" ] || fail "ops 가 healthy 가 아니다: $ops_health"
ops_id="$(compose ps -q ops)"
ops_edge_ip="$(docker inspect -f "{{(index .NetworkSettings.Networks \"${PROJECT}_edge\").IPAddress}}" "$ops_id")"
resolved_ops="$(docker run --rm --network "${PROJECT}_edge" --entrypoint getent "$WEB_IMAGE" ahostsv4 ops | awk '{print $1}' | sort -u | tr '\n' ' ')"
[ "$resolved_ops" = "$ops_edge_ip " ] || fail "edge 망에서 ops 가 ops 컨테이너($ops_edge_ip) 하나로 풀리지 않는다: $resolved_ops"
resolved_from_ops="$(compose exec -T ops getent ahostsv4 api | awk '{print $1}' | sort -u | tr '\n' ' ')"
[ "$resolved_from_ops" = "$(proxy_ip front) " ] || fail "ops 안에서 api 가 proxy($(proxy_ip front)) 하나로 풀리지 않는다: $resolved_from_ops"
echo "  edge → ops = ${resolved_ops}· ops → api = ${resolved_from_ops}"
# 스모크의 ops 가 실제 운영(acttub.com)에 닿지 않게 컨테이너 안에서 막는다. 앱이 관리자 API 를 운영 주소로 부르면 아래 대조가
# 연결 실패로 드러난다.
docker exec -u 0 "$ops_id" sh -c 'printf "0.0.0.0 acttub.com www.acttub.com\n" >> /etc/hosts'

# ops_get <curl 인자...> → 전역 ops_code·ops_headers·ops_body. 리다이렉트는 따라가지 않는다.
ops_get() {
  local out
  out="$(docker run --rm --network "${PROJECT}_edge" --entrypoint curl "$IMAGE" -sS --max-time 30 -i "$@")" \
    || fail "터널 자리에서 ops 를 부르지 못했다: $*"
  out="${out//$'\r'/}"
  ops_headers="${out%%$'\n\n'*}"
  ops_body="${out#*$'\n\n'}"
  ops_code="$(sed -n '1s/^HTTP\/[0-9.]* \([0-9]*\).*/\1/p' <<< "$ops_headers")"
}
ops_header() { grep -i -m1 "^$1:" <<< "$ops_headers" | cut -d' ' -f2- || true; }
OPS_SITE=(-H 'Host: ops.acttub.com' -H 'X-Forwarded-Proto: https')

step "ops: 운영 Host 로 로그인 POST → 302 와 Secure 세션 쿠키, ad 주소의 / → 광고 관리"
ops_get "${OPS_SITE[@]}" -H 'Origin: https://ops.acttub.com' \
  --data-urlencode action=login --data-urlencode "password=$OPS_PASSWORD" http://ops:4321/ops
ops_cookie="$(ops_header set-cookie)"
[ "$ops_code" = 302 ] && [[ "$ops_cookie" == acttub_ops=* && "$ops_cookie" == *Secure* ]] \
  || fail "로그인 POST 가 302 와 Secure acttub_ops 쿠키가 아니다: $ops_code ${ops_cookie:-Set-Cookie 없음}"
echo "  POST /ops → $ops_code ${ops_cookie%%=*}=…; $(grep -o 'Secure' <<< "$ops_cookie")"
ops_get -H 'Host: ad.acttub.com' -H 'X-Forwarded-Proto: https' http://ops:4321/
[[ "$ops_code" == 30[1278] ]] && [ "$(ops_header location)" = /ops/app-ads ] \
  || fail "ad.acttub.com/ 이 /ops/app-ads 로 넘어가지 않는다: $ops_code $(ops_header location)"
echo "  ad.acttub.com/ → $ops_code /ops/app-ads"

# /ops/blog 의 데이터는 관리자 API(/v2/admin/blog/posts) 하나다. ACTTUB_API_BASE=http://api:8080 → front 망의 proxy:8080 → api 라면
# proxy 의 8080 줄에 그 경로가 200 으로 남는다(토큰이 api 의 ADMIN_OPS_TOKEN 과 같아야 200).
step "ops: 로그인 뒤 /ops/blog — 관리자 API 를 front 망의 proxy:8080 을 거쳐 api 에서 읽는다"
ops_get "${OPS_SITE[@]}" -H "Cookie: ${ops_cookie%%;*}" http://ops:4321/ops/blog
[ "$ops_code" = 200 ] || fail "로그인 뒤 /ops/blog 가 $ops_code 를 줬다"
! grep -q 'name="password"' <<< "$ops_body" || fail "로그인 뒤 /ops/blog 가 로그인 폼이다"
admin_line="$(compose logs --no-color --no-log-prefix proxy | grep -F '"port":"8080","method":"GET","path":"/v2/admin/blog/posts"' | tail -1 || true)"
[ -n "$admin_line" ] \
  || fail "proxy:8080 에 /v2/admin/blog/posts 줄이 없다 — ops 가 관리자 API 를 내부 길(ACTTUB_API_BASE)로 부르지 않는다(운영 주소는 막아 두었다)"
grep -q '"status":200,' <<< "$admin_line" || fail "관리자 API 가 200 이 아니다(토큰을 본다): $admin_line"
echo "  $admin_line"
ops_errors="$(compose logs --no-color --no-log-prefix ops | grep -F '[ERROR]' || true)"
[ -z "$ops_errors" ] || fail "ops 로그에 오류가 있다: $ops_errors"
docker stats --no-stream --format '  ops 자원 — 메모리 {{.MemUsage}} · CPU {{.CPUPerc}}' "$ops_id"

# ── 7. Flyway: V1 부터 최신까지 ────────────────────────────────────────────────
step "Flyway 로그: V1 부터 db/migration 의 최대 버전까지 적용"
latest="$(ls "$MIGRATIONS" | grep -oE '^V[0-9]+' | tr -d V | sort -n | tail -1)"
logs="$(compose logs --no-color api)"
# api 로그는 JSON 줄이라 따옴표가 \" 로 나온다(compose 의 LOGGING_STRUCTURED_FORMAT_CONSOLE). 둘 다 받는다.
printf '%s\n' "$logs" | grep -E 'Migrating schema \\?"public\\?" to version \\?"1 ' >/dev/null \
  || fail "V1 적용 로그가 없다"
now_at="$(printf '%s\n' "$logs" | grep -oE 'now at version v[0-9]+' | tail -1 | grep -oE '[0-9]+$' || true)"
[ "$now_at" = "$latest" ] || fail "Flyway 가 v$latest 가 아니라 v${now_at:-?} 에서 멈췄다"
printf '%s\n' "$logs" | grep -E 'Migrating schema|Successfully applied' | sed 's/^/  /'

# ── 8. 필수 env 누락 → compose 가 거부 ──────────────────────────────────────────
# release.env 가 있어야 image: 치환이 통과해 ADMIN_OPS_TOKEN 하나만 걸린다. 그래서 첫 배포 뒤에 본다.
step "필수 env(ADMIN_OPS_TOKEN)를 빼면 compose 가 이름을 찍고 거부한다"
grep -v '^ADMIN_OPS_TOKEN=' "$WORK/.env" > "$WORK/.env.missing"
if out="$(compose_with "$WORK/.env.missing" config --quiet 2>&1)"; then
  fail "ADMIN_OPS_TOKEN 없이도 compose config 가 통과했다"
fi
grep -q 'ADMIN_OPS_TOKEN' <<< "$out" || fail "거부 메시지에 ADMIN_OPS_TOKEN 이 없다: $out"
printf '  %s\n' "${out%%$'\n'*}"

# ── 8-1. ops 필수 값 누락 → 9단계 빨강, healthcheck 가 .env 이름을 찍는다 ─────────────
# 값은 .env 를 고치지 않고 셸의 빈 값으로 덮는다 — compose 치환은 셸 값이
# --env-file 보다 앞서고, .env 를 고치면 env_file 로 읽는 api 까지 새 판이 돼 이 단계가 ops 만 보지 못한다. 첫 검사(10초 뒤)가
# 돌 만큼만 기다린다.
step "ops 필수 값(OPS_GITHUB_TOKEN)이 빈 deploy.sh → exit≠0 이고 출력에 그 이름, 되돌리면 초록"
api_before="$(compose ps -q api)"
if out="$(deploy OPS_GITHUB_TOKEN= DEPLOY_WAIT_SECONDS=30 2>&1)"; then
  printf '%s\n' "$out"; fail "OPS_GITHUB_TOKEN 없이 deploy.sh 가 초록으로 끝났다"
fi
grep -q '✗ 프로필 서비스(ops)가' <<< "$out" || { printf '%s\n' "$out"; fail "ops 가 아닌 다른 이유로 실패했다"; }
grep -q 'ops 값이 없다: OPS_GITHUB_TOKEN$' <<< "$out" || { printf '%s\n' "$out"; fail "deploy.sh 출력에 빠진 .env 키(OPS_GITHUB_TOKEN)가 없다"; }
printf '  %s\n' "$(grep -m1 'ops 값이 없다' <<< "$out")"
[ "$(compose ps -q api)" = "$api_before" ] || fail "ops 값만 비었는데 api 가 새 판이 됐다"
deploy || fail "ops 값을 되돌린 deploy.sh 가 실패했다"
[ "$(compose ps --format '{{.Service}} {{.Health}}' ops)" = "ops healthy" ] || fail "값을 되돌렸는데 ops 가 healthy 가 아니다"

# ── 9. 같은 이미지 재실행 → 초록·무변경 (멱등), web 만 바꾸면 web 만 ──────────────
step "같은 이미지로 deploy.sh 재실행 → 초록이고 컨테이너 ID 가 그대로다"
ids_before="$(compose ps -q | sort | tr '\n' ' ')"
deploy || fail "같은 이미지 재실행이 실패했다"
ids_after="$(compose ps -q | sort | tr '\n' ' ')"
[ "$ids_before" = "$ids_after" ] || fail "같은 이미지인데 컨테이너가 바뀌었다: $ids_before → $ids_after"
echo "  컨테이너 $(printf '%s' "$ids_after" | wc -w | tr -d ' ')개 그대로"

# 웹 이미지 이름이 api 의 설정에 들어가지 않는다(compose.yml 의 api env_file 에 release.env 가 없다).
step "web 이미지만 바꾼 배포 → web 만 새 컨테이너이고 api·db·proxy·ops 는 그대로다"
docker tag "$WEB_IMAGE" "$WEB_IMAGE-alt"
api_before="$(compose ps -q api)" web_before="$(compose ps -q web)" others_before="$(compose ps -q db proxy ops | sort)"
deploy_images "$IMAGE" "$WEB_IMAGE-alt" || fail "web 만 바꾼 배포가 실패했다"
[ "$(compose ps -q api)" = "$api_before" ] || fail "web 만 바꿨는데 api 컨테이너가 바뀌었다"
[ "$(compose ps -q web)" != "$web_before" ] || fail "web 이미지를 바꿨는데 web 컨테이너가 그대로다"
[ "$(compose ps -q db proxy ops | sort)" = "$others_before" ] || fail "web 만 바꿨는데 db·proxy·ops 가 바뀌었다"
echo "  api $(compose ps -q api | cut -c1-12) 그대로 · web 새 컨테이너"

# ── 9-1. 프로필을 끈 채 필요할 때만 띄운 ops (DEPLOY-HOME §3) ──────────────────────
# 프로필은 .env 를 고치지 않고 셸의 COMPOSE_PROFILES 로 끈다 — 셸 값이 --env-file 보다 앞서고, .env 를 고치면 env_file 로 읽는 api 까지
# 새 판이 된다(8-1 과 같다). 내리기·띄우기는 DEPLOY-HOME §3 의 명령 그대로다. 끝나면 ops 는 처음 이미지로 떠 있다(11 단계가 기댄다).
# deploy_profile_off <ops 이미지> — 지금 이미지(web 은 9 단계의 -alt)로, ops 프로필만 끈 배포
deploy_profile_off() {
  (cd "$WORK" && env DEPLOY_PULL_POLICY=missing COMPOSE_PROFILES=none "$HOME_DIR/deploy.sh" "$IMAGE" "$WEB_IMAGE-alt" "" "" "$1")
}
step "ops 프로필을 끈 배포 → 떠 있는 ops 는 새 이미지로 맞추고, 내린 ops 는 띄우지 않으며, 다시 띄우면 healthy"
docker tag "$OPS_IMAGE" "$OPS_IMAGE-next"
api_before="$(compose ps -q api)"
deploy_profile_off "$OPS_IMAGE-next" || fail "ops 프로필을 끈 배포가 실패했다"
[ "$(compose ps --format '{{.Image}} {{.Health}}' ops)" = "$OPS_IMAGE-next healthy" ] \
  || fail "떠 있던 ops 가 새 이미지로 healthy 가 아니다: $(compose ps --format '{{.Image}} {{.Health}}' ops)"
COMPOSE_PROFILES=none compose rm -sf ops >/dev/null 2>&1 || fail "ops 를 내리지 못했다"
deploy_profile_off "$OPS_IMAGE" || fail "ops 를 내린 뒤의 배포가 실패했다"
[ -z "$(compose ps -a -q ops)" ] || fail "내린 ops 를 배포가 다시 띄웠다"
COMPOSE_PROFILES=none compose up -d --no-deps --wait --wait-timeout 180 ops >/dev/null 2>&1 || fail "ops 를 다시 띄우지 못했다"
[ "$(compose ps --format '{{.Image}} {{.Health}}' ops)" = "$OPS_IMAGE healthy" ] \
  || fail "다시 띄운 ops 가 release.env 의 이미지로 healthy 가 아니다: $(compose ps --format '{{.Image}} {{.Health}}' ops)"
[ "$(compose ps -q api)" = "$api_before" ] || fail "ops 만 오갔는데 api 가 새 판이 됐다"
echo "  떠 있던 ops → $OPS_IMAGE-next, 내린 ops 는 그대로 내려 있고, 다시 띄우면 $OPS_IMAGE"

# ── 10. restore-db.sh 왕복 — 덤프 → DB 변경 → 복원 → 덤프 시점으로 돌아오고 Flyway 는 "up to date" ─────────
# 백업 복구와 DB 옮기기가 같은 스크립트를 쓴다. 반증하는 것: 실패하면(깨진 덤프·행 수 불일치) 원래 DB 가
# 그대로 남고 api 가 다시 healthy 다, 성공하면 DB 가 덤프와 같고 컨테이너는 재생성되지 않는다.
if [ "${SMOKE_RESTORE:-true}" = true ]; then
  RESTORE_SH="$HOME_DIR/restore-db.sh"
  # db_psql <psql 인자...> — db 컨테이너 안의 psql. 사용자·DB 이름은 테스트용 .env 가 비워 둔 compose 기본값(acttub).
  db_psql() { compose exec -T db psql -X -v ON_ERROR_STOP=1 -U acttub -d acttub "$@"; }
  # 백업 뒤에 탈퇴한 회원과 남은 회원 노릇. 로그인과 켜진 공유 링크가 덤프에 들어간다.
  LEAVER=00000000-0000-4000-8000-000000000001
  db_psql -q -c "insert into users (id) values ('$LEAVER'), ('00000000-0000-4000-8000-000000000002')" \
    -c "insert into user_identities (user_id, provider, provider_uid) values ('$LEAVER', 'google', 'smoke-leaver')" \
    -c "insert into user_profiles (user_id, name) values ('$LEAVER', '떠난 사람')" \
    -c "insert into refresh_tokens (user_id, token_hash, expires_at) values ('$LEAVER', repeat('a', 64), now() + interval '1 day')" \
    -c "insert into portfolios (user_id, share_enabled, share_slug) values ('$LEAVER', true, 'smoke-leaver')" || fail "탈퇴할 회원을 만들지 못했다"
  step "restore-db.sh: 지금 DB 를 pg_dump -Fc 로 뜨고 --counts 로 행 수를 적어 둔다"
  [ -x "$RESTORE_SH" ] || fail "복원 스크립트가 없다: deploy/home/restore-db.sh"
  compose exec -T db pg_dump -Fc -U acttub -d acttub > "$WORK/smoke.dump" || fail "db 컨테이너에서 pg_dump 가 실패했다"
  (cd "$WORK" && "$RESTORE_SH" --counts) > "$WORK/counts-before.tsv" || fail "restore-db.sh --counts 가 실패했다"
  (cd "$WORK" && "$RESTORE_SH" --manifest) > "$WORK/manifest-before.tsv" || fail "restore-db.sh --manifest 가 실패했다"
  # 이력 행 수 = db/migration 의 버전 파일 수. 상수로 적으면 V5 가 들어오는 날 여기서 빨강이 된다. 최대 버전 번호와는 다를 수
  # 있다 — 다른 브랜치가 앞 번호를 잡아 둔 동안(예: V59 를 비워 두고 V60 을 먼저 올린 PR) 번호에 빈칸이 생긴다.
  applied="$(ls "$MIGRATIONS" | grep -cE '^V[0-9]+__')"
  grep -q "$(printf '^flyway_schema_history\t%s$' "$applied")" "$WORK/counts-before.tsv" \
    || fail "--counts 에 flyway_schema_history $applied 가 없다: $(tr '\n' ' ' < "$WORK/counts-before.tsv")"
  echo "  $(wc -c < "$WORK/smoke.dump" | tr -d ' ')B, 테이블 $(wc -l < "$WORK/counts-before.tsv" | tr -d ' ')개"

  step "DB 를 바꾼 뒤(smoke_marker) 깨진 덤프로 복원 → exit≠0, 바꾼 것이 그대로, api healthy"
  db_psql -q -c 'create table smoke_marker (id int); insert into smoke_marker values (1)' || fail "smoke_marker 를 만들지 못했다"
  printf 'not a dump\n' > "$WORK/broken.dump"
  if out="$(cd "$WORK" && "$RESTORE_SH" "$WORK/broken.dump" 2>&1)"; then
    printf '%s\n' "$out"; fail "깨진 덤프인데 restore-db.sh 가 초록으로 끝났다"
  fi
  grep -q '✗.*pg_restore' <<< "$out" || { printf '%s\n' "$out"; fail "pg_restore 실패가 아닌 다른 이유로 실패했다"; }
  marker="$(db_psql -Atc 'select count(*) from smoke_marker')" || fail "smoke_marker 를 세지 못했다"
  [ "$marker" = "1" ] || fail "복원이 실패했는데 원래 DB 가 남아 있지 않다(smoke_marker=$marker)"
  api_health="$(compose ps --format '{{.Service}} {{.Health}}' api)"
  [ "$api_health" = "api healthy" ] || fail "실패 뒤 api 가 healthy 가 아니다: $api_health"
  printf '  %s\n' "$(grep -m1 '✗' <<< "$out")"

  step "제대로 된 덤프 + --expect 행 수·--expect-manifest → 초록, smoke_marker 가 사라지고 Flyway 는 up to date, 컨테이너 ID 그대로"
  ids_before="$(compose ps -q | sort | tr '\n' ' ')"
  out="$(cd "$WORK" && "$RESTORE_SH" "$WORK/smoke.dump" --expect "$WORK/counts-before.tsv" --expect-manifest "$WORK/manifest-before.tsv" --keep-sessions 2>&1)" || { printf '%s\n' "$out"; fail "restore-db.sh 가 실패했다"; }
  grep -q 'up to date' <<< "$out" || { printf '%s\n' "$out"; fail "restore-db.sh 출력에 Flyway up to date 판정이 없다"; }
  ids_after="$(compose ps -q | sort | tr '\n' ' ')"
  [ "$ids_before" = "$ids_after" ] || fail "복원이 컨테이너를 재생성했다: $ids_before → $ids_after"
  marker_gone="$(db_psql -Atc "select to_regclass('public.smoke_marker') is null")" || fail "smoke_marker 유무를 묻지 못했다"
  [ "$marker_gone" = "t" ] || fail "복원 뒤에도 smoke_marker 가 남아 있다 — 덤프 상태로 돌아가지 않았다"
  (cd "$WORK" && "$RESTORE_SH" --counts) | diff "$WORK/counts-before.tsv" - >/dev/null || fail "복원 뒤 행 수가 덤프 시점과 다르다"
  (cd "$WORK" && "$RESTORE_SH" --manifest) | diff "$WORK/manifest-before.tsv" - >/dev/null || fail "복원 뒤 행 내용·sequence·스키마가 덤프 시점과 다르다"
  expect_web /health "복원 뒤 rewrites"
  [ "$web_body" = "$json" ] || fail "복원 뒤 web 경유 /health 본문이 처음과 다르다: $web_body"
  printf '%s\n' "$out" | grep -E 'up to date|✔' | sed 's/^/  /'

  step "--expect 의 행 수가 다르면 exit≠0 이고 DB 는 그대로"
  sed $'s/^users\t[0-9]*$/users\t999/' "$WORK/counts-before.tsv" > "$WORK/counts-wrong.tsv"
  if out="$(cd "$WORK" && "$RESTORE_SH" "$WORK/smoke.dump" --expect "$WORK/counts-wrong.tsv" 2>&1)"; then
    printf '%s\n' "$out"; fail "행 수가 다른데 restore-db.sh 가 초록으로 끝났다"
  fi
  grep -q '✗.*행 수' <<< "$out" || { printf '%s\n' "$out"; fail "행 수 불일치가 아닌 다른 이유로 실패했다"; }
  (cd "$WORK" && "$RESTORE_SH" --counts) | diff "$WORK/counts-before.tsv" - >/dev/null || fail "실패한 복원이 DB 를 바꿨다"
  api_health="$(compose ps --format '{{.Service}} {{.Health}}' api)"
  [ "$api_health" = "api healthy" ] || fail "실패 뒤 api 가 healthy 가 아니다: $api_health"
  printf '  %s\n' "$(grep -m1 '✗' <<< "$out")"

  step "백업 뒤에 탈퇴한 회원 → 복원이 로그인을 끊고 --reclose --apply 가 앱의 탈퇴와 같게 다시 닫는다"
  db_psql -q -c "update users set status = 'deactivated', deactivated_at = now() where id = '$LEAVER'" -c "delete from portfolios" || fail "탈퇴를 흉내 내지 못했다"
  out="$(cd "$WORK" && "$RESTORE_SH" "$WORK/smoke.dump" --keep-old 2>&1)" || { printf '%s\n' "$out"; fail "--keep-old 복원이 실패했다"; }
  leaver_state() { db_psql -Atc "select u.status, (select count(*) from refresh_tokens t where t.user_id = u.id and t.revoked_at is null), (select count(*) from portfolios p where p.user_id = u.id), (select count(*) from user_profiles p where p.user_id = u.id and p.name is not null), (select count(*) from user_identities i where i.user_id = u.id and i.provider_uid is not null) from users u where u.id = '$LEAVER'"; }
  state="$(leaver_state)"
  [ "$state" = "active|0|1|1|1" ] || fail "복원 뒤 상태가 예상과 다르다(상태|로그인|포트폴리오|이름|신원): $state"
  (cd "$WORK" && "$RESTORE_SH" --reclose) | grep -q "탈퇴 $LEAVER" || fail "--reclose 가 백업 뒤에 탈퇴한 회원을 찾지 못했다"
  [ "$(leaver_state)" = "$state" ] || fail "--apply 없는 --reclose 가 계정을 바꿨다"
  (cd "$WORK" && "$RESTORE_SH" --reclose --apply) || fail "--reclose --apply 가 실패했다"
  state="$(leaver_state)"
  [ "$state" = "deactivated|0|0|0|0" ] || fail "다시 닫은 계정에 남은 것이 있다(상태|로그인|포트폴리오|이름|신원): $state"
  (cd "$WORK" && "$RESTORE_SH" --reclose) | grep -q '회원 0명' || fail "다시 닫은 회원이 또 나온다"
  compose exec -T db psql -X -q -U acttub -d postgres -c 'drop database acttub_old with (force)' || fail "acttub_old 를 지우지 못했다"
else
  step "restore-db.sh 왕복 건너뜀 (SMOKE_RESTORE=${SMOKE_RESTORE})"
fi

# ── 11. 무중단 재배포 (SOMA-700) ───────────────────────────────────────────────
# 터널 자리(edge 망의 web = proxy)에서 keep-alive 부하를 건 채 다른 커밋을 구운 api 이미지와 태그만 바꾼 web 이미지로 배포한다.
# api·web 둘 다 새 판이 된다. 실패한 요청이 하나도 없어야 하고, 옛 판·새 판이 둘 다 응답했어야(전환이 부하 한가운데서 일어남) 한다.
# 부하는 초당 수십 건으로 둔다. proxy 는 요청마다 연결을 새로 맺어(keepalive_timeout 0) 요청 하나가 연결 넷을 만들고, 닫힌
# 연결은 커널 연결 추적표에 120초 남는다 — 초당 수백 건이면 표(Docker Desktop 65,536)가 차 DNS 패킷까지 버려진다(실측).
# 기존 방식(제자리 재생성)의 끊김은 이 부하로도 수천 건으로 드러난다.
NEXT_COMMIT="$(printf '%s' "$COMMIT" | tr '0-9a-f' '1-9a-f0')"
IMAGE_NEXT="$IMAGE-next" WEB_IMAGE_NEXT="$WEB_IMAGE-next"
api_image_with_commit "$IMAGE_NEXT" "$NEXT_COMMIT"
docker tag "$WEB_IMAGE" "$WEB_IMAGE_NEXT"
LOAD_JS="$(cat <<'JS'
const http = require("node:http");
const agent = new http.Agent({ keepAlive: true, maxSockets: 4 });
const counts = {}, errors = [];
let stop = false;
process.on("SIGTERM", () => { stop = true; });
const get = () => new Promise((resolve) => {
  const req = http.get("http://web:3000/health", { agent }, (res) => {
    let body = "";
    res.on("data", (c) => (body += c));
    res.on("end", () => {
      let commit = "";
      try { commit = JSON.parse(body).commit ?? ""; } catch {}
      resolve(res.statusCode === 200 && commit ? commit : `${res.statusCode} ${body.slice(0, 80)}`);
    });
  });
  req.on("error", (e) => resolve(`ERR ${e.code}`));
  req.setTimeout(30000, () => req.destroy(Object.assign(new Error("timeout"), { code: "TIMEOUT" })));
});
const loop = async () => {
  while (!stop) {
    const out = await get();
    if (/^[0-9a-f]{7}$/.test(out)) counts[out] = (counts[out] ?? 0) + 1; else errors.push(out);
    await new Promise((r) => setTimeout(r, 50));
  }
};
Promise.all(Array.from({ length: 4 }, loop)).then(() => {
  const total = Object.values(counts).reduce((a, b) => a + b, 0) + errors.length;
  console.log(`total=${total} failed=${errors.length} ${JSON.stringify({ counts, errors: errors.slice(0, 10) })}`);
  process.exit(0);
});
JS
)"
step "deploy.sh (다른 커밋 ${NEXT_COMMIT:0:7} 의 api·다른 web 태그) — 터널 자리 부하 중 옆에 띄워 넘기기: 실패 0, 옛·새 판 모두 응답"
api_before="$(compose ps -q api)" web_before="$(compose ps -q web)" proxy_before="$(compose ps -q proxy)" ops_before="$(compose ps -q ops)"
docker run -d --name "$PROJECT-load" --network "${PROJECT}_edge" --entrypoint node "$WEB_IMAGE" -e "$LOAD_JS" >/dev/null
sleep 2
deploy_images "$IMAGE_NEXT" "$WEB_IMAGE_NEXT" || fail "다른 커밋의 이미지로 재배포가 실패했다"
docker stop -t 30 "$PROJECT-load" >/dev/null
load="$(docker logs "$PROJECT-load" 2>&1)"
docker rm -f "$PROJECT-load" >/dev/null
echo "  $load"
total="$(sed -n 's/^total=\([0-9]*\) .*/\1/p' <<< "$load")"
failed="$(sed -n 's/^total=[0-9]* failed=\([0-9]*\) .*/\1/p' <<< "$load")"
[ "${failed:-x}" = 0 ] || fail "재배포 중 터널 자리의 요청 ${failed:-?}건이 실패했다"
[ "${total:-0}" -ge 100 ] || fail "부하가 너무 적다(${total:-0}건) — 전환을 시험했다고 볼 수 없다"
grep -q "\"${COMMIT:0:7}\":[1-9]" <<< "$load" || fail "옛 판(${COMMIT:0:7})의 응답이 없다 — 부하가 배포 전에 시작되지 않았다"
grep -q "\"${NEXT_COMMIT:0:7}\":[1-9]" <<< "$load" || fail "새 판(${NEXT_COMMIT:0:7})의 응답이 없다 — 부하가 전환 전에 끝났다"
[ "$(proxy_commit)" = "${NEXT_COMMIT:0:7}" ] || fail "proxy 경유 /health 가 새 판 commit 을 답하지 않는다"
api_after="$(compose ps -q api)" web_after="$(compose ps -q web)"
[ "$(printf '%s\n' "$api_after" | grep -c .)" = 1 ] && [ "$(printf '%s\n' "$web_after" | grep -c .)" = 1 ] \
  || fail "배포 뒤 api·web 컨테이너가 하나씩이 아니다: api=[$api_after] web=[$web_after]"
[ "$api_after" != "$api_before" ] && [ "$web_after" != "$web_before" ] || fail "api·web 이 새 컨테이너로 바뀌지 않았다"
[ "$(compose ps -q proxy)" = "$proxy_before" ] || fail "proxy 가 다시 만들어졌다 — reload 만 해야 한다"
[ "$(compose ps -q ops)" = "$ops_before" ] || fail "ops 이미지가 그대로인데 ops 가 다시 만들어졌다"
[ ! -e "$WORK/release.env.prev" ] || fail "성공한 배포가 release.env.prev 를 남겼다"

# 새 api 는 이미 마이그레이션된 DB(10 단계를 돌렸으면 복원한 DB) 위에서 떴다 — 실제 재배포와 같다.
step "새 api — Flyway 는 up to date 이고 새로 적용한 것이 없다"
logs="$(compose logs --no-color api)"
grep -q 'is up to date' <<< "$logs" || fail "새 api 의 Flyway 로그에 'up to date' 가 없다"
! grep -q 'Successfully applied' <<< "$logs" || fail "새 api 가 이미 마이그레이션된 DB 에 마이그레이션을 새로 적용했다"
printf '%s\n' "$logs" | grep -E 'Current version of schema|is up to date' | tail -2 | sed 's/^/  /'

# ── 12. 새 판이 healthy 가 못 되면 옛 판을 그대로 둔다 ──────────────────────────
# 대기 상한을 api 기동보다 짧게 줘 크래시루프·느린 기동을 흉내 낸다.
THIRD_COMMIT="$(printf '%s' "$COMMIT" | tr '0-9a-f' '2-9a-f01')"
api_image_with_commit "$IMAGE-third" "$THIRD_COMMIT"
step "deploy.sh (커밋 ${THIRD_COMMIT:0:7} 의 api 만 바꿈) + DEPLOY_WAIT_SECONDS=5 — 새 api 가 healthy 가 못 되면 exit≠0, 옛 판이 그대로"
ids_before="$(compose ps -aq | sort | tr '\n' ' ')"
cp "$WORK/release.env" "$WORK/release.env.before"
if out="$(deploy_images "$IMAGE-third" "$WEB_IMAGE_NEXT" DEPLOY_WAIT_SECONDS=5 2>&1)"; then
  printf '%s\n' "$out"; fail "새 api 가 5초 안에 healthy 일 수 없는데 deploy.sh 가 초록으로 끝났다"
fi
grep -q '✗.*healthy 가 되지 않았다' <<< "$out" || { printf '%s\n' "$out"; fail "healthy 시간 초과가 아닌 다른 이유로 실패했다"; }
# config web 의 출력에는 web 이 기대는 api 블록도 나온다. web 자신의 블록만 세므로 api 만 바뀐 배포는 web 을 새로 띄우지 않는다.
grep -q '^  web 그대로' <<< "$out" || { printf '%s\n' "$out"; fail "api 만 바꿨는데 web 을 새로 띄웠다"; }
[ "$(compose ps -aq | sort | tr '\n' ' ')" = "$ids_before" ] || fail "실패한 배포가 컨테이너를 바꿨다(새 컨테이너가 남았거나 옛 것이 사라짐)"
cmp -s "$WORK/release.env.before" "$WORK/release.env" || fail "실패한 배포가 release.env 를 되돌리지 않았다"
[ "$(proxy_commit)" = "${NEXT_COMMIT:0:7}" ] || fail "실패한 배포 뒤 옛 판(${NEXT_COMMIT:0:7})이 응답하지 않는다"
printf '  %s\n' "$(grep -m1 '✗' <<< "$out")"

# ── 13. 격리된 모형 앱 + 실제 nginx ────────────────────────────────────────────
step "commit 불일치 되돌리기·롤백 중 긴 요청·같은 태그 재빌드 (격리 모형 앱 + 실제 nginx)"
python3 "$HOME_DIR/rollout-test.py" "$WEB_IMAGE"

printf '\n✔ 스모크 통과 — api·web·ops 이미지·deploy.sh(첫 배포·멱등 재실행·부하 중 무중단 재배포·healthy 실패와 commit 불일치의 되돌리기·롤백 중 긴 요청·ops 값 누락·필요할 때만 띄운 ops)·restore-db.sh 왕복(SMOKE_RESTORE=%s)·compose(web+api+db+proxy+ops, 망 별칭, ops 의 로그인·광고 주소·내부 관리자 API)·Flyway v1→v%s·proxy 경유 /health commit(api 이미지의 커밋) %s→%s\n' "${SMOKE_RESTORE:-true}" "$latest" "${COMMIT:0:7}" "${NEXT_COMMIT:0:7}"
