# 웹 테스트

웹 테스트를 추가·수정하거나 실패를 진단할 때 읽습니다.

## 기본 경계

- TypeScript·TSX 소스를 직접 불러오는 테스트는 `tests/ts-module-loader.mjs`를 등록합니다. `tsx`가 웹의
  `tsconfig.json`을 읽어 TS 변환, 확장자 없는 상대 import, `@/` 별칭을 처리합니다. 모듈 대역과
  탭별 사본(`?doc=`)은 그 뒤에 등록합니다.

## React 훅

1. `tests/ts-module-loader.mjs`와 `tests/dom-setup.mjs`를 먼저 불러옵니다. jsdom 전역을 세운 뒤 React를 불러옵니다.
2. `await import("@testing-library/react")`의 `renderHook`으로 훅을 부릅니다. 대상 모듈도 그 뒤에 불러옵니다.
3. `result.current`로 최신 값을 확인합니다. 다시 그리기 전의 값은 `act` 안에서 확인하고, 중간 값이 필요하면
   `query.test.mjs`처럼 렌더마다 기록합니다.
4. `afterEach(cleanup)`으로 정리합니다. 화면을 떠나는 시점이 중요하면 그때 `unmount()`합니다.

`dom-setup.mjs`는 필요한 전역만 심습니다. jsdom `window` 전체를 `globalThis`에 복사하면
`performance` 재귀와 React 19 `FormData` 충돌이 생깁니다. 새 전역이 필요하면 하나씩 추가합니다.

`act`는 production React 빌드에 없으므로 훅 테스트는 `NODE_ENV=production`을 전제로 하지
않습니다. `next/*` 서브패스를 직접 import하는 훅은 Node ESM용 목이나 더 작은 seam을 둡니다.

## 컴포넌트·화면

1. `ts-module-loader.mjs`와 `dom-setup.mjs`를 먼저 불러오고, `@testing-library/react`와 대상 컴포넌트는 그 뒤에
   `await import`로 불러옵니다. jsdom 전역이 React보다 먼저 서야 합니다.
2. 요소는 역할과 접근 가능한 이름(`getByRole`)으로 찾고, 사용자가 보는 결과(글자, 링크 주소, 호출된 API의 인자)를 단언합니다.
3. `next/navigation`처럼 Node에서 돌지 않는 모듈은 `registerHooks`로 바꿔 끼웁니다(`analytics-cross-tab.test.mjs` 참고).
4. 테스트마다 `cleanup`을 부릅니다.

## 단언 수준

- 훅·상태 전이·API 어댑터·순수 로직의 행동을 단언합니다.
- 컴포넌트 마크업 모양(클래스, 태그 구조)을 고정하지 않습니다.
- 회귀 테스트는 수정 전 행동에서 실패하고 수정 후 통과하는지 확인합니다.

## 브라우저 e2e

돈이 오가는 웹 결제 흐름 하나만 실제 브라우저로 돕니다(`e2e/billing.test.mjs`). jsdom은 `location.assign` 이동을 하지 않고
빌드 스위치(`NEXT_PUBLIC_BILLING_WEB_ENABLED`)가 굳은 산출물을 보지 못하므로, 이 둘에 걸린 흐름만 여기서 봅니다.

- 테스트가 운영처럼 결제 스위치를 켜고 만든 `.next`를 `next start`로 띄우고, `playwright-core`가 머리 없는 Google Chrome
  (`channel: "chrome"`)을 몹니다. 브라우저를 내려받지 않으므로 Chrome이 깔린 기기에서 돕니다.
- api와 토스는 띄우지 않습니다. 브라우저의 `/v2/*` 요청은 테스트 안의 가짜 api가 받고, 카드 등록 창은 토스 화면 대역입니다.
  웹 밖으로 나가는 요청은 끊고, 하나라도 있었으면 실패합니다.
- 실행은 `NEXT_PUBLIC_BILLING_WEB_ENABLED=true pnpm build` 뒤 `pnpm test:e2e`입니다. CI `web` 잡의 「결제 e2e」가 같은
  순서로 돕니다. `pnpm test`에는 들어가지 않습니다.

## 커버리지

`pnpm test:coverage`가 표를 출력하고 `coverage/lcov.info`를 남깁니다. Node 커버리지는 테스트가 불러온
파일만 집계하므로 표의 비율은 한 번도 import되지 않은 파일을 빼고 계산됩니다. `readFileSync`로
소스 문자열만 읽는 테스트도 커버리지에 잡히지 않습니다. `apps/mobile`의 `npm run test:coverage`도 같은 방식입니다.

**완료 기준:** 새 동작과 실패 갈래가 실행 가능한 테스트로 고정되고, `apps/web`에서 실행한 전체
`pnpm test`에서 다른 테스트 파일과 격리된 채 통과합니다.
