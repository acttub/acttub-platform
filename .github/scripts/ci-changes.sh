#!/usr/bin/env bash
# ci.yml 의 범위 판정. 첫 잡 changes 가 한 번 부르고, 나머지 잡은 그 출력($GITHUB_OUTPUT)으로 통째로 켜지거나 건너뛴다.
# /verify 도 이 판정을 쓴다.
#   api        — apps/api 의 Gradle 테스트 전체
#   api_docs   — 그 가운데 저장소 문서를 읽는 테스트(JUnit 태그 docs)만. api 가 켜지면 전체에 든다
#   monitoring — smoke-monitoring 잡
#   restore    — smoke-restore 잡과 smoke 잡의 복원 왕복
#   web·mobile·ops·pron — 그 이름의 잡
#   smoke      — smoke 잡의 배포 가드 시험·이미지 빌드·배포 스모크
# 무엇과 견주나
#   손으로 시작(workflow_dispatch) — 견주지 않고 전부 켠다. 릴리스 전 전체 검사다.
#   밤 검사(schedule) — 이 브랜치에서 마지막으로 성공한 ci.yml 실행의 커밋. 떨어진 밤의 변경은 다음 밤에도 다시 본다.
#     성공한 기록이 없으면 전부 켠다. 기록을 읽지 못하면 실패한다.
#   CHANGED_FILES — 바뀐 경로를 줄마다 하나씩 주면 그 목록(/verify).
# api·api_docs·monitoring·restore·pron·smoke 는 목록의 경로가 바뀌면 켠다. 스모크 셋은 느려서 배포 설정·Dockerfile·DB 구조가
# 바뀔 때만 켠다. 앱 코드가 스모크를 깨는 것은 전체 검사에서 본다. web·mobile·ops 는 거꾸로 센다. 건너뛸 목록에 없는
# 경로가 하나라도 바뀌면 켠다. 그래서 어느 목록에도 없는 경로(루트 설정·lockfile·packages/·.github/·새 최상위
# 폴더)는 셋을 다 켠다. case 는 처음 맞는 줄에서 멈추므로 다른 앱의 파일을 읽는 예외를 건너뛸 목록보다 먼저 둔다.
set -euo pipefail

all() {
  echo "전부 켠다: $1"
  printf '%s=true\n' api api_docs monitoring restore web mobile smoke ops pron >> "$GITHUB_OUTPUT"
  exit 0
}

if [ -n "${CHANGED_FILES+set}" ]; then
  files="$CHANGED_FILES"
elif [ "$EVENT" = schedule ]; then
  base="$(gh api "repos/$GITHUB_REPOSITORY/actions/workflows/ci.yml/runs?branch=$GITHUB_REF_NAME&status=success&per_page=1" \
    --jq '.workflow_runs[0].head_sha // empty')"
  [ -n "$base" ] || all "성공한 실행 기록이 없다"
  echo "마지막으로 성공한 실행의 커밋 $base 뒤에 바뀐 파일:"
  git fetch --quiet --no-tags --depth=1 origin "$base"
  # 옮긴 파일은 옛 경로·새 경로를 둘 다 센다(--no-renames). 한글 경로는 따옴표 없이 그대로 받는다(core.quotePath=false).
  files="$(git -c core.quotePath=false diff --name-only --no-renames "$base" HEAD)"
else
  all "$EVENT"
fi
printf '%s\n' "$files"
api=false; api_docs=false; monitoring=false; restore=false; web=false; mobile=false; smoke=false; ops=false; pron=false
while IFS= read -r f; do
  # 바뀐 파일이 없으면 read 가 빈 줄 하나를 준다. 빈 줄은 아래 * 에 걸려 잡을 켜므로 거른다.
  [ -n "$f" ] || continue
  case "$f" in
    .github/workflows/ci.yml|.github/scripts/ci-changes.sh|.github/actions/*) api=true; api_docs=true; monitoring=true; restore=true; smoke=true; pron=true ;;
    # ReadingExampleEnglishDraftTest 가 앱의 예시 대본을, ValueCheckCatalogIT 가 기능 스펙의 「상태」 표를,
    # TableOwnerTest 가 구조 문서의 「테이블 주인」 표를, EnvExampleTest 가 서버 .env 견본·compose·deploy.yml 을,
    # ScheduledSwitchDocTest 가 배포 문서의 복구 스위치 표를 읽는다. 읽는 테스트에 태그가 있는지는 DocsTagTest 가 본다.
    apps/api/*) api=true; api_docs=true ;;
    apps/mobile/lib/reading/sample.ts|docs/specs/*|docs/ARCHITECTURE.md|docs/deploy/DEPLOY-HOME.md|deploy/home/.env.example|deploy/home/compose.yml|.github/workflows/deploy.yml) api_docs=true ;;
  esac
  case "$f" in
    deploy/monitoring/*|deploy/home/compose.yml|deploy/home/deploy.sh|deploy/home/lib.sh) monitoring=true ;;
  esac
  case "$f" in
    deploy/home/*|apps/api/src/main/resources/db/migration/*|apps/api/src/test/resources/schema-fingerprint.sql) restore=true ;;
  esac
  # smoke 는 api·web·ops 이미지를 굽고 배포 스크립트로 띄운다. 가드 시험이 deploy.yml 도 읽는다.
  case "$f" in
    deploy/monitoring/*) ;;
    deploy/*|apps/api/Dockerfile|apps/web/Dockerfile|apps/ops/Dockerfile|.dockerignore|.github/workflows/deploy.yml) smoke=true ;;
    apps/api/src/main/resources/db/migration/*|apps/api/src/test/resources/schema-fingerprint.sql) smoke=true ;;
  esac
  case "$f" in
    apps/pron/*) pron=true ;;
  esac
  # 판정에 걸린 잡이 읽지 않는 문서·에이전트 설정. 네 .md 는 루트에 있는 것만이다. 문서 참조 검사(doc-refs.py)는
  # repo 잡에서 판정과 상관없이 돈다.
  case "$f" in
    docs/*|.claude/*|.codex/*|.mcp.json|CLAUDE.md|AGENTS.md|README.md|REVIEW.md) continue ;;
  esac
  case "$f" in
    # apps/web/src/features/admissions 가 빌드 때 notices.json 을 읽는다.
    apps/api/src/main/resources/admissions/*) web=true ;;
    # apps/web/tests/consent-document-numbers.test.mjs 가 동의 문서 원문을 읽는다.
    apps/api/src/main/resources/consent-docs/*) web=true ;;
    # apps/web/tests/plan-copy.test.mjs 가 화면 요금을 서버 금액과 견준다.
    apps/api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/BillingRules.java) web=true ;;
    # 웹 빌드와 타입 검사가 이 파일에서 API 타입을 만든다.
    apps/api/spec/openapi.json) web=true ;;
    # apps/web/tests/app-store-links.test.mjs 가 읽는다.
    apps/mobile/app.json|apps/mobile/eas.json) web=true ;;
    apps/api/*|apps/mobile/*|apps/ops/*|apps/pron/*|deploy/*) ;;
    *) web=true ;;
  esac
  case "$f" in
    # 앱 타입 검사가 이 파일에서 API 타입을 만들고,
    # apps/mobile/tests/helpers/practice-api.mjs·api-upload-task.mjs 가 읽는다.
    apps/api/spec/*) mobile=true ;;
    apps/api/*|apps/web/*|apps/ops/*|apps/pron/*|deploy/*) ;;
    *) mobile=true ;;
  esac
  case "$f" in
    apps/api/*|apps/mobile/*|apps/pron/*|apps/web/*|deploy/*) ;;
    *) ops=true ;;
  esac
done <<< "$files"
echo "api=$api api_docs=$api_docs monitoring=$monitoring restore=$restore web=$web mobile=$mobile smoke=$smoke ops=$ops pron=$pron"
printf 'api=%s\napi_docs=%s\nmonitoring=%s\nrestore=%s\nweb=%s\nmobile=%s\nsmoke=%s\nops=%s\npron=%s\n' \
  "$api" "$api_docs" "$monitoring" "$restore" "$web" "$mobile" "$smoke" "$ops" "$pron" >> "$GITHUB_OUTPUT"
