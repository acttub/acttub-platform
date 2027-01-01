# apps/mobile 지침

## 시작 순서

1. Expo API를 바꾸기 전에 설치된 SDK 버전과 일치하는 공식 문서를 확인합니다.
2. **화면·부품 작업이면 코드를 고치기 전에 [pen 저장소](https://github.com/acttub/pen)의 앱 전용 `acttub-design-system.pen`을 Pen MCP로 읽고, 부품은 `4 부품`에서 고릅니다.**
   「의도된 차이」는 하나로 맞추지 않습니다. Pen MCP를 쓸 수 없으면 [DESIGN.md](DESIGN.md)를 읽습니다.
3. 그 밖의 작업 갈래에 맞는 정본을 읽습니다.
   - **네이티브 설정·플러그인** → `app.json`, `app.config.js`, `plugins/*`(`ios/`·`android/`는 prebuild 산출물)
   - **EAS 빌드·제출·Firebase 파일** → `eas.json`, `app.config.js`. 빌드에 올라가는 파일은 `.gitignore`가 정하고,
     Firebase 설정 파일은 거기서 빠지므로 EAS 환경 변수로 넣습니다.
   - **연습 화면 대응** → [PRACTICE-FLOW.md](docs/PRACTICE-FLOW.md)의 화면 표

## 개발·검증

- 네이티브 모듈을 포함한 전체 기능 검증은 development build에서 합니다. Expo Go로 열리는
  제한된 경로를 전체 앱 검증으로 간주하지 않습니다.
- 타입 검사는 `npm run typecheck`로 합니다. typedRoutes 타입(`.expo/types`)을 현재 라우트로 다시 만든 뒤
  `tsc`를 돌리며 CI `mobile` 잡도 같은 명령을 씁니다. `tsc`만 돌리면 `.expo/types`가 없을 때 라우트 검사가
  오류 없이 꺼지고, 오래된 `.expo/` 산출물은 실재 라우트를 오류로 냅니다.
- 입시·오디션·동의 문서 해석·한국 날짜 규칙은 웹과 함께 쓰는 `packages/shared`에 있고, `lib/`의 같은 이름 파일이 다시
  내보냅니다. 앱 폴더 밖이라 `metro.config.js`의 `watchFolders`로 읽습니다.
- PostHog(화면 녹화·탭 기록)는 development build에서 꺼져 있으므로 preview-prod 빌드로 확인합니다.

## 네이티브·EAS

- `EXPO_PUBLIC_*`는 앱 번들에 들어가는 공개값입니다. 비밀을 넣지 않습니다.
- API URL을 바꾸면 요청 대상뿐 아니라 `lib/api-env.ts`의 운영 빌드 판정(계측·크래시 환경)도 함께 확인합니다.

## 백엔드 호출·상태

- 화면은 `lib/api.ts`와 `lib/api-request.ts`를 통해 acting-api를 호출합니다. 토큰·refresh·멱등
  재시도는 공용 요청 계층에 둡니다.
- 자격증명은 `expo-secure-store`에, 그 밖에 기기에 남길 값은 AsyncStorage에 둡니다.
- API 요청·응답 타입은 `apps/api/spec/openapi.json`에서 만든 `lib/api/v2-schema.d.ts`에서 가져오고 새로 손으로 쓰지 않습니다.
  이 파일은 커밋하지 않고 `npm run typecheck`가 앞에서 만듭니다. 편집기에서만 필요하면 `npm run generate:v2-schema`를 돌립니다.

## 완료 기준

- 네이티브 설정·플러그인은 평가된 설정과 영향받는 플랫폼의 development build로 검증합니다.
- EAS build·submit·Firebase 파일 전달은 해당 EAS 프로필의 실행 결과까지 확인합니다.
- 화면·카피는 typed routes를 다시 생성한 뒤 development build에서 바뀐 경로와 상태를 직접
  열어 카피·상호작용을 확인합니다.
