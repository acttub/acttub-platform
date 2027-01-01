# apps/web 지침

## 시작 순서

작업 갈래에 맞는 문서를 먼저 읽습니다.

- **테스트를 추가·수정하거나 실패를 진단**할 때 → [TESTING.md](TESTING.md)
- **계측·이벤트·동의**를 바꿀 때 → [ANALYTICS.md](ANALYTICS.md)
- **번들러**(`build` 스크립트의 번들러 플래그)를 바꿀 때 → [번들러 변경 검증](ANALYTICS.md#번들러-변경-검증)
- **성능 예산·Lighthouse**를 바꿀 때 → [PERFORMANCE.md](PERFORMANCE.md)

## 서버 경계

이 앱은 화면을 정적 프리렌더하고 Node 프로세스로 `.next/standalone/`을 서빙합니다. 배포에서는 앞단 nginx가
`/v2/*`를 Spring Boot로 바로 보내고, 이 앱의 rewrites는 `/health`와 nginx가 없는 로컬 개발의 `/v2/*`만
프록시합니다. Route Handler·Server Actions·`src/proxy.ts`에 비즈니스 API를 만들지 않고 `apps/api`에 엔드포인트를
추가합니다. 백엔드가 Next와 Spring Boot로 갈리면 인증·권한·계약 검증도 두 벌이 됩니다.

메신저 미리보기와 검색 엔진이 본문을 읽어야 하는 페이지와, 누구에게나 같은 답을 먼저 받아야 첫 화면이 그려지는 페이지만
웹 서버가 렌더하며 API를 부르고, 서버 로직은 두지 않습니다. 참여작 공유 페이지 `src/app/e/[id]`는 요청마다
(`dynamic = "force-dynamic"`), 블로그·`/privacy`·`/terms`·`/login`·`/signup`·sitemap은 300초마다
(`src/lib/api/v2/server-json.ts`) 부릅니다. 이미지를 구울 때는 API가 없으므로 답이 없어도 페이지가 만들어져야 합니다.

## 빌드·프리렌더

- `API_ORIGIN`은 빌드 시 `routes-manifest.json`에 굳습니다. 배포 프록시 대상을 런타임
  환경변수로 바꿀 수 있다고 가정하지 않습니다.
- 클라이언트 번들에는 공개값만 넣습니다.
- 보안 컨텍스트 전용 브라우저 API는 HTTP로 여는 LAN 개발 환경에서도 동작할 폴백을 둡니다.
- 빌드·프록시 변경은 배포 산출물(`.next/standalone/`)에서 확인합니다.

## 스타일

- 프레젠테이션 컴포넌트는 같은 파일의 로컬 함수로 둡니다. 두 화면이 실제로 공유할 때만 해당
  feature의 가장 가까운 공통 파일로 올립니다.
