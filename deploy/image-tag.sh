#!/usr/bin/env bash
# 배포 이미지의 태그 — 그 이미지에 들어가는 입력의 지문이다(SOMA-1196). deploy/guard.sh 와 deploy.yml 의 build_web·build_ops 가 부른다.
#
#   deploy/image-tag.sh <api|web|ops|backup|pron> [굽는 값...]      저장소 루트에서 부른다
#
# HEAD 에서 아래 표의 경로 아래 파일을 「경로 모드 객체」 한 줄씩 모으고 굽는 값(웹·ops 의 build-arg)을 덧붙여 git 해시(40자)를 낸다.
# 커밋이 달라도 들어가는 것이 같으면 태그가 같다. 그래서 deploy.yml 은 GHCR 에 그 태그가 있으면 굽지 않고, 서버는 같은 이미지라
# 컨테이너를 그대로 둔다. 문서·테스트·모바일·CI 만 바뀐 커밋은 태그가 같다(deploy/guard-test.sh 가 반증한다).
#
# 표는 「이 경로 아래 전부, 단 제외 패턴에 맞는 경로는 뺀다」이다. 새 파일은 저절로 들어간다 — 빠뜨리면 바뀐 코드가 옛 이미지로
# 나가지만, 더 넣으면 한 번 더 구울 뿐이다. 그래서 제외는 이미지에 들어가지 않는 것이 분명한 것만 적는다.
# deploy.yml 의 빌드 명령 자체(gradlew·docker build 의 인자)와 베이스 이미지의 새 패치는 세지 않는다. 그것을 반영하려면 수동 실행의
# rebuild_images 로 다시 굽는다.
set -euo pipefail
fail() { echo "::error::$*" >&2; exit 1; }

image="${1:-}"
[ "$#" -eq 0 ] || shift
case "$image" in
  # 컨텍스트는 jar 하나다(apps/api/.dockerignore). jar 는 src/main·modules 와 빌드 파일로 만든다(툴체인도 build.gradle.kts 가 정한다).
  # 테스트·부하 시험 스크립트·OpenAPI 사본(spec/)·문서는 jar 에 들어가지 않는다. jar 가 apps/api 밖의 파일을 읽게 하면
  # (processResources 등) 그 경로를 여기 더한다 — COPY 가 아니라서 deploy/guard-test.sh 가 잡지 못한다.
  api) paths=(apps/api) skip='^apps/api/(src/test/|scripts/|spec/|[^/]*\.md |gradlew\.bat |\.gitignore )' ;;
  # 루트 컨텍스트(.dockerignore)에서 apps/web/Dockerfile 이 COPY 하는 것. 웹 테스트·문서는 빌드에 쓰이지 않는다.
  web)
    paths=(.dockerignore package.json pnpm-lock.yaml pnpm-workspace.yaml apps/web packages/shared apps/api/src/main/resources/admissions/notices.json apps/api/spec/openapi.json)
    skip='^(apps/web/(tests/|[^/]*\.md |\.gitignore )|packages/shared/tests/)' ;;
  # 루트 컨텍스트에서 apps/ops/Dockerfile 이 COPY 하는 것. 테스트(src/lib 의 *.test.ts)·vitest 설정·연기 시험(scripts/)·문서는
  # astro build 가 읽지 않는다. 테스트를 src/pages 에 두면 화면이 되므로 src/lib 의 것만 뺀다.
  ops)
    paths=(.dockerignore package.json pnpm-lock.yaml pnpm-workspace.yaml apps/ops packages/shared/package.json packages/shared/src/blog-markdown.ts packages/shared/src/kst.ts)
    skip='^apps/ops/(scripts/|src/lib/[^ ]*\.test\.ts |vitest\.config\.ts |[^/]*\.md |\.gitignore )' ;;
  # 컨텍스트에 Dockerfile·backup.py 만 들어온다(deploy/home/backup/.dockerignore).
  backup) paths=(deploy/home/backup/.dockerignore deploy/home/backup/Dockerfile deploy/home/backup/backup.py) skip='' ;;
  # 채점 서비스는 이 표보다 먼저 apps/pron 트리 해시로 태그했다. 모양을 바꾸면 수 GB 이미지를 다시 굽고 당기므로 그대로 둔다.
  pron)
    [ "$#" -eq 0 ] || fail "pron 은 굽는 값을 받지 않는다"
    exec git rev-parse HEAD:apps/pron ;;
  *) fail "이미지는 api·web·ops·backup·pron 가운데 하나다: '$image'" ;;
esac
for path in "${paths[@]}"; do
  git cat-file -e "HEAD:$path" 2>/dev/null || fail "HEAD 에 $path 가 없다 — deploy/image-tag.sh 의 $image 줄을 고친다"
done
listing() {
  git ls-tree -r --format='%(path) %(objectmode) %(objectname)' HEAD -- "${paths[@]}" \
    | if [ -n "$skip" ]; then grep -Ev "$skip"; else cat; fi
}
{ listing; printf '%s\n' "$@"; } | git hash-object --stdin
