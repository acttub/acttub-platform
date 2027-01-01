# apps/ops

acttub 운영 화면이다. 챙길 일(신고·문의), 배우와 연습 기록, 숫자(이용·유입·의견), 앱에 내보내는 것(챌린지·공지·광고·블로그)을
한곳에서 보고 처리한다. `ops.acttub.com` 은 전체 화면을, `ad.acttub.com` 은 광고 화면만 연다. 메뉴는 `src/lib/menu.ts` 에 있다.

모습의 정본은 피그마 「옵스」 페이지다. 색·글자·간격은 `src/styles/tokens.css`, 부품은 `src/styles/ui.css` 와
`src/components/ui/` 에 한 벌만 둔다.

## 데이터

- **코어**(운영 DB 숫자): 운영 API `GET /v2/admin/ops-core` 를 관리자 토큰으로 읽는다. 답하지 않으면 수집기의 저장본에 든 백업
  값을 쓰고, 언제 것인지 화면 위에 적는다.
- **신고·문의·구독·기록·챌린지·공지·광고·블로그**: 그 화면을 열 때 운영 API `/v2/admin/*` 를 바로 부른다.
  쓰기도 이 API 로만 한다(`src/lib/admin-route.ts`).
- **우리 광고와 우리 글**(메타·네이버 광고비, 인스타그램·스레드·X 글, 끝나 가는 열쇠): 수집기가 15분마다 `acttub/ops` 저장소의
  `ops-data` 브랜치에 쓰는 스냅샷(`src/data/ops-snapshot.json.gz`)을 GitHub API 로 읽는다. 구역마다 늦거나 실패하면 그 자리에 적는다.
- **스토어 글**: 앱스토어와 구글 플레이를 바로 읽는다(`src/lib/store-reviews.ts`).
- **AI 비용과 AI 입력·출력**: Langfuse 의 공개 API 를 읽는다(`src/lib/spend.ts`, `src/lib/langfuse.ts`).
- **기억한 화면**: 「오늘」과 「이용」은 한 번 그린 것을 하루까지 기억했다가 바로 보여 주고, 15초가 지난 것이면 뒤에서 새 숫자로
  다시 그린다. 나머지 화면은 돈, 이름, 영상 주소, 회원이 쓴 글이 나오거나 무언가를 고치므로 기억하지 않는다
  (`src/lib/page-memory.ts` 의 목록).
- **늦게 오는 칸**: 「오늘」과 「이용」의 느린 칸은 화면을 먼저 보인 뒤 `/ops/parts/*` 로 따로 받는다. 한 칸이 실패해도 나머지는 보인다.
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
  광고 담당자 주소가 ops 로 열린다.
- 읽는 환경 변수 목록: `git grep -hoE "(requireEnv|env)\('[A-Z_]+'\)" apps/ops/src | sort -u`

## 원칙

1. 화면의 칸은 "그래서 뭘 하지?"에 답해야 남는다. 사람이 움직여야 하는 것은 「오늘」의 챙길 일에 모은다.
2. 한 지표는 한 출처에서 온다. 이용과 가입은 운영 DB, 광고에 쓴 돈은 광고 회사가 준 값, AI 에 쓴 돈은 Langfuse 다.
3. 팀 계정은 기본으로 뺀다.
4. 숫자 옆에 바로 앞 같은 길이의 기간과 견준 값을 글자와 화살표로 적는다. 오르내림에는 색을 쓰지 않는다. 빨강은 급한 것, 멈춘 것,
   되돌릴 수 없는 버튼, 오류에만 쓴다.
5. 숫자의 기준 시각을 적는다.
6. 지금 규모에서는 차트보다 사람 목록이 쓸모 있다.
7. 누르면 바로 하고 「되돌리기」를 둔다. 먼저 묻는 것은 신고 판정뿐이다.

## 정의

- **기간**: 오른쪽 위에서 고른다(`?p=`, 기본은 지난 7일). 마지막 날은 운영 숫자의 기준 시각(`as_of`)이 든 한국 날짜이고, 백업 값을
  쓸 때는 그 전날이다(`src/lib/period.ts`).
- **연습한 배우**: 기간 안에 코칭·리딩을 시작했거나 챌린지에 참여한 팀 밖 배우 수. `activity_rows` 에서 가명을 직접 세므로 여러
  기능을 쓴 같은 배우는 한 사람이다. 조회·좋아요·댓글은 넣지 않는다(`src/lib/uses.ts`).
- **끝까지 함**: 리딩을 끝냈거나, 코치 대화가 닫혔거나, 지우지 않은 챌린지 참여작이 있는 것.
- **다시 옴**: 가입한 날 말고 다른 날에도 로그인을 이어 간 사람. 둘째 주에 온 사람은 가입하고 7일째부터 13일째 사이에 온 사람이다
  (`src/lib/usage.ts`).
- **온 곳**: 가입에 붙은 출처(`signup_attributions`)로 나눈다. 링크에 유료라고 적힌 것만 광고로 본다(`src/lib/arrivals.ts`).
- 모르는 숫자는 `—` 로 적고 실제 0과 구분한다.
