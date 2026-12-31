# apps/ops

운영 대시보드다. 서비스 진행 상황·운영·사용자 계측·모니터링을 한곳에서 보고 다음 할 일을 정하는 화면이다.
`ops.acttub.com` 은 전체 화면을, `ad.acttub.com` 은 광고 관리만 연다.

## 데이터

- **코어**(운영 DB 숫자): 운영 API `GET /v2/admin/ops-core` 를 관리자 토큰으로 읽는다.
- **나머지 구역**(GA4·광고·스토어·소셜 등): 수집기가 15분마다 `acttub/ops` 저장소의 `ops-data` 브랜치에 쓰는
  스냅샷(`src/data/ops-snapshot.json.gz`)을 GitHub API 로 읽는다. 들어와야 하는 구역은 `src/lib/ops-data.ts` 의
  `EXPECTED_SECTIONS` 이고, 빠지면 「미연결」 경보가 뜬다.
- **기억한 화면**: 한 번 그린 화면은 하루까지 기억했다가 바로 보여 주고, 15초가 지난 것이면 뒤에서 새 숫자로 다시 그린다.
  돈(구독), 고치는 화면, 영상 주소나 회원이 쓴 글을 싣는 화면은 기억하지 않는다(`src/lib/page-memory.ts` 의 목록).
- **사람 목록**(팀 계정 가명, 자문위원 이름): 저장소에 두지 않고 서버 환경 변수 `OPS_TEAM_ACTORS`·`OPS_ADVISORS` 에서
  읽는다. 값의 모양은 `src/lib/private-data.ts` 가 정한다.

## 실행

- 개발 서버: `pnpm --filter ops dev`. `OPS_TEAM_ACTORS`·`OPS_ADVISORS` 가 없으면 화면이 500 이다. 로컬에서는
  `apps/ops/.env` 에 `OPS_TEAM_ACTORS={"actors":[]}`, `OPS_ADVISORS={"advisors":[]}` 를 넣는다.
- Node 서버: `pnpm --filter ops build` 뒤 `node apps/ops/dist/server/entry.mjs`(`HOST`·`PORT` 로 주소를 정한다). 서버가
  부르는 acttub API 주소는 실행 환경의 `ACTTUB_API_BASE` 다.
- 호스트 이름은 빌드 때 굳는다(빌드 환경의 `OPS_HOST`·`OPS_ADS_HOSTS`, `src/lib/ops-hosts.ts`). 새 도메인으로 띄우면 빌드
  값에 넣고 다시 빌드한다.
- 프록시 뒤에 둘 때는 원래 `Host` 와 `X-Forwarded-Proto: https` 를 넘긴다. Astro 는 빌드 값으로 만든
  `security.allowedDomains` 에 맞는 둘만 믿고, 아니면 요청을 `http://localhost:<포트>` 로 본다. 그러면 로그인 폼이 403 이고
  광고 관리 주소가 ops 로 열린다.
- 읽는 환경 변수 목록: `git grep -hoE "(requireEnv|env)\('[A-Z_]+'\)" apps/ops/src | sort -u`

## 원칙

1. 카드는 "그래서 뭘 하지?"에 답해야 남는다. 이상할 때 누가 움직여야 하는 것만 둔다.
2. 한 지표는 한 출처에서 온다. 사용량은 운영 DB, 앱 설치는 GA4 앱, 웹 유입은 GA4(Cloudflare 는 추세 참고)다.
3. 팀 계정은 기본으로 뺀다.
4. 숫자 옆에 비교 기준(지난주 대비)과 판단(good · warn · bad)을 붙인다.
5. 숫자의 기준 시각을 적는다.
6. 지금 규모에서는 차트보다 사람 목록이 쓸모 있다.

## 정의

- **연습한 배우**: 기간 안에 연습 세션을 만든 팀 밖 배우 수. 기간은 DB 기준 시각(`as_of`)에서 7일(롤링)이다.
- **DAU**: `as_of` 전날 하루(KST) 연습한 배우.
- **대화 중 멈춤**: 코치 대화가 열린(open) 채 남은 세션.
- **재방문**(주간 표): 그 주 전에도 연습한 적 있는 배우.
- **통합 이용**(개요): 코칭 세션·리딩 세션·지우지 않은 챌린지 참여작을 `activity_rows` 에서 합친다. 같은 actor 는
  기능이 달라도 한 사람이다. 조회·좋아요·댓글은 이용에 넣지 않는다. 기능별 인원을 더하지 않고 원천 행에서 actor 를
  직접 센다.
- 빠진 데이터는 `—`(빈칸)이고 실제 0과 구분한다.
