# Airbridge 모바일 설치·실행 계측

Airbridge Expo/React Native SDK를 통해 운영 앱의 설치·실행 이벤트를 수집한다. 별도의 JS 초기화 호출은 없으며,
Expo 플러그인이 생성하는 Android/iOS 네이티브 초기화를 사용한다. SDK 설정을 바꾸면 OTA 업데이트만으로 적용할 수 없고
새 네이티브 빌드가 필요하다.

## 환경과 토큰

빌드 전에 EAS 프로젝트의 **production 환경**에 `AIRBRIDGE_APP_TOKEN`을 등록한다.
값은 Airbridge의 **App SDK Token**을 사용하고 가시성은 **Sensitive**로 설정한다.
이 값은 Expo app config의 로컬 평가 단계에도 필요하므로, 로컬 CLI에서 읽을 수 없는
**Secret** 가시성만으로 등록하면 운영 빌드가 시작 전에 실패한다.

App SDK Token은 SDK 동작을 위해 최종 네이티브 바이너리에 포함되는 앱 식별용 값이다.
저장소, `eas.json`, 로그, 스크린샷에는 실제 값을 남기지 않는다.
S2S Token이나 계정 API Token을 이 변수에 넣어서는 안 된다.
로컬에서 운영 설정을 평가할 때도 환경변수로 주입하고 평가된 전체 설정을 출력하지 않는다.

## 참고

- SDK 공식 가이드: https://help.airbridge.io/en/developers/expo-sdk-v4
- EAS 환경변수: https://docs.expo.dev/eas/environment-variables/
