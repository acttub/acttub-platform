# apps/ops

운영 대시보드다. 서비스 진행 상황·운영·사용자 계측·모니터링을 한곳에서 보고 다음 할 일을 정하는 화면이다.
`ops.acttub.com` 은 전체 화면을, `ad.acttub.com` 은 광고 관리만 연다. 코드는 비공개 저장소 `acttub/ops`
(커밋 `66836bc`)에서 이력 없이 옮겼다.

## 데이터

- **코어**(운영 DB 숫자): 운영 API `GET /v2/admin/ops-core` 를 관리자 토큰으로 읽는다.
- **나머지 구역**(GA4·광고·스토어·소셜 등): 수집기가 15분마다 `acttub/ops` 저장소의 `ops-data` 브랜치에 쓰는
  스냅샷(`src/data/ops-snapshot.json.gz`)을 GitHub API 로 읽는다.
- **사람 목록**(팀 계정 가명, 자문위원 이름): 저장소에 두지 않고 서버 환경 변수 `OPS_TEAM_ACTORS`·`OPS_ADVISORS` 에서
  읽는다. 값의 모양은 `src/lib/private-data.ts` 가 정한다.

## 실행

- 개발 서버: `pnpm --filter ops dev`. `OPS_TEAM_ACTORS`·`OPS_ADVISORS` 가 없으면 화면이 500 이다. 로컬에서는
  `apps/ops/.env` 에 `OPS_TEAM_ACTORS={"actors":[]}`, `OPS_ADVISORS={"advisors":[]}` 를 넣는다.
- Node 서버: `pnpm --filter ops build` 뒤 `node apps/ops/dist/server/entry.mjs`(`HOST`·`PORT` 로 주소를 정한다). 서버가
  부르는 acttub API 주소는 실행 환경의 `ACTTUB_API_BASE`(없으면 `https://acttub.com`)다. 인프라 구역의 `/health`·동의 문서
  검사만 공개 주소로 부른다(사용자가 닿는 길을 본다).
- 호스트 이름은 빌드 때 굳는다. 빌드 환경의 `OPS_HOST`(ops 주소)와 `OPS_ADS_HOSTS`(광고 관리 주소 쉼표 목록. 첫째가 정본이고
  나머지로 오면 첫째로 넘긴다)를 읽고, 둘 다 없으면 운영 주소다(`src/lib/ops-hosts.ts`).
- 프록시 뒤에 둘 때는 원래 `Host` 와 `X-Forwarded-Proto: https` 를 넘긴다. Astro 는 위 빌드 값으로 만든
  `security.allowedDomains` 에 맞는 둘만 믿고, 아니면 요청을 `http://localhost:<포트>` 로 본다. 그러면 로그인 폼이 403 이고
  광고 관리 주소가 ops 로 열린다. 새 도메인으로 띄우면 빌드 값에 넣고 다시 빌드한다. `scripts/smoke.sh` 가 같은 헤더와 같은
  빌드 값으로 시험한다.
- 홈서버: dev·운영 모두 `deploy/home/compose.yml` 의 `ops` 서비스(프로필 `ops`)로 돈다. 이미지는 환경마다 `OPS_HOST`·
  `OPS_ADS_HOSTS` 를 넣어 굽고, 컨테이너는 `ACTTUB_API_BASE=http://api:8080` 으로 API 를 내부망에서 읽는다. 서버 `.env` 키는
  [DEPLOY-HOME](../../docs/deploy/DEPLOY-HOME.md)과 `deploy/home/.env.example` 이 정한다.
- 읽는 환경 변수 목록: `git grep -hoE "(requireEnv|env)\('[A-Z_]+'\)" apps/ops/src | sort -u`

## 원칙

1. 카드는 "그래서 뭘 하지?"에 답해야 남는다. 이번 스프린트 목표와 이어지거나, 이상할 때 누가 움직여야 하는 것만 둔다.
2. 한 지표는 한 출처에서 온다. 사용량은 운영 DB, 앱 설치는 GA4 앱, 웹 유입은 GA4(Cloudflare 는 추세 참고)다.
3. 팀 계정은 기본으로 뺀다.
4. 숫자 옆에 비교 기준(목표 대비, 지난주 대비)과 판단(good · warn · bad)을 붙인다.
5. 숫자의 기준 시각을 적는다.
6. 지금 규모에서는 차트보다 사람 목록이 쓸모 있다.

## 정의

- **연습한 배우**: 기간 안에 연습 세션을 만든 팀 밖 배우 수. 기간은 DB 기준 시각(`as_of`)에서 7일(롤링)이다.
- **DAU**: `as_of` 전날 하루(KST) 연습한 배우.
- **총 세션**: 스프린트 시작일부터 연습 세션 수(팀 제외).
- **운영 리뷰**: 스프린트 시작 뒤 앱 한줄평과 웹 설문 제출(스모크 테스트 제외).
- **대화 중 멈춤**: 코치 대화가 열린(open) 채 남은 세션.
- **재방문**(주간 표): 그 주 전에도 연습한 적 있는 배우.
- **통합 이용**(개요): 코칭 세션·리딩 세션·지우지 않은 챌린지 참여작을 `activity_rows` 에서 합친다. 같은 actor 는
  기능이 달라도 한 사람이다. 조회·좋아요·댓글은 이용에 넣지 않는다. 기능별 인원을 더하지 않고 원천 행에서 actor 를
  직접 센다.
- 빠진 데이터는 `—`(빈칸)이고 실제 0과 구분한다.
