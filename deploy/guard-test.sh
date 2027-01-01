#!/usr/bin/env bash
# 실제 workflow guard 의 입력·종료 상태를 검증한다. 서버나 레지스트리에 접속하지 않는다.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
run_guard() {
  env GITHUB_OUTPUT="$WORK/output" GITHUB_EVENT_NAME=workflow_dispatch \
    GITHUB_REF=refs/heads/main GITHUB_SHA=0123456789abcdef0123456789abcdef01234567 \
    REPO_PRIVATE=false INPUT_ENV=prod \
    GITHUB_RUN_ID=123 GITHUB_RUN_ATTEMPT=1 \
    "$@" "$ROOT/deploy/guard.sh" > "$WORK/log" 2>&1
}
check_success() {
  : > "$WORK/output"
  run_guard "$@" || { cat "$WORK/log"; exit 1; }
}
check_failure() {
  : > "$WORK/output"
  if run_guard "$@"; then echo "guard 가 잘못된 입력을 허용했다: $*"; exit 1; fi
}
check_success GITHUB_EVENT_NAME=push INPUT_ENV=
grep -qx 'environment=prod' "$WORK/output"
grep -qx 'var_prefix=PROD' "$WORK/output"
grep -qx 'image_prefix=ghcr.io/acttub/acttub-platform' "$WORK/output"
# 태그는 커밋이 아니라 들어가는 입력의 지문이다(deploy/image-tag.sh). 웹·ops 이름은 굽는 값이 보이는 build_web·build_ops 가 짓는다.
for image in api backup pron; do
  grep -qx "${image}_image=ghcr.io/acttub/acttub-platform/$image:$(cd "$ROOT" && deploy/image-tag.sh "$image")" "$WORK/output"
done
grep -qx "pron_image=ghcr.io/acttub/acttub-platform/pron:$(git -C "$ROOT" rev-parse HEAD:apps/pron)" "$WORK/output"
! grep -qE '^(web|ops)_image=' "$WORK/output" || exit 1
cp "$WORK/output" "$WORK/output-prod"
# 운영과 dev, 다른 GITHUB_SHA 에서도 api·backup·pron 이름이 같다 — 같은 입력이면 dev 가 구운 이미지를 운영이 그대로 쓴다.
check_success GITHUB_EVENT_NAME=push GITHUB_REF=refs/heads/dev INPUT_ENV= GITHUB_SHA=fedcba9876543210fedcba9876543210fedcba98
grep -qx 'environment=dev' "$WORK/output"
grep -qx 'var_prefix=DEV' "$WORK/output"
[ "$(grep _image= "$WORK/output")" = "$(grep _image= "$WORK/output-prod")" ]
check_success INPUT_ENV=dev GITHUB_REF=refs/heads/feat/SOMA-489
check_failure GITHUB_REF=refs/heads/dev
check_failure GITHUB_REF=refs/tags/main
check_failure INPUT_ENV=staging
check_failure GITHUB_SHA=0123456
# 비공개 저장소에서만 비공개용 이름을 쓴다. 공개일 때 만들면 그 패키지가 공개로 굳는다.
check_success REPO_PRIVATE=true
grep -qx 'image_prefix=ghcr.io/acttub/acttub-home' "$WORK/output"
[ "$(grep _image= "$WORK/output")" = "$(grep _image= "$WORK/output-prod" | sed 's#/acttub-platform/#/acttub-home/#')" ]
check_failure REPO_PRIVATE=
echo '✔ workflow guard: main/ref·환경 검증 통과'

# image-tag.sh: 실제 HEAD 트리를 담은 임시 저장소에서 경로 하나씩 바꿔 커밋하고, 어느 이미지의 태그가 바뀌는지 본다.
# 객체는 이 저장소의 것을 빌려 쓴다(alternates) — 체크아웃도 복사도 하지 않는다.
REPO="$WORK/repo"
git init -q "$REPO"
echo "$(git -C "$ROOT" rev-parse --path-format=absolute --git-common-dir)/objects" > "$REPO/.git/objects/info/alternates"
export GIT_AUTHOR_NAME=guard-test GIT_AUTHOR_EMAIL=guard-test@example.invalid
export GIT_COMMITTER_NAME=guard-test GIT_COMMITTER_EMAIL=guard-test@example.invalid
git -C "$REPO" update-ref HEAD "$(git -C "$REPO" commit-tree "$(git -C "$ROOT" rev-parse 'HEAD^{tree}')" -m base)"
image_tag() { (cd "$REPO" && "$ROOT/deploy/image-tag.sh" "$@"); }
tags() { local image; for image in api web ops backup pron; do printf '%s=%s\n' "$image" "$(image_tag "$image")"; done; }
# change <경로> — 파일이면 내용을 바꾸고, 디렉토리면 그 아래에 파일 하나를 더한 커밋을 HEAD 로 만든다.
change() {
  local path="$1" blob tree
  [ "$(git -C "$REPO" cat-file -t "HEAD:$path")" = blob ] || path="$path/added-by-guard-test"
  # 같은 경로를 두 번 바꿔도 내용이 다르게 지금 HEAD 를 섞는다.
  blob="$(printf 'guard-test %s %s\n' "$path" "$(git -C "$REPO" rev-parse HEAD)" | git -C "$REPO" hash-object -w --stdin)"
  GIT_INDEX_FILE="$WORK/index" git -C "$REPO" read-tree HEAD
  GIT_INDEX_FILE="$WORK/index" git -C "$REPO" update-index --add --cacheinfo "100644,$blob,$path"
  tree="$(GIT_INDEX_FILE="$WORK/index" git -C "$REPO" write-tree)"
  git -C "$REPO" update-ref HEAD "$(git -C "$REPO" commit-tree "$tree" -p HEAD -m "$path")"
}
# changed_by <경로> → 그 경로를 바꾼 커밋에서 태그가 바뀐 이미지들(공백으로 가름)
changed_by() {
  local before after
  before="$(tags)"; change "$1"; after="$(tags)"
  { diff <(printf '%s\n' "$before") <(printf '%s\n' "$after") || true; } | sed -n 's/^> \([a-z]*\)=.*/\1/p' | tr '\n' ' ' | sed 's/ $//'
}
expect() {  # expect "<바뀌어야 할 이미지들>" <경로...> — 경로마다 그 이미지들의 태그만 바뀐다
  local want="$1" path got; shift
  for path in "$@"; do
    got="$(changed_by "$path")"
    [ "$got" = "$want" ] || { echo "image-tag: $path 를 바꾸면 [$want] 태그만 바뀌어야 하는데 [$got] 가 바뀌었다"; exit 1; }
  done
}
# 문서·테스트·모바일·CI·배포 설정은 이미지에 들어가지 않는다.
expect "" CLAUDE.md docs .github/workflows/deploy.yml .github/actions apps/mobile deploy/home/compose.yml deploy/guard.sh \
  apps/api/src/test apps/api/scripts apps/api/CLAUDE.md apps/api/CONTRACT.md \
  apps/web/tests apps/web/CLAUDE.md apps/web/ANALYTICS.md packages/shared/tests packages/README.md deploy/home/backup/tests \
  apps/ops/scripts apps/ops/README.md apps/ops/CLAUDE.md apps/ops/vitest.config.ts apps/ops/src/lib/ads-host.test.ts
expect api apps/api/src/main/java apps/api/src/main/resources/application.yml apps/api/build.gradle.kts \
  apps/api/modules/account/src/main/java apps/api/modules/account/build.gradle.kts apps/api/settings.gradle.kts apps/api/gradle/wrapper/gradle-wrapper.properties apps/api/gradlew apps/api/Dockerfile
expect "api web" apps/api/src/main/resources/admissions/notices.json
expect web apps/api/spec/openapi.json apps/web/src apps/web/public apps/web/package.json apps/web/next.config.ts packages/shared/src
expect "web ops" package.json pnpm-lock.yaml pnpm-workspace.yaml .dockerignore packages/shared/package.json packages/shared/src/blog-markdown.ts
expect ops apps/ops/src apps/ops/src/lib/ads-host.ts apps/ops/public apps/ops/package.json apps/ops/astro.config.mjs apps/ops/Dockerfile
expect backup deploy/home/backup/backup.py deploy/home/backup/Dockerfile deploy/home/backup/.dockerignore
expect pron apps/pron/app.py
# Dockerfile 이 COPY 하는 경로는 모두 지문에 들어간다 — COPY 를 더하고 표를 잊으면 여기서 걸린다. api 는 컨텍스트가 빌드한 jar
# 하나라 위의 줄이 대신한다. copies <Dockerfile> <컨텍스트> → 저장소 기준 원본 경로(다른 스테이지의 --from 은 뺀다).
copies() { awk -v ctx="$2" '$1 == "COPY" && !/--from=/ { for (i = 2; i < NF; i++) if ($i !~ /^--/) print (ctx == "." ? "" : ctx "/") $i }' "$ROOT/$1"; }
check_copies() {
  local image="$1" path n=0; shift
  for path in $(copies "$@"); do
    [[ " $(changed_by "$path") " == *" $image "* ]] || { echo "image-tag: $1 이 COPY 하는 $path 가 $image 지문에 없다"; exit 1; }
    n=$((n + 1))
  done
  [ "$n" -gt 0 ] || { echo "image-tag: $1 에서 COPY 를 하나도 못 읽었다"; exit 1; }
}
check_copies web apps/web/Dockerfile .
check_copies ops apps/ops/Dockerfile .
check_copies backup deploy/home/backup/Dockerfile deploy/home/backup
# 웹·ops 는 굽는 값도 센다. 값이 하나라도 다르면 다른 이미지다.
for image in web ops; do
  [ "$(image_tag "$image" A=1)" != "$(image_tag "$image" A=2)" ] && [ "$(image_tag "$image" A=1)" != "$(image_tag "$image")" ] \
    || { echo "image-tag: $image 의 굽는 값이 태그를 바꾸지 않는다"; exit 1; }
done
# 표의 경로가 사라지면(옮김·오타) 조용히 빠지지 않고 멈춘다.
GIT_INDEX_FILE="$WORK/index" git -C "$REPO" read-tree HEAD
GIT_INDEX_FILE="$WORK/index" git -C "$REPO" rm -q --cached deploy/home/backup/backup.py
git -C "$REPO" update-ref HEAD "$(git -C "$REPO" commit-tree "$(GIT_INDEX_FILE="$WORK/index" git -C "$REPO" write-tree)" -p HEAD -m gone)"
if image_tag backup > "$WORK/log" 2>&1; then echo "image-tag 가 없는 경로를 허용했다"; exit 1; fi
grep -q 'deploy/home/backup/backup.py 가 없다' "$WORK/log"
if image_tag nope > /dev/null 2>&1; then echo "image-tag 가 모르는 이미지를 허용했다"; exit 1; fi
echo '✔ image-tag: 이미지마다 들어가는 파일·굽는 값만 태그를 바꾼다'

# env-parity.sh: 환경마다 다른 값은 윗줄의 까닭·만료일이 있어야 통과한다.
"$ROOT/deploy/env-parity.sh" > /dev/null
parity() {
  printf '      %s\n' "$@" > "$WORK/deploy.yml"
  ENV_PARITY_TODAY=2026-12-01 "$ROOT/deploy/env-parity.sh" "$WORK/deploy.yml" > "$WORK/log" 2>&1
}
if parity "X_ENABLED: \${{ needs.guard.outputs.environment == 'dev' && 'true' || 'false' }}"; then
  echo "env-parity 가 까닭 없는 환경별 값을 허용했다"; exit 1
fi
parity "# 환경마다 다른 값(만료 2026-12-01): 시험" "X: \${{ needs.guard.outputs.environment == 'dev' && '1' || '2' }}" \
  || { cat "$WORK/log"; exit 1; }
if parity "# 환경마다 다른 값(만료 2026-11-30): 시험" "X: \${{ needs.guard.outputs.environment == 'dev' && '1' || '2' }}"; then
  echo "env-parity 가 만료된 예외를 허용했다"; exit 1
fi
parity "if: \${{ needs.guard.outputs.environment == 'prod' }}" || { cat "$WORK/log"; exit 1; }
echo '✔ env-parity: 환경마다 다른 값 검사 통과'

"$ROOT/deploy/release-gate-test.sh"
