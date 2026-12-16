# acttub 모바일 앱

Expo 앱이며 acting-api(`apps/api`)의 클라이언트입니다. 작업 규칙은 [CLAUDE.md](CLAUDE.md), 연습 화면 대응은
[PRACTICE-FLOW.md](docs/PRACTICE-FLOW.md), 화면 정본은 루트 [CLAUDE.md 「조건부 정본」](../../CLAUDE.md#조건부-정본)의
pen 파일입니다.

## 개발 셋업

기본 베이스 URL은 `https://dev.acttub.com` 이고
`EXPO_PUBLIC_API_URL` 로 덮습니다(`lib/api.ts`) — 빌드 프로필별 값은 `eas.json` 에 있습니다.

1. `npm install`
2. 기본값(dev) 말고 다른 백엔드를 보려면 루트에 `.env` 파일 생성 (git에 올라가지 않음):
   ```
   EXPO_PUBLIC_API_URL=http://192.168.0.10:8080
   ```
   (로컬 백엔드를 보는 예시다. `localhost` 가 아니라 폰이 닿는 IP 를 적는다. 운영 `https://acttub.com` 은
   `app.config.js` 가 `AIRBRIDGE_ENVIRONMENT=production` 과 `AIRBRIDGE_APP_TOKEN` 을 함께 요구한다.)
3. `npx expo start`. 어느 빌드로 열어 검증하는지는 [CLAUDE.md 「개발·검증」](CLAUDE.md#개발검증)을 따릅니다.

주의: Expo Go로 열 때는 폰의 Expo Go가 이 프로젝트의 Expo SDK(`package.json`의 `expo`)를 지원해야 합니다.
