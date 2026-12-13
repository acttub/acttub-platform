# apps/mobile 지침

## 시작 순서

1. 명령과 버전은 이 디렉터리의 `package.json`·`package-lock.json`에서 확인합니다.
2. Expo API를 바꾸기 전에 설치된 SDK 버전과 일치하는 공식 문서를 확인합니다.
3. **화면·부품 작업이면 코드를 고치기 전에 [pen 저장소](https://github.com/acttub/pen)의 `acttub-design-system.pen`을 Pen MCP로 읽고, 부품은 이 파일의 `4 부품`에서 고릅니다.**
   「의도된 차이」는 하나로 맞추지 않습니다.
   Pen MCP를 쓸 수 없으면 같은 값과 화면 규칙을 모은 [DESIGN.md](DESIGN.md)를 읽습니다.
4. 그 밖의 작업 갈래에 맞는 정본을 읽습니다.
   - **네이티브 설정·플러그인** → `app.json`, `app.config.js`, `plugins/*`
   - **EAS 빌드·제출·Firebase 파일** → `eas.json`, `.easignore`, `app.config.js`
   - **연습 화면 대응** → [PRACTICE-FLOW.md](docs/PRACTICE-FLOW.md)의 화면 표
   - **테스트·CI** → 루트 `.github/workflows/ci.yml`의 `mobile` 잡
   - **API 계약 변경** → [계약 변경 절차](../api/CONTRACT.md#계약-변경-절차)의 모바일 소비자 확인

## 개발·검증

- 네이티브 모듈을 포함한 전체 기능 검증은 development build에서 합니다. Expo Go로 열리는
  제한된 경로를 전체 앱 검증으로 간주하지 않습니다.
- `typedRoutes` 타입은 `.expo/types`에 생성됩니다. 라우트 타입 오류를 판정하기 전에 현재
  라우트에서 타입을 다시 생성하고, 오래된 `.expo/` 산출물을 코드 오류로 해석하지 않습니다.
- 테스트는 두 러너로 나뉩니다. `lib`의 `.ts`는 `tests/*.test.mjs`(node --test, `npm run test:coverage`), 화면·컴포넌트·훅과
  `lib`의 `.tsx`는 `tests/**/*.test.tsx`(jest-expo와 React Native Testing Library, `npm run test:screens`)입니다. 한 파일의
  커버리지는 한 러너만 잽니다. 두 러너가 같이 재면 Sonar에서 분기가 두 벌로 잡힙니다.
- 테스트에 런타임 외부 의존을 추가하면 `package.json`에 넣고, CI `mobile` 잡(`npm ci` 뒤 `npm run test:coverage`·
  `npm run test:screens`)에서 도는지 확인합니다.
- 이벤트는 `lib/analytics.ts`로만 보냅니다. Firebase와 PostHog에 같이 갑니다. PostHog(화면 녹화 포함)는 운영 API
  빌드이고 `EXPO_PUBLIC_POSTHOG_KEY`가 있고(`eas.json`의 production·preview-prod) 현재 판 동의를 마친 동안만 켜집니다.
  규칙은 `lib/posthog.ts`의 `decidePostHog` 한 곳이고, development build에서는 꺼져 있으므로 녹화는 preview-prod로 확인합니다.
- 버튼 탭은 같은 조건에서 `lib/touch-capture.ts`가 자동으로 남깁니다(PostHog `$autocapture`, `tap_label`·`$screen_name`). 누를 수 있는
  요소만 기록하고 이름은 `ph-label` → `accessibilityLabel` → 안의 글자 순입니다. 아이콘 버튼은 `ph-label`을, 기록하면 안 되는 곳은
  `ph-no-capture`를 붙입니다.
- lint·typecheck를 실행했다면 의존성 설치와 생성된 Expo 라우트 타입 등 검증 전제를 기록하고,
  CI에 포함된 검사와 추가로 실행한 검사를 구분합니다.

## 네이티브·EAS

- `ios/`·`android/`는 prebuild 산출물입니다. 영속할 네이티브 설정은 `app.json`,
  `app.config.js`, `plugins/*`로 표현합니다.
- EAS 빌드에 포함되는 파일은 `.gitignore`만 보고 추측하지 않습니다. 이 앱은 `.easignore`와
  평가된 `app.config.js`가 함께 결정하므로 Firebase 파일 전달 방식을 바꿀 때 둘을 같이
  확인합니다.
- `EXPO_PUBLIC_*`는 앱 번들에 들어가는 공개값입니다. 비밀을 넣지 않습니다.
- API URL을 바꾸면 요청 대상뿐 아니라 `lib/api-env.ts`의 운영 빌드 판정(계측·크래시 환경)도 함께 확인합니다.

## 백엔드 호출·상태

- 화면은 `lib/api.ts`와 `lib/api-request.ts`를 통해 acting-api를 호출합니다. 토큰·refresh·멱등
  재시도는 공용 요청 계층에 둡니다.
- 전역 상태 라이브러리는 없습니다. 로그인 상태는 `lib/auth.tsx`의 React Context가 들고, 기기에 남길 값은
  `expo-secure-store`(자격증명)와 AsyncStorage에 둡니다. 나머지는 `lib/`의 기능별 모듈과 화면 state입니다.

## 완료 기준

- 시작 순서에서 해당하는 모든 갈래의 정본과 소비처를 확인합니다.
- 네이티브 설정·플러그인은 평가된 설정과 영향받는 플랫폼의 development build로 검증합니다.
- EAS build·submit·Firebase 파일 전달은 `eas.json`·`.easignore`·평가된 앱 설정과 해당 EAS
  프로필의 실행 결과를 함께 확인합니다.
- 새 화면·부품은 `acttub-design-system.pen`의 `4 부품`으로 맞는 부품을 확인합니다.
- 화면·카피는 typed routes를 다시 생성한 뒤 development build에서 바뀐 경로와 상태를 직접
  열어 카피·상호작용을 확인합니다.
- CI `mobile` 잡의 검증 명령을 새 의존 조건에서도 재현합니다.
