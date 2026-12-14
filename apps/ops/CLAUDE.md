# apps/ops 지침

## 시작 순서

1. 명령과 버전은 `package.json`, 데이터 출처·숫자 정의는 [README](README.md)에서 확인합니다.
2. 완료 전 검증은 `.github/workflows/ci.yml` 의 `ops` 잡과 같은 범위(테스트·빌드·`scripts/smoke.sh`·공개 저장소 점검)로 돌립니다.

## 경계

- ops 는 읽기만 합니다. 운영 DB 숫자가 새로 필요하면 집계 SQL 을 `apps/api` 의 관리자 엔드포인트에 두고 ops 는 그
  응답을 읽습니다.
- 이 저장소는 공개입니다. 팀 계정 가명·자문위원 이름·이메일·운영 데이터는 커밋하지 않고 서버 환경 변수
  (`OPS_TEAM_ACTORS`·`OPS_ADVISORS`, 모양은 `src/lib/private-data.ts`)로 읽습니다. 테스트에는 합성 값(`@example.com`,
  `aaaaaaaa` 같은 가명)만 씁니다.

## 함정

- `public/` 의 정적 파일은 Node 서버가 미들웨어 없이 바로 내보냅니다. `src/middleware.ts` 의 리다이렉트·보안 헤더는
  렌더하는 응답에만 붙습니다.
