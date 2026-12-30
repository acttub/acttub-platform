# 홈서버 배포

dev와 운영의 웹·API·PostgreSQL은 홈서버의 별도 Docker Compose 프로젝트로 배포한다.
현재 배포 경로는 GHCR → Tailscale SSH → 홈서버다. 파일(영상·사진·녹음 등)과 DB 백업은 Cloudflare R2에 있고
S3 API로 읽고 쓴다. AWS 자원은 2026-11-25에 모두 지웠다([ADR-026](../ADR.md) 개정). 코드 복구는
§4, DB와 호스트 복구는 §7을 따른다. 이전 절차와 AWS 구성은 [보관 기록](https://github.com/acttub/acttub-platform/blob/c2b76b09/docs/archive/soma489/README.md)에 있다.

## 1. 구조와 범위

```text
/v2/*        Cloudflare → 환경별 Tunnel → cloudflared → proxy:3000 → api:8080 → db:5432
화면·/health Cloudflare → 환경별 Tunnel → cloudflared → proxy:3000 → web:3000 → proxy:8080 → api:8080
ops          Cloudflare → 환경별 Tunnel → cloudflared → ops:4321 → proxy:8080 → api:8080   (운영 대시보드, ops 프로필)
GitHub Actions → GHCR 이미지 → Tailscale 임시 노드 → SSH → deploy.sh
PostgreSQL → 매일 pg_dump → R2 백업 버킷 / 파일 → 환경별 R2 파일 버킷
```

| 항목 | dev | 운영 |
|---|---|---|
| 브랜치 / 프로젝트 | `dev` / `acttub-dev` | `main` / `acttub-prod` |
| 서버 디렉터리 | `/svc/acttub/dev` | `/svc/acttub/prod` |
| DB 볼륨 | `acttub-dev_pgdata` | `acttub-prod_pgdata` |
| 터널 / 공개 주소 | `acttub-dev` / `https://dev.acttub.com` | `acttub-prod` / `https://acttub.com` |
| 운영 대시보드 / 광고 관리 | `https://dev-ops.acttub.com` / `https://dev-ad.acttub.com` | `https://ops.acttub.com` / `https://ad.acttub.com`(`ads.acttub.com`은 `ad`로 넘긴다) |

[`compose.yml`](../../deploy/home/compose.yml) 하나를 쓰되 DB·볼륨·시크릿·터널·자원 상한은 공유하지 않는다.
`proxy`(nginx, [`proxy/nginx.conf`](../../deploy/home/proxy/nginx.conf))는 배포 때 다시 만들지 않는 앞단이다.
터널의 서비스 주소 `http://web:3000`과 웹 이미지에 굳은 `http://api:8080`은 그대로 두고 Compose 망 별칭으로 proxy가 그
이름을 받는다 — cloudflared는 `edge` 망, web은 `front` 망에만 있어 그 망의 `web`·`api`는 proxy 하나다.
운영 대시보드(`ops`, [`apps/ops`](../../apps/ops/README.md))는 두 망에만 있어 터널이 `http://ops:4321`로 부르고, ops는
`http://api:8080`(proxy)을 거쳐 지금 판의 api에서 관리자 API를 읽는다. 위 표의 대시보드 주소는 이미지에 굳는다(§3).
호스트 포트는 공개하지 않는다. OAuth의 운영 도메인은 유지한다.
이미지 이름은 커밋이 아니라 그 이미지에 들어가는 입력의 지문이다. 이미지마다 무엇이 입력인지는
[`deploy/image-tag.sh`](../../deploy/image-tag.sh)의 표가 정한다. API는 `api:<지문>`, 웹은 빌드 시점의 공개 설정까지 지문에 넣은
`web:<env>-<지문>`, 운영 대시보드도 같은 꼴의 `ops:<env>-<지문>`, 백업은 `backup:<지문>`, 리딩 발음 채점 서비스는
`pron:<apps/pron 트리 해시>`다.
입력이 그대로인 이미지는 굽지 않고 서버도 그 컨테이너를 그대로 둔다. 그래서 문서·테스트·모바일·CI만 바뀐 머지는 아무것도
다시 띄우지 않고, 입력이 같은 운영 릴리스는 dev가 구운 api·백업·채점 서비스 이미지를 그대로 쓴다.
api 이미지는 구운 커밋을 담아 `/health`의 `commit`과 Sentry 릴리스로 낸다. api가 바뀌지 않은 배포는 그 이미지를 처음 구운 커밋을 답한다.
DB 이미지는 `compose.yml`이 정하고(버전 규칙은 [CONTRACT §5](../../apps/api/CONTRACT.md#5-영속-계층-규칙)),
실제 서버 버전과 이미지 ID는 작업할 때 다시 확인한다.

## 2. 서버 준비와 시크릿

서버에 Docker·Compose·Tailscale SSH와 `deploy` 계정, 환경별 디렉터리를 준비한다.
`deploy`의 Docker 권한은 호스트 관리자 수준이므로 Tailscale의 배포 허용 대상을 해당 계정과
`tag:ci`로 제한한다. Actions는 임시 노드로 접속하며 서버 SSH 개인키를 저장소에 넣지 않는다.

[`deploy/home/.env.example`](../../deploy/home/.env.example)을 환경별 `.env`로 복사하고 권한을
`600`으로 둔다. 키의 정확한 목록과 기본값은 이 파일과 Compose가 정본이다.

| 설정 | 확인할 값 |
|---|---|
| 프로젝트 / 프로필 | `COMPOSE_PROJECT_NAME=acttub-<env>`. `COMPOSE_PROFILES`는 운영 `edge,backup,pron`(대시보드를 켜면 `ops`도), dev `edge,backup`이다. dev의 `pron`·`ops`는 [필요할 때만 띄운다](#dev에서-필요할-때만-띄우기) |
| DB | `POSTGRES_PASSWORD`; 사용자·DB 기본값은 `acttub`. `DATABASE_URL`은 Compose가 조립 |
| 기존 운영 인증 | `JWT_SECRET`, `ADMIN_OPS_TOKEN`, Apple·Google OAuth client ID를 기존 운영과 대조 |
| 계정 비밀 | `ACCOUNT_IDENTITY_HASH_KEY`, `ACCOUNT_TOKEN_ENCRYPTION_KEY`. 첫 배포 전에 넣고 바꾸지 않는다. 없으면 배포가 멈춘다 |
| 웹 공개 주소 | `SITE_URL`. 웹 빌드의 `NEXT_PUBLIC_SITE_URL`과 같은 값. 포트폴리오 공유 링크를 만든다. 없으면 배포가 멈춘다 |
| 방문자 IP | `CLIENT_IP_TRUSTED_PROXIES`(선택). 보통 비워 둔다. 전제는 [CONTRACT §6-13](../../apps/api/CONTRACT.md#6-13-방문자-ip)이다. 배포 뒤 한 번 확인한다: 한 회선에서 공개 포트폴리오 조회를 분당 한도([account.portfolio](../specs/account/portfolio.md#규칙제약))보다 한 번 더 부르면 마지막이 429이고, 직후 다른 회선에서는 404여야 한다 |
| 운영 절차 | 보관 동의 철회 요청은 [RETENTION-REVOCATION.md](RETENTION-REVOCATION.md)대로 처리한다 |
| 로그인 제공자 | `AUTH_ENABLED_PROVIDERS`, 애플 키 셋(`APPLE_TEAM_ID`·`APPLE_KEY_ID`·`APPLE_PRIVATE_KEY`. 없으면 처음 온 애플 신원의 로그인이 503). 카카오·네이버는 검수 승인 뒤에만 켜고, 그때 두 개발자 콘솔에 연결 끊기 콜백 주소를 등록한다(카카오는 POST·기본 어드민 키, [account.login](../specs/account/login.md#규칙제약)) |
| 외부 서비스 | AI 키(바로 아래 행), 모델 설정, 오디션 공고 수집(`AUDITION_*`, 켜면 바깥 출처에 요청), `SENTRY_DSN`, `SENTRY_ENVIRONMENT`, `LANGFUSE_*`(선택. 비우면 LLM 기록만 꺼진다. `LANGFUSE_RETENTION_ENABLED`는 28일이 지난 기록 지우기이고 기본 꺼짐) |
| AI 키 | 기능별 전용 키와 공용 키(`GEMINI_API_KEY`·`OPENAI_API_KEY`)의 이름과 쓰임은 `.env.example`을 따른다. Gemini 코칭·TTS·챌린지는 전용 키도 공용 키도 없으면 API 기동이 멈추고(다른 기능의 키로 대신하지 않는다), OpenAI는 호출할 때 실패한다. 값은 서버 `.env` 에만 두고 저장소·로그·문서에 적지 않는다 |
| 모니터링 | `MONITORING_TOKEN`·`MONITORING_ENVIRONMENT`(선택). 값과 짝은 [수집 구성 「최초 준비」](../../deploy/monitoring/README.md#최초-준비)를 따른다 |
| 파일 저장소 | Cloudflare R2. `S3_BUCKET`(환경별 파일 버킷), `S3_ENDPOINT`(R2 주소), `AWS_REGION`, `AWS_ACCESS_KEY_ID`·`AWS_SECRET_ACCESS_KEY`(R2 API 토큰. 그 환경의 파일 버킷과 그 환경의 백업 버킷에만 객체 읽기·쓰기 권한이 있다). 값의 모양은 `.env.example`을 따른다. 이름의 S3·AWS는 S3 API의 이름이다. 백업도 같은 주소와 키를 쓴다 |
| 터널 | 환경별 `TUNNEL_TOKEN`; Cloudflare 서비스 주소는 `http://web:3000`(`edge` 망에서 proxy가 받는다, §1) |
| 운영 대시보드 | `.env.example`의 ops 절 키를 채우고, 운영은 `COMPOSE_PROFILES`에 `ops`를 더한다(dev는 더하지 않는다). 관리자 토큰은 `ADMIN_OPS_TOKEN`을 같이 쓴다. 켠 채 필수 값이 비면 ops의 healthcheck가 빠진 이름을 찍고 배포가 빨강이다. 터널에는 §1 표의 대시보드 주소를 `http://ops:4321`로 잇는다 |
| 백업 | 환경별 R2 백업 버킷(`BACKUP_S3_BUCKET`)과 prefix(`BACKUP_S3_PREFIX`), 파일 저장소와 같은 토큰, §5의 주기·실제 업로드 확인 |
| 운영 자원 | 운영 `.env`에 `.env.example`의 prod 값으로 `API_MEM_LIMIT`·`WEB_MEM_LIMIT`·`DB_MEM_LIMIT`을 적는다. 비우면 dev 크기다 |
| 워커·인증 | 운영의 워커·정리 작업은 켜 둔다(복원 중에는 [§7](#7-db와-호스트-복구) 2단계의 스위치를 끈다). 운영에서 `DEVELOPMENT_AUTH_PROVIDER` 비활성 |

JWT 서명 키를 유지해야 기존 로그인 세션을 이어받는다. `.env`의 존재나 Compose 기동만으로
시크릿 이전 완료라고 판정하지 않는다. 값을 로그에 출력하지 않고 필수 키 충족 및 실제 기능으로 확인한다.
배포는 `.env`를 덮지 않으며, 이미지 주소와 기능 스위치를 담은 `release.env`만 갱신한다.

### PG 심사 전용 테스트 결제 (SOMA-620)

- `dev`의 `.env`에서만 `ACTTUB_PG_REVIEW_*` 여섯 설정을 명시한다. 목록과 기본값은 `.env.example`이 정본이다.
  기본은 꺼짐이며, 운영 `.env`에는 넣지 않는다. 비밀번호 원문은 Vault에만 두고 서버에는 SHA-256 해시만 넣는다.
- 토스 개발자 체험 상점의 API 개별 연동 **테스트** 키만 쓴다. 라이브 키를 넣으면 API는 살아 있어도 해당 기능은 닫힌다.
  일반 사용자 권한·DB·자동 갱신·실결제에는 연결하지 않는다.
- `proxy:3000`의 `/v2/pg-review/`는 Next의 60초 프록시 제한을 거치지 않고 API로 직접 보낸다.
  빌링키 발급과 첫 테스트 승인에는 최대 15초+65초가 걸릴 수 있다. 두 API 프록시 경로에서 접근·오류 로그를 끄고,
  서버가 주는 `Cache-Control: no-store`와 `Referrer-Policy: no-referrer`는 유지한다.
- 심사 후 끌 때는 `ACTTUB_PG_REVIEW_ENABLED=false`로 바꾸고 승인된 개발 배포로 반영한다.
  동작과 검증은 [billing.pg-review](../specs/billing/pg-review.md)를 따른다.

### 애플 팀 이전 (SOMA-1245)

iOS 앱을 Apple 팀 `9R3T6AUA7X`(보내는 팀)에서 `D5M7KW6PDR`(받는 팀)으로 옮겼다(2026-12-11 수락). 애플 로그인 회원의
제공자 ID는 팀마다 다르므로 아래 순서로 옮긴다. 애플의 사용자 이전 API는 **2027-02-09**(수락일부터 60일)까지만 쓸 수 있다.
1~3은 같은 날 이어서 한다. 2를 마치기 전에 로그인한 기존 회원은 찾을 이전용 ID가 없어 가입 화면으로 가고, 3 전에는 처음 온
애플 신원의 코드 교환이 보내는 팀 키로 나가 거절된다.

1. 운영 `.env`에 보내는 팀 키 셋 `APPLE_MIGRATION_SOURCE_TEAM_ID`·`APPLE_MIGRATION_SOURCE_KEY_ID`·`APPLE_MIGRATION_SOURCE_PRIVATE_KEY`를
   지금의 `APPLE_*` 값(보내는 팀) 그대로 넣고 같은 이미지로 `deploy.sh`를 다시 실행한다(§3).
2. 이전용 ID 받기: `{"dry_run":true}`로 대상 수를 확인하고 승인받은 뒤 `{"dry_run":false}`로 실행한다. 한 번에 `limit`(기본 50,
   최대 200)개를 처리하므로 응답의 `next_after`가 `null`이 될 때까지 그 값을 `after`로 넘겨 다시 부른다. `failures`가 남으면
   `after` 없이 다시 불러 남은 행만 다시 시도한다.
3. `APPLE_TEAM_ID`·`APPLE_KEY_ID`·`APPLE_PRIVATE_KEY`를 받는 팀 값으로 바꾸고 `deploy.sh`를 다시 실행한다.
4. 새 ID로 바꾸기: 2와 같은 방식으로 `new-subs`를 부른다. `APPLE_TEAM_ID`가 받는 팀이 아니면 503으로 멈춘다. 이미 바꾼 회원(그
   사이 로그인한 회원)은 건너뛰고, `conflicts`는 새 ID가 다른 신원에 이미 있어 덮지 않은 행이라 따로 확인한다.
5. 2027-02-09가 지나면 보내는 팀 키 셋을 `.env`에서 지운다.

```bash
curl -sS -X POST https://acttub.com/v2/admin/apple-transfer/transfer-subs \
  -H "Authorization: Bearer $ADMIN_OPS_TOKEN" -H 'Content-Type: application/json' -d '{"dry_run":true}'
# 다음 묶음: -d '{"dry_run":false,"limit":50,"after":"<앞 응답의 next_after>"}'
# 4단계는 같은 몸통으로 /v2/admin/apple-transfer/new-subs
```

## 3. Actions와 일상 배포

브랜치와 PR은 [브랜치 전략](../BRANCHING-STRATEGY.md#원칙)을 따른다.
운영 수동 배포는 반드시 `main` ref에서 실행한다. DB 복구 중에는 배포와 새 `main` 머지를
멈춰 복원할 데이터와 앱 버전의 기준을 고정한다.

저장소 시크릿 `TS_OAUTH_CLIENT_ID`·`TS_OAUTH_SECRET`(접속 설정)과 GitHub 환경마다 공개 웹 빌드 설정,
`HOME_PUBLIC_URL`, 운영 대시보드 빌드 설정을 확인한다. GHCR 패키지는 서버가 읽을 수 있어야 한다.
운영 대시보드 빌드 설정은 `OPS_HOST`(대시보드 호스트 이름 하나)와 `OPS_ADS_HOSTS`(광고 관리 호스트 이름을 쉼표로 이은 것, 첫째가
정본)이고 값은 §1 표의 주소다. Astro가 허용 호스트를 빌드 때 굳히므로 실행 때 바꿀 수 없다. 둘 중 하나라도 비면 `build_ops`가
멈춰 그 환경의 배포 전체가 멈춘다(ops 프로필을 켜지 않은 환경도 같다).
웹·운영 대시보드 빌드 설정(GitHub 변수)은 그 이미지 이름에 들어가므로 바꾼 뒤 다시 배포하면 새로 굽는다. 지문에 들지 않는 베이스 이미지의
새 패치나 `deploy.yml`의 빌드 명령 변경을 반영할 때만 `rebuild_images=true`로 같은 이름을 다시 굽는다. api·백업 이미지 이름은
dev와 운영이 함께 쓰므로 한 환경에서 다시 구우면 다른 환경도 다음 배포에서 그 이미지로 갈아 끼운다.
채점 서비스 이미지는 `rebuild_images`로도 다시 굽지 않는다.

```bash
gh workflow run deploy.yml --ref main -f environment=prod
```

Actions가 GHCR에 같은 이름이 없는 이미지만 빌드·게시한 뒤 서버의 배포·복원 파일을 환경 디렉터리의 `incoming/`에 전송하고 거기 있는 `deploy.sh`를 실행한다. `deploy.sh`가 새 파일을 제자리에 놓고, 넘기기 전에 실패하면 옛 파일로 되돌린다. 처음 만든 GHCR 백업·채점 서비스·운영 대시보드 패키지도 서버가 읽을 수 있는지(공개) 확인한다. 복원 도구는 `restore-db.sh`와
`lib.sh`·`db-manifest.sql`·`schema-fingerprint.sql`을 함께 전송한다.
`deploy.sh`는 바뀐 web·api만 옛 것 옆에 새로 띄워 proxy를 넘기는 무중단 배포를 하고, 실패하면 옛 컨테이너가 계속 응답하게
되돌린다. 단계·실패 처리·상한은 [`deploy.sh`](../../deploy/home/deploy.sh) 머리말이 정한다. 도중에 SSH가 끊겨도 같은 길로 되돌리고,
그 기록을 환경 디렉터리의 `disconnected.log`에 남긴다. 실패한 배포의 컨테이너 로그와 healthcheck 출력은 공개된 Actions 기록에 찍지 않고
환경 디렉터리의 `failed.log`(마지막 실패 하나)에 남긴다. 한 환경에서 배포와 DB 복원은 함께 돌지 않는다(나중 것이 바로 멈춘다).
`deploy.sh`는 받은 `PRON_IMAGE`를 `release.env`에 쓰고, `.env`의 `COMPOSE_PROFILES`에 `pron`이 있거나 채점 서비스가 떠 있으면
새 api가 응답한 뒤 채점 서비스를 바꾼다. 이미지가 같으면 그대로 둔다. 바꾸는 동안(모델을 올리는 수십 초) 채점 요청은 실패한다 — 그 줄은
「채점 실패」로 빠지고, 보낸 줄이 모두 실패하면 그 시도가 다시 줄 선다. 이미지가 바뀐 배포는 서버가 수 GB를 당기므로 디스크를 먼저 본다.
`release.env`가 뒤에 읽히므로 `.env`에 `PRON_IMAGE`가 남아 있어도 쓰이지 않는다.
`ops` 프로필도 같은 자리에서 `OPS_IMAGE`로 맞춘다. 옆에 띄워 넘기지 않으므로 이미지가 바뀐 배포는 ops를 다시 만들어 그동안(몇 초)
대시보드가 끊긴다. 팀 내부 화면이라 proxy 넘기기를 더하지 않았다. 이미지가 같으면 그대로 둔다.
성공하면 컨테이너가 쓰지 않는 옛 릴리스 이미지(`<지문>`·`<env>-<지문>`·채점 서비스의 트리 해시 태그, 이전 방식의 커밋 SHA 태그)를 서버에서 지운다. dev와 운영이 같은 Docker를 쓰므로 한 환경의 배포가 다른 환경의 옛 이미지도 지운다. 컨테이너가 쓰는 이미지는 지우지 않으므로 두 환경이 같은 이름(입력이 같은 api)을 쓸 때도 다른 환경이 쓰는 것은 남는다.
배포가 겹치는 동안(새 api 기동과 옛 판의 요청 마무리) 옛·새 api가 같은 DB에서 함께 돈다. 그래서 마이그레이션은 직전 운영
API를 깨지 않아야 한다([DB와 배포 안전성](../BRANCHING-STRATEGY.md#db와-배포-안전성)). proxy·cloudflared·db의 이미지나
망 설정을 바꾼 배포는 그 컨테이너를 다시 만들어 그동안 끊긴다. `.env`를 고친 뒤 맨손 `docker compose up`으로 적용해도
바뀐 서비스가 다시 만들어지며 끊긴다 — 같은 이미지로 `deploy.sh`를 다시 실행하면 바뀐 서비스만 같은 길로 갈아 끼운다.
공개 URL 대조까지 성공해야 터널을 통한 배포를 확인한 것이다. `.env`나 전체 Compose 설정을
로그에 찍지 말고, 필요한 상태·이미지 이름과 ID·`/health`의 `commit`만 기록한다.

배포는 환경의 전체 스택을 갱신한다. 수동 배포 입력은 `environment`와 `rebuild_images`이며,
DB 복원이나 DNS 변경은 배포에 포함되지 않는다.

```bash
cd /svc/acttub/prod
docker compose --env-file .env --env-file release.env ps
docker compose --env-file .env --env-file release.env logs --since 10m --tail 100 api
curl -fsS https://acttub.com/health
```

배포 워크플로는 `deploy.sh`에 기능 스위치를 `DEPLOY_SWITCHES` 하나로 넘기고(예: `INVITE_ENABLED=true ACTTUB_PRACTICE_REMINDER_ENABLED=true`),
스크립트는 받은 줄을 `release.env`에 그대로 적은 뒤 API 컨테이너에 실제 반영된 값을 대조한다. 이름은 `compose.yml`이 치환하는 이름이다. 넘기지 않은 스위치는
`.env`·`compose.yml`·앱의 기본값을 따른다.

환경마다 넘기는 값은 [`.github/workflows/deploy.yml`](../../.github/workflows/deploy.yml)의 `deploy.sh` 단계 `env`(`SWITCH_<이름>`)가 정본이다. 값을 바꾸거나 스위치를 더하려면 그 줄만 고쳐 배포한다. 스위치가 무엇을 켜는지는 각 기능 스펙이 정한다. `ACTTUB_PRACTICE_REMINDER_ENABLED`는 컨테이너에서 `PRACTICE_REMINDER_ENABLED`가 되고, 꺼져 있으면 연습 알림을 보내지 않는다([account.notification](../specs/account/notification.md#규칙제약)). 친구 초대 `INVITE_ENABLED`는 dev 배포만 `release.env`에 `true`로 쓰고, 운영은 값을 넘기지 않아 `.env`를 따른다([account.invite](../specs/account/invite.md)). 무료 코칭 한도 `BILLING_FREE_LIMITS_ENABLED`와 보상형 광고 `COACHING_REWARDED_AD_ENABLED`도 같은 방식으로 dev 배포만 `release.env`에 `true`로 쓰고, 운영은 `.env`를 따른다.

### dev에서 필요할 때만 띄우기

dev와 운영 두 스택이 서버 하나의 메모리를 나눠 쓴다. 그래서 dev의 채점 서비스(`pron`)와 운영 대시보드(`ops`)는 dev
`COMPOSE_PROFILES`에 넣지 않고, 볼 일이 있을 때 dev 디렉터리에서 띄웠다가 다 쓰면 내린다. `.env`는 고치지 않는다.

```bash
cd /svc/acttub/dev
docker compose --env-file .env --env-file release.env up -d --no-deps --wait --wait-timeout 180 pron   # 띄우기(ops도 같다)
docker compose --env-file .env --env-file release.env ps pron ops                                      # 떠 있는지
docker compose --env-file .env --env-file release.env rm -sf pron                                      # 내리기
```

- 서비스 이름을 부르면 Compose가 그 프로필을 켠다. 이미지는 `release.env`에 적힌 지금 배포의 것이고, 서버에 없으면 받는다.
  채점 서비스 이미지는 수 GB지만 운영과 입력이 같으면 이미 있다. `--no-deps`는 ops가 기대는 proxy를 건드리지 않게 둔다.
- 떠 있는 동안 배포가 돌면 켠 프로필과 같이 새 이미지로 바꾼다. 내린 것은 배포가 다시 띄우지 않는다. 내리지 않으면
  다음 배포 뒤에도 떠 있으므로 다 쓰면 내린다.
- pron이 내려 있으면 dev의 리딩 발음 보고서는 채점 서비스에 닿지 못해 `PRON_REPORT_MAX_ATTEMPTS`번 시도한 뒤 실패로 끝나고,
  시도마다 Sentry(dev)에 오류가 남는다. 리딩 녹음 코칭은 소리를 재지 않고 대본으로만 묻는다. 둘을 볼 때는 먼저 띄운다.
- ops가 내려 있으면 §1 표의 dev 대시보드 주소는 터널 오류를 낸다.

### 로그

proxy(nginx)와 api는 한 줄에 JSON 하나를 stdout으로 낸다. Docker가 받아 `json-file`로 두고, 밖으로 보내는 일은 Alloy가
맡는다. 프로그램이 직접 밖으로 보내지 않는다. api의 형식은 compose의 `LOGGING_STRUCTURED_FORMAT_CONSOLE: logstash`(Spring
Boot 내장 logstash 형식)가 정한다. 로컬 `bootRun`과 테스트는 이 값이 없어 일반 글자로 낸다.

`/v2` 요청은 nginx를 한 번 지난다(터널 → proxy:3000 → api). 3000이 `$request_id`(32자 16진수)를 만들어
`X-Acttub-Trace-Id`로 api에 넘긴다. 3000은 손님이 보낸 값을 믿지 않는다. 화면과 `/health`는 web을 거친다. `/health`는
web의 rewrites가 그 헤더를 8080에 그대로 넘기고(터널 → proxy:3000 → web → proxy:8080 → api), 8080은 받은 값을 이어 쓴다.
`X-Request-Id`는 다른 뜻(본문 `request_id`와 같은지 보는 재전송 열쇠)이라 쓰지 않는다. web 서버가 직접 API를 부르는 공유 미리보기(`/e/[id]`)는 헤더를 넘기지 않아 8080이 새 ID를 만든다.

줄의 필드는 코드가 정한다. nginx는 [`deploy/home/proxy/nginx.conf`](../../deploy/home/proxy/nginx.conf)의 `log_format proxy`다. `port`가 `3000`이면 터널에서 들어온 줄이다. `upstream`이 api 컨테이너(`:8080`)면 `/v2` 요청(api까지 걸린 시간), web 컨테이너(`:3000`)면 화면·`/health`(web까지 걸린 시간)다. `8080`이면 web이 api를 부른 줄(`/health`와 공유 페이지 `/e/[id]`, api까지 걸린 시간)이다. `status`가 429이고 `upstream`이 빈 줄은 한 방문자의 동시 요청이 한도를 넘어 nginx가 막은 것이다. api는 logstash 형식의 공통 필드에 요청 안에서 `trace_id`·`user_id`(`TraceIdFilter`)를 더하고, 줄의 종류를 `message`로 가른다. `request` 줄의 `client`는 클라이언트 버전 헤더(`X-Acttub-Client`)를 줄인 값이다. `app/1.1.2`·`web/0.1.0`처럼 정해진 꼴만 그대로이고, 그 밖은 `other`, 없으면 `none`이다(`ClientLabel`). 426으로 막힌 요청도 `route`와 함께 남는다. `request`는 `TraceIdFilter`, `failure reported`는 `SentryFailureReporter`, `scheduled run`·`scheduled drain`은 `ScheduledTaskLog`가 남긴다. 줄에는 내부 사용자 ID만 싣고 이메일·닉네임·토큰과 예외 메시지는 싣지 않는다.

Sentry 이벤트에도 `trace_id` 태그를 붙여 로그와 잇는다. 주기 작업과 요청 스레드 밖(백그라운드 실행기)에서 남긴 줄에는
`trace_id`·`user_id`가 없다.

가상 스레드가 캐리어(가상 스레드를 돌리는 OS 스레드)를 묶은 채 기다린 자리는 `carrier pinned` 줄로 남는다(`CarrierPinLog`).
캐리어가 모두 묶이면 서버 전체가 멈춘다. Grafana Explore의 Loki에서 이렇게 본다.

```logql
# 묶인 줄
{environment="prod", service="api"} |= "carrier pinned" | json
# 하루 동안 자리별로 묶인 횟수
sum by (at) (sum_over_time({environment="prod", service="api"} |= "carrier pinned" | json at="at", pins="count" | unwrap pins [1d]))
# API가 뜰 때 JVM에 물어 남긴 캐리어 수
{environment="prod", service="api"} |= "virtual thread scheduler"
```

- `at`은 스택에서 처음 나오는 우리 코드(없으면 맨 위 줄), `count`는 10초 동안 그 자리에서 묶인 횟수, `max_ms`·`reason`·`stack`은 그중
  가장 길었던 묶임의 시간·이유·스택 위쪽이다. 10초에 20자리까지 남기고, 넘친 횟수는 `carrier pins skipped`에 적는다.
- API가 뜰 때마다 `CarrierPinLog$FirstPin` 줄이 하나 남는다. 기록이 도는지 보려고 일부러 묶은 것이다.
- 묶임은 풀린 뒤에 남는다. 서버가 멈춰 풀리지 않은 묶임과 끄기 직전 10초는 남지 않는다. 멈춘 서버는 다시 띄우기 전에 아래
  명령으로 스레드 덤프를 API 로그에 남긴다. 이미지에 `jcmd`가 없어 신호로 뜬다.

```bash
docker compose --env-file .env --env-file release.env exec -T api sh -c 'kill -3 1'
```

## 4. 코드 배포 복구

DB 스키마와 호환되는 직전 운영 이미지로 `deploy.sh <api 이미지> <web 이미지> <backup 이미지> <pron 이미지> <ops 이미지>`를 다시 실행한다.
지금의 `release.env`(이미지 이름)를 먼저 기록한다. 넘기기 전에 실패한 배포는 `deploy.sh`가 옛 판을 그대로 남기지만(§3), 넘긴 뒤에
드러난 문제는 자동으로 되돌리지 않는다. 직전 이미지 재배포도 같은 무중단 길을 탄다.
서버에서 지워진 직전 이미지는 `deploy.sh`가 GHCR에서 다시 받는다. 채점 서비스만 되돌릴 때는 기록해 둔 직전
`PRON_IMAGE`를 4번째 인자로 넣고 나머지는 지금 이미지로 `deploy.sh`를 다시 실행한다. GHCR에 없는 손 빌드 이미지(`acttub-pron:<태그>`)로
되돌리면 `DEPLOY_PULL_POLICY=missing`을 함께 준다. 이미지 이름을 입력 지문으로 바꾸기 전(SOMA-1196)에 구운 api 이미지는 구운
커밋을 담지 않아 지금 `deploy.sh`가 대조 전에 멈추고 옛 컨테이너를 그대로 둔다 — 그 앞으로는 revert PR로 되돌린다.
proxy가 없던 커밋(SOMA-700 이전)으로 되돌리면 옛 `deploy.sh`가 proxy를 지우고 예전처럼 api·web을 다시 만들어 그동안 끊긴다.
같은 설정·이미지로 재배포하면 컨테이너를 유지한다. `rebuild_images=true`로 같은 태그를 다시 빌드하면 새 이미지 ID를
대조해 교체한다. 마이그레이션은 앱 기동의 일부라([CONTRACT §5-5](../../apps/api/CONTRACT.md#5-5-flyway-가-스키마를-소유한다))
직전 이미지 재배포도 Git revert도 이미 적용된 DB 마이그레이션이나 사용자 쓰기를 되돌리지 않는다.
실패한 마이그레이션은 부분 적용도 이력도 남기지 않으므로(`FlywayForwardMigrationTest`) 원인을 고쳐 다시 배포한다.
§3의 기능 스위치로 켠 경로는 같은 이미지에 그 값을 false로 넘겨(`DEPLOY_SWITCHES='INVITE_ENABLED=false'`) `deploy.sh`를 다시 실행하면 끈다. 다음
워크플로 배포는 워크플로의 값을 다시 넘긴다. 새 연습 경로(`three_layers_v1`)는 스위치로 끄지 않는다. API가 계약 헤더만 보고
정하고([practice.start](../specs/practice/start.md#규칙제약)), 신형 회차의 코치는 늘 직접 영상 코칭이다(직접 영상 스위치는 지웠다,
SOMA-1126). 배포가 `ACTTUB_THREE_LAYERS_ENABLED=true`를 계속 넘기고 compose의 기본값도 true인 까닭은 이 스위치를 읽던 옛
API 이미지(SOMA-1371 앞)다. 위처럼 스위치 없이 `deploy.sh`로 그 이미지에 되돌려도 새 연습이 옛 경로로 만들어지지 않는다. 되돌릴 운영 이미지가 모두 그 뒤이면 워크플로·compose에서 함께 지운다.

이미지를 되돌릴 때는 신형 기록·노트를 읽는 코드(신형 reader)가 있는 이미지로만 되돌린다. 내부 handoff v2는 구버전 API가 만들 수
없으므로 열린 v2 대화와 끝나지 않은 노트 작업을 먼저 확인한다([practice.note 「적용 범위와 호환」](../specs/practice/note.md#적용-범위와-호환)).
마이그레이션 `V31`(리딩 회차의 멈춤 없앰)이 적용된 DB에서는 그 앞의 API 이미지로 되돌리지 않는다. 옛 API는 새 연습을
시작할 때 `stopped`를 써서 CHECK에 걸리고, 진행 중 회차가 둘 이상인 대본의 상세에서 500을 낸다. 고쳐서 다시 배포한다.
Git revert는 [브랜치 전략의 운영 롤백](../BRANCHING-STRATEGY.md#운영-롤백)에 따라 `dev` 역병합까지 한다.

코드 복구는 데이터 복구와 다르다. 적용된 마이그레이션과 데이터의 안전성은 따로 판단하고, DB를 백업 시점으로
되돌려야 하거나 호스트가 손실됐다면 §7에 따라 복원할 백업·앱 버전과 데이터 손실 범위를 먼저 정한다.

## 5. 자동 백업과 복원 검증

dev·운영 모두 매일 `pg_dump -Fc`를 환경별 R2 백업 버킷에 올리고 30일 보관한다.
백업 버킷은 환경마다 따로다: 운영은 `acttub-db-backups`(prefix `prod/`), dev는 `acttub-db-backups-dev`(prefix `dev/`).
백업에는 사용자 데이터와 인증 정보가 포함되므로 버킷을 공개하지 않는다. 각 환경의 R2 API 토큰은 그 환경의 파일 버킷과
백업 버킷에만 객체 읽기·쓰기 권한이 있어 다른 환경의 백업을 읽지 못한다(R2 토큰은 prefix로는 좁혀지지 않아 버킷으로 나눈다).
30일은 두 백업 버킷에 걸린 객체 수명 규칙 `expire-backups-30d`(올린 뒤 30일에 삭제, Cloudflare 대시보드 설정)이며
저장소 밖에 있다. 컨테이너는 백업을 지우지 않으므로 이 규칙이 없으면 백업이 계속 쌓인다.
[account.withdraw](../specs/account/withdraw.md)와 개인정보 처리방침이 이 기간을 인용하므로 바꿀 때 함께 고친다.

백업 이미지는 `backup:<지문>`이며 `release.env`의 `BACKUP_IMAGE`로 고정한다.
`.env`에 위 환경의 `BACKUP_S3_BUCKET`과 `BACKUP_S3_PREFIX`를 설정한다. `BACKUP_S3_BUCKET`을 비우면 `compose.yml`의
기본값 `acttub-db-backups`(운영 버킷)가 들어가므로 dev는 반드시 적는다. 버킷을 바꾸면 모니터링 설정
(`config.json`의 `environments.<env>.backup_bucket`)도 함께 바꾼다. 다르면 백업 목적지 대조(`acttub_backup_target_match`)가 0이 된다.
실행 시각은 `BACKUP_SCHEDULE`(한국 시간, 생략하면 `compose.yml`의 기본값)이다. 백업은 `schedule` 모드로 실행하며
기동할 때 아래 health가 실패이거나(첫 실행·실패 후·오래된 성공) 중단 중 예약을 놓쳤으면 바로 한 번 백업한다.

```bash
cd /svc/acttub/prod
docker compose --env-file .env --env-file release.env exec -T backup python3 /opt/backup/backup.py once
docker compose --env-file .env --env-file release.env exec -T backup python3 /opt/backup/backup.py health
docker compose --env-file .env --env-file release.env logs --since 26h --tail 100 backup
```

업로드는 `S3_ENDPOINT`의 R2로 보내고 SHA-256 metadata를 붙이며, HEAD로 크기와 metadata를 대조한다.
R2는 저장할 때 늘 암호화하므로 서버 암호화 요청(`--sse`)은 보내지 않는다(`S3_ENDPOINT`가 비면 AWS S3로 보내고
`--sse AES256`을 붙이는 경로가 코드에 남아 있다). 저장소 주소나 버킷을 바꾼 직후에는 health가 옛 저장소의
성공 기록으로 성공할 수 있으므로 위 `once`로 바로 백업하고 새 저장소에 올라갔는지 본다.

백업은 실행 중인 `backup` 컨테이너의 aws CLI와 R2 토큰으로 받는다. 마지막 성공 객체의 주소는 아래 `status.json`의
`last_success_uri`에 있고, 다른 날짜는 첫 명령의 목록에서 고른다. `<객체 키>`는 `prod/`(또는 `dev/`)를 포함한 전체 키다.

```bash
cd /svc/acttub/prod
docker compose --env-file .env --env-file release.env exec -T backup \
  sh -c 'aws s3 ls "s3://$BACKUP_S3_BUCKET/$BACKUP_S3_PREFIX" --endpoint-url "$S3_ENDPOINT"'
docker compose --env-file .env --env-file release.env exec -T backup \
  sh -c 'aws s3 cp "s3://$BACKUP_S3_BUCKET/<객체 키>" - --endpoint-url "$S3_ENDPOINT" --only-show-errors' > restore.dump
docker compose --env-file .env --env-file release.env exec -T backup \
  sh -c 'aws s3api head-object --bucket "$BACKUP_S3_BUCKET" --key "<객체 키>" --endpoint-url "$S3_ENDPOINT" --query Metadata.sha256 --output text'
sha256sum restore.dump   # 위 값과 같아야 한다
```

`backup_state` 볼륨의 `/var/lib/acttub-backup/status.json`에는 마지막 성공 시각·객체 주소·해시와 실패 상태가
남는다. 최근 성공이 26시간 이내이고 백업 목적지가 현재 설정과 같으며 미해결 실패가 없을 때만 health가 성공한다.
이 26시간은 `backup.py`의 `healthy`와 모니터링 규칙(`rules.json`의 `backup-age`)에 따로 적혀 있어 바꿀 때 둘을 함께 바꾼다.
실패 시 Docker 재시작과 unhealthy 상태를 확인한다. R2에서 받은 파일은 metadata의 SHA-256과 다시 대조한다.

백업 설정을 바꿨거나 복원 가능성을 검증할 때 즉시 백업을 실행하고 업로드된 객체를
**R2에서 다시 받아** 격리된 DB에 복원한다.
덤프 파일이 있거나 업로드 명령이 성공한 것만으로 복원 검증을 통과한 것으로 기록하지 않는다.
복원한 DB의 스키마·Flyway 이력·행 수·내용과 애플리케이션 기동을 확인한다. 검증 스택은 운영 트래픽과
분리하고 [§7](#7-db와-호스트-복구) 2단계의 스위치를 모두 끈다. 운영 복사본으로 그 작업들이 돌면 실제 외부 호출·푸시·
객체 삭제가 일어난다.

백업 성공 시각·R2 객체 키·SHA-256·복원 결과를 남긴다. 복원이 끝난 전송용 로컬 덤프는 지우되
유일한 복구본이나 정해진 보존 기간의 R2 백업을 지우지 않는다. 일일 백업만으로는 장애 직전까지의
복구를 보장하지 못한다. 마지막 성공 백업 이후 데이터는 손실될 수 있으며, 백업이 실패한 기간만큼
복구 가능한 시점이 더 오래된다.

## 6. 검증 범위

변경한 배포 스크립트·Compose·백업을 가장 좁은 검사부터 확인하고,
[CI 워크플로](../../.github/workflows/ci.yml)의 해당 잡 범위를 실행한다. Docker 기동·복원 검사와
실제 서버 검증은 구분해서 기록한다. 서버에서는 이미지 SHA, 터널 경유 `/health`, DB를 읽는 경로,
백업 업로드·복원, 로그인·업로드·분석, 리딩 녹음 업로드(ffmpeg 오디오 변환과 녹음 객체 저장)를 확인한다.
`/health` 200만으로 이 전부가 검증되지는 않는다.

지속 모니터링의 범위는 [수집 구성](../../deploy/monitoring/README.md#범위), 알림 기준은
[`rules.json`](../../deploy/monitoring/cloud/rules.json)을 따른다.
[수집 구성과 적용 절차](../../deploy/monitoring/README.md)는 앱과 다른 Compose 프로젝트를 사용하고,
[Cloud 설정 절차](MONITORING-CLOUD.md)는 대시보드·알림·외부 점검을 별도로 적용한다.
앱 배포가 이 모니터링 프로젝트를 기동하거나 갱신하지 않는다. 저장소의 자동 검증과 실제 운영 검증의 구분은
[수집 쪽](../../deploy/monitoring/README.md#자동-검증)과 [Cloud 쪽](MONITORING-CLOUD.md#실제-stack-인수-검증-기록)을 따른다.

## 7. DB와 호스트 복구

복원 도구는 [`restore-db.sh`](../../deploy/home/restore-db.sh)이며, 서버의 환경 디렉터리에서
`compose.yml`·`.env`·`release.env`와 함께 실행한다. `lib.sh`·`db-manifest.sql`·`schema-fingerprint.sql`도
같은 디렉터리에 필요하다. 세부 옵션과 실패 처리는 스크립트의 `--help`가 정한다.

1. 장애 시각, 마지막 정상 배포 SHA, 마지막 성공 백업 객체와 SHA-256을 기록한다. 현재 DB를
   읽을 수 있다면 변경 전에 별도 덤프를 보존한다. 서로 다른 시점의 DB는 행 수만으로 같다고 판정하지 않는다.
2. 공개 유입을 점검 Worker로 차단한다. 서버를 끄기 1분 전에 맥북에서
   `node deploy/maintenance/maintenance.mjs on prod --until <끝나는 예정 시각, 예: 2026-12-02T03:00+09:00>`를 실행한다
   (`--message`로 안내 문구를 바꾼다. 토큰 파일과 권한은 `--help`). 스크립트가 API와 페이지의 응답이 점검으로 바뀐 것을
   여러 번 확인하고 `점검 켜짐`을 찍으면 넘어간다. 앱·웹이 받는 응답은 [common 「점검」](../specs/common.md#점검)이다.
   진행 중인 요청·작업이 끝났는지 확인한다. `.env`에 아래 스위치를 모두 `false`로 두고
   `api`를 재생성해 적용한다. 옛 시점의 DB로 돌면 실제 사용자에게 바깥 영향을 주거나 데이터를 바꾸는 예약 작업들이다.
   기본값이 꺼짐인 스위치도 `.env`나 배포가 켤 수 있어 표에 있다. 표는 `ScheduledSwitchDocTest`가 예약 작업의 스위치와 견준다.
   복원 중에는 `backup`도 중지한다. `restore-db.sh`는 API를 다시 올리므로 유입 차단과 이 조건을 먼저 갖춘다.

   | 스위치 | 끄는 작업 |
   |---|---|
   | `ANALYSIS_WORKER_ENABLED` | 분석·배우 기억 갱신·대본 나누기·챌린지 AI 리포트·참여작 검사와 모자이크·포스터 워커(모델 호출, 분석 완료 푸시), 시한 지난 올리기 예약 정리(객체 삭제) |
   | `ACCOUNT_CLEANUP_ENABLED` | 정리 장부의 객체 삭제와 제공자 연결 해제 |
   | `ACCOUNT_HOUSEKEEPING_ENABLED` | 매일 정리 — 옮기지 않은 게스트 30일 파기, 탈퇴 3년 파기, 정리 장부 실행, 광고 노출 기록 정리 |
   | `BILLING_WEB_ENABLED` | 매월 자동결제(토스 실결제) |
   | `CHALLENGE_NOTIFICATION_PUSH_ENABLED` | 챌린지 알림 푸시 |
   | `CHALLENGE_VIEW_DIGEST_ENABLED` | 챌린지 하루 조회 요약 푸시 |
   | `PUSH_RECEIPT_CHECK_ENABLED` | 푸시 영수증 확인(Expo 조회, 등록되지 않은 기기의 푸시 토큰 행 삭제) |
   | `PRACTICE_REMINDER_ENABLED` | 개인화 연습 알림 푸시. `.env`로는 끌 수 없다. 배포가 `release.env`에 쓴 `ACTTUB_PRACTICE_REMINDER_ENABLED`가 `.env` 값을 덮으므로 `release.env`의 이 줄을 `false`로 바꾼다 |
   | `EXIT_SURVEY_SYNC_ENABLED` | 이탈 설문의 시트 재전송·연락처 정리 |
   | `COMMUNITY_IMAGE_SWEEP_ENABLED` | 글에 붙지 않은 게시판 사진의 객체 삭제 |
   | `SCRIPT_UPLOAD_SWEEP_ENABLED` | 대본에 연결되지 않은 원본 파일의 객체 삭제 |
   | `READING_RETRANSCRIBE_ENABLED` | 리딩 녹음 다시 받아쓰기(모델 호출) |
   | `PRON_REPORT_ENABLED` | 리딩 발음 보고서(채점 서비스 호출) |
   | `CHALLENGE_SETTLEMENT_ENABLED` | 챌린지 마감 집계·보관 기간 정리(DB만 바꾸지만 복원 검증 중 데이터가 바뀐다) |
   | `AUDITION_ENABLED` | 오디션 공고 수집(바깥 출처에 요청, 공고 행 갱신·삭제) |
   | `LANGFUSE_RETENTION_ENABLED` | 28일이 지난 Langfuse 기록 지우기(바깥 서비스의 기록 삭제. DB는 읽지 않지만 검증용 스택이 같은 키로 함께 지운다) |
   | `MIN_VERSION_AUTO_RAISE` | 스토어에 나간 새 앱 버전을 보고 최소 앱 버전 올리기(DB 값 변경, Slack 알림) |

   스위치가 없는 예약 작업 가운데 Airbridge 유입 조회(`AirbridgeLookupScheduler`)도 DB를 바꾼다. `.env`의
   `AIRBRIDGE_API_TOKEN`을 비우면 서지 않는다.
3. R2에서 선택한 백업을 받아(§5의 명령) metadata의 SHA-256과 대조하고 격리된 스택에서 먼저 복원한다.
   호스트를 새로 준비해야 하면 §2의 서버·시크릿을 복구하고 같은 앱 버전의 이미지로 스택을 준비한다.
   검증용 스택에는 운영 터널을 연결하지 않고 2단계의 스위치를 모두 끈다. R2의 DB 백업에는 `.env`와
   호스트 설정이 들어 있지 않으므로 이를 별도 보호 사본에서 복구해야 한다.
4. 검증한 덤프로 환경 DB를 복원한다. 같은 정지 시점의 manifest(행 내용·시퀀스·스키마 지문)가
   있다면 `--expect-manifest`를 함께 전달한다. 운영 복원은 기존 DB를 남기도록 `--keep-old`를 쓴다.

   ```bash
   cd /svc/acttub/prod
   ./restore-db.sh <검증한-백업.dump> --keep-old
   ```

   스크립트는 새 DB에 복원하고 DB 이름을 교체한 뒤 API·Flyway를 확인한다. 복원은 원본의 권한을 가져오지 않으므로,
   클러스터에 읽기 계정 `acttub_ro`가 있으면 이름을 교체하기 전에 읽기 권한을 다시 준다(범위는 `--help`).
   `acttub_ro`는 사람이 만든 계정이라 저장소가 만들지 않으며, 없으면 건너뛴다고 출력한다. 백업보다 앱 스키마가
   새로울 때는 기본적으로 거부한다. 필요한 마이그레이션의 호환성을 격리 복원으로 검증한 경우에만
   `--allow-migrate`를 추가한다. 실패하면 원래 DB로 복구를 시도하며, 원본 복구 실패 시 API를 정지해 둔다.

   복원은 덤프에 살아 있던 로그인을 모두 끊는다. 백업 뒤에 로그아웃했거나 끊긴 로그인이 되살아나지 않게 하려는 것이라
   회원은 모두 다시 로그인한다(로그인 수단이 없는 남은 웹 게스트는 돌아오지 못한다). 쓰기를 멈추고 바로 뜬 덤프로 같은
   DB를 옮길 때만 `--keep-sessions`로 둔다.

   이어서 백업 뒤에 탈퇴한 회원을 다시 닫는다. 유입을 막아 둔 동안, `<DB명>_old`를 지우기 전에 한다.

   ```bash
   ./restore-db.sh --reclose           # 옛 DB와 견줘 다시 닫을 회원과 꺼진 공유 링크를 센다
   ./restore-db.sh --reclose --apply   # 그 회원을 앱의 탈퇴와 같게 닫고 링크를 끈다
   ```

   `--apply`는 이름·사진·신원을 파기하므로 되돌릴 수 없다. 먼저 센 수가 백업 뒤의 탈퇴 수와 맞는지 본다. 옛 DB를 읽을 수
   없는 재해(호스트 유실 등)에는 견줄 것이 없다. 백업 시각 뒤에 탈퇴한 회원이 되살아났다는 것을 5단계의 손실 기록에 적는다.
5. 스키마·Flyway 이력·데이터와 DB를 읽는 API를 확인한다. 운영이면 `acttub_ro`로 `users`를 읽을 수 있는지도 본다. 백업을 다시 켜서 실제 R2 업로드가
   성공했는지 확인하고, 2단계에서 끈 스위치를 되돌려 적용한 뒤
   `node deploy/maintenance/maintenance.mjs off prod`로 공개 유입을 연다. 스크립트는 `/health`(Worker가 서버로 넘긴다)가
   정상이어야 route를 떼고, 응답이 서버로 돌아온 것을 여러 번 확인한다. 새 호스트라면
   Cloudflare Tunnel 연결과 Tailscale 배포 경로도 검증한다. 로그인·영상 업로드·분석·코치 응답을
   끝까지 확인하고 백업 시각 이후 손실 또는 별도 복구한 데이터를 기록한다.

`--keep-old`가 남긴 `<DB명>_old`는 다음 복원을 차단한다. 복구 검증과 필요한 보존을 끝낸 뒤
어느 시점의 데이터인지 확인하고 별도로 정리한다. AWS에 남겨 두었던 최종 스냅샷과 S3 사본은 2026-11-25에 지웠다.
DB 복구본은 R2의 일일 백업뿐이다.
