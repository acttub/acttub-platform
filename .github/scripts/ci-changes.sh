#!/usr/bin/env bash
# ci.yml 의 경로 판정(SOMA-552). web·api·mobile·ops·smoke·smoke-monitoring·smoke-restore 잡이 각각 부르고
# 결과를 $GITHUB_OUTPUT 에 쓴다.
#   api        — apps/api 의 Gradle 테스트 전체
#   api_docs   — 그 가운데 저장소 문서를 읽는 테스트(JUnit 태그 docs)만. api 가 켜지면 전체에 든다
#   monitoring — 모니터링 설정·스모크
#   restore    — 복원 왕복·Restore·Backup
#   web        — web 잡 전체
#   mobile     — mobile 잡 전체
#   ops        — ops 잡의 테스트·빌드·연기 시험(공개 저장소 점검은 판정과 상관없이 돈다)
#   smoke      — smoke 잡의 가드 테스트·이미지 빌드·배포 스모크
#   pron       — smoke 잡의 「pron 테스트」(apps/pron 의 pytest)
# api·api_docs·monitoring·restore·pron 은 목록의 경로가 바뀌면 켠다. web·mobile·smoke·ops 는 거꾸로 센다. 건너뛸 목록에 없는
# 경로가 하나라도 바뀌면 켠다. 그래서 어느 목록에도 없는 경로(루트 설정·lockfile·packages/·.github/·새 최상위
# 폴더)는 넷을 다 켠다. case 는 처음 맞는 줄에서 멈추므로 다른 앱의 파일을 읽는 예외를 건너뛸 목록보다 먼저 둔다.
# dev 로 가는 PR 만 거른다. main 으로 가는 PR·매일 schedule·수동 실행은 전부 켠다.
# pull_request 의 체크아웃은 base 위의 merge commit 이라 HEAD^1 이 base 다(checkout fetch-depth: 2 필요).
# 로컬에서는 CHANGED_FILES 에 바뀐 경로를 줄마다 하나씩 주면 HEAD^1 대신 그 목록으로 판정한다(/verify).
set -euo pipefail

if [ "$EVENT" != pull_request ] || [ "$BASE_REF" = main ]; then
  echo "전체 실행 ($EVENT → ${BASE_REF:-없음})"
  printf 'api=true\napi_docs=true\nmonitoring=true\nrestore=true\nweb=true\nmobile=true\nsmoke=true\nops=true\npron=true\n' >> "$GITHUB_OUTPUT"
  exit 0
fi

# 옮긴 파일은 옛 경로·새 경로를 둘 다 센다(--no-renames). 한글 경로는 따옴표 없이 그대로 받는다(core.quotePath=false).
if [ -n "${CHANGED_FILES+set}" ]; then
  files="$CHANGED_FILES"
else
  files="$(git -c core.quotePath=false diff --name-only --no-renames HEAD^1 HEAD)"
fi
printf '%s\n' "$files"
api=false; api_docs=false; monitoring=false; restore=false; web=false; mobile=false; smoke=false; ops=false; pron=false
while IFS= read -r f; do
  # 바뀐 파일이 없으면 read 가 빈 줄 하나를 준다. 빈 줄은 아래 * 에 걸려 잡을 켜므로 거른다.
  [ -n "$f" ] || continue
  case "$f" in
    .github/workflows/ci.yml|.github/scripts/ci-changes.sh|.github/actions/*) api=true; api_docs=true; monitoring=true; restore=true; pron=true ;;
    # ReadingExampleEnglishDraftTest 가 앱의 예시 대본을, ValueCheckCatalogIT 가 기능 스펙의 「상태」 표를,
    # TableOwnerTest 가 구조 문서의 「테이블 주인」 표를, EnvExampleTest 가 서버 .env 견본과 compose 를,
    # ScheduledSwitchDocTest 가 배포 문서의 복구 스위치 표를 읽는다. 읽는 테스트에 태그가 있는지는 DocsTagTest 가 본다.
    apps/api/*) api=true; api_docs=true ;;
    apps/mobile/lib/reading/sample.ts|docs/specs/*|docs/ARCHITECTURE.md|docs/deploy/DEPLOY-HOME.md|deploy/home/.env.example|deploy/home/compose.yml) api_docs=true ;;
  esac
  case "$f" in
    deploy/monitoring/*|deploy/home/compose.yml|deploy/home/deploy.sh|deploy/home/lib.sh) monitoring=true ;;
  esac
  case "$f" in
    deploy/home/*|apps/api/src/main/resources/db/migration/*|apps/api/src/test/resources/schema-fingerprint.sql) restore=true ;;
  esac
  case "$f" in
    apps/pron/*) pron=true ;;
  esac
  # 판정에 걸린 단계가 읽지 않는 문서·에이전트 설정. 네 .md 는 루트에 있는 것만이다. 문서 참조 검사(doc-refs.py)는
  # web 잡에서 판정과 상관없이 돈다.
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
    # mobile 잡 「앱 API 타입」이 커밋한 v2-schema.d.ts 를 이 파일의 생성 결과와 견주고,
    # apps/mobile/tests/helpers/practice-api.mjs·api-upload-task.mjs 가 읽는다.
    apps/api/spec/*) mobile=true ;;
    apps/api/*|apps/web/*|apps/ops/*|apps/pron/*|deploy/*) ;;
    *) mobile=true ;;
  esac
  # smoke 는 apps/api 로 api 이미지를, 루트 컨텍스트(.dockerignore)로 web·ops 이미지를 굽고 deploy/guard-test.sh·deploy/home/* 를
  # 돌린다. apps/ops 는 이미지 빌드를 바꾸는 파일만 켠다 — 화면 코드의 빌드·연기 시험은 ops 잡이 한다. apps/mobile·
  # deploy/monitoring 은 읽지 않는다.
  case "$f" in
    apps/ops/Dockerfile|apps/ops/package.json|apps/ops/astro.config.mjs) smoke=true ;;
    apps/mobile/*|apps/ops/*|deploy/monitoring/*) ;;
    *) smoke=true ;;
  esac
  case "$f" in
    apps/api/*|apps/mobile/*|apps/pron/*|apps/web/*|deploy/*) ;;
    *) ops=true ;;
  esac
done <<< "$files"
echo "api=$api api_docs=$api_docs monitoring=$monitoring restore=$restore web=$web mobile=$mobile smoke=$smoke ops=$ops pron=$pron"
printf 'api=%s\napi_docs=%s\nmonitoring=%s\nrestore=%s\nweb=%s\nmobile=%s\nsmoke=%s\nops=%s\npron=%s\n' \
  "$api" "$api_docs" "$monitoring" "$restore" "$web" "$mobile" "$smoke" "$ops" "$pron" >> "$GITHUB_OUTPUT"
