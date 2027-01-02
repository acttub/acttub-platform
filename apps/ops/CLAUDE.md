# apps/ops 지침

- 데이터 출처·숫자 정의는 [README](README.md)에 있습니다.
- 운영 DB 는 이미 있는 관리자 API(`/v2/admin/*`)로만 읽고 씁니다. 새 SQL 과 규칙은 `apps/api` 의 관리자 엔드포인트에 둡니다.
  서버에 없는 숫자는 지어내거나 0으로 채우지 않습니다.
- 쓰기를 받는 주소는 `src/lib/admin-route.ts` 의 `route()` 로 만듭니다. 다른 사이트에서 보낸 요청을 막는 일과 오류 답이 거기에 있습니다.
- 이 저장소는 공개입니다. 팀 계정 가명·자문위원 이름 같은 운영 데이터는 커밋하지 않고 서버 환경 변수
  (`OPS_TEAM_ACTORS`·`OPS_ADVISORS`, 모양은 `src/lib/private-data.ts`)로 읽습니다. 테스트에는 `aaaaaaaa` 같은 합성 가명만
  씁니다.
- `public/` 의 정적 파일은 Node 서버가 미들웨어 없이 바로 내보냅니다. `src/middleware.ts` 의 리다이렉트·보안 헤더는
  렌더하는 응답에만 붙습니다.
- 로그인 확인, 비밀번호 양식 받기, 비공개 머리말은 `src/lib/gate.ts` 한 곳에서 합니다. `/ops` 아래 화면과 JSON 주소는 다시
  적지 않습니다. 이름·서명 주소·회원이 쓴 글·돈이 나오는 새 화면은 그 파일의 `NO_REFERRER` 에 넣고, `src/lib/page-memory.ts`
  의 기억하는 화면에는 넣지 않습니다.
- 화면에 적는 스크립트는 막혀 있습니다(CSP). 스크립트는 `src/scripts/` 나 컴포넌트의 `<script>` 로 둡니다.
